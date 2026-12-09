// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

/** What one slot raised for attention: records per attention item, and the apps behind them. */
data class Hits(val byItem: Map<String, Int>, val apps: Set<AppKey>) {
    val total: Int get() = byItem.values.sum()
}

/**
 * A window told slot by slot: the reads and calls of personal data in each ([buckets]), whether the
 * monitor watched any of it ([covered]), and what each slot raised for attention ([hits]). A slot the
 * monitor did not watch and that holds no record is a gap, not a quiet stretch; slots after [until]
 * are still to come.
 */
class Activity(val buckets: Buckets, val covered: BooleanArray, val hits: List<Hits>, val until: Long,
               private val offsetMs: (Long) -> Long = Behavior::localOffset,
               /** Of each slot's records, those made while the app was not in front of the user. */
               val background: IntArray = IntArray(buckets.size),
               /** Slots whose count is a share of a longer count of the system's, divided by time. */
               val shared: BooleanArray = BooleanArray(buckets.size)) {
    val size: Int get() = buckets.size

    private fun isFuture(i: Int): Boolean {
        val start = startOf(i)
        return start > until || (i > 0 && start == until && buckets.total[i] == 0 && !covered[i])
    }

    /** Records per slot; null for a gap or a slot still to come. */
    val values: List<Int?> = (0 until buckets.size).map { i ->
        val count = buckets.total[i]
        when {
            isFuture(i) -> null
            count == 0 && !covered[i] -> null
            else -> count
        }
    }

    fun startOf(i: Int): Long = Behavior.startOf(buckets, i, offsetMs)

    /** Whether slot [i] holds a count the monitor did not watch: only the system's own record tells it. */
    fun fromSystem(i: Int): Boolean = values[i] != null && !covered[i]

    /** Every record over the window, gaps aside. */
    val total: Int get() = values.sumOf { it ?: 0 }

    /** Records made in the background over the window, gaps aside. */
    val backgroundTotal: Int get() = values.indices.sumOf { if (values[it] == null) 0 else background[it] }

    /** Whether slot [i] holds no record and was not watched, as opposed to being still to come. */
    fun unrecorded(i: Int): Boolean = values[i] == null && !isFuture(i)

    companion object {
        /**
         * [entries]: the window's records, every app's or one app's; [attention] and [apps] tell which
         * apps were raised for what, so a slot only counts what made an app's item. [spans] are the
         * stretches the monitor ran. Attention by background reads and by uploads is placed at each
         * record; frequent reads at the start of the busiest 60 minutes that reached the threshold. The
         * system's long-term counts ([system]) are placed in the slot that holds the middle of theirs, when
         * theirs is no longer than ours; a longer one is divided by time over the slots it covers, and
         * those slots are marked [shared]. Where they count more than the records do, they stand for the
         * slot: the two overlap, so they are never added up. [category], when given, keeps only that kind of data.
         */
        fun of(
            entries: List<LogEntry>, attention: List<Attention>, apps: List<AppSummary>,
            from: Long, to: Long, spans: List<LongRange>, system: List<SystemSlot> = emptyList(),
            category: String? = null, routineKinds: Set<String> = emptySet(),
            offsetMs: (Long) -> Long = Behavior::localOffset
        ): Activity {
            val fastOffset = Behavior.windowOffset(from, to, offsetMs)
            // Routine system callers have no app state to speak of: their records never count as background.
            val routine = apps.filter { it.kind.id in routineKinds }.mapTo(HashSet()) { it.key }
            val buckets = Behavior.buckets(from, to, fastOffset)
            val covered = BooleanArray(buckets.size)
            spans.forEach { span ->
                val a = maxOf(span.first, from)
                val b = minOf(span.last, to)
                if (a >= b) return@forEach
                val first = Behavior.index(buckets, a, fastOffset).coerceAtLeast(0)
                val last = Behavior.index(buckets, b - 1, fastOffset).coerceAtMost(buckets.size - 1)
                for (i in first..last) covered[i] = true
            }

            val raised = attention.associate { it.id to it.apps.toSet() }
            val raisedBg = raised[AttentionRules.BACKGROUND].orEmpty()
            val raisedSent = raised[AttentionRules.SENT_IN_BACKGROUND].orEmpty()
            val counts = Array(buckets.size) { HashMap<String, Int>() }
            val background = IntArray(buckets.size)
            val who = Array(buckets.size) { HashSet<AppKey>() }
            val keys = HashSet<AppKey>()
            fun bucketIndex(t: Long): Int = Behavior.indexForWindow(buckets, t, to, fastOffset)
            fun add(item: String, key: AppKey, i: Int, n: Int) {
                if (key !in raised[item].orEmpty() || n <= 0 || i !in 0 until buckets.size) return
                counts[i].merge(item, n, Int::plus)
                who[i] += key
            }
            fun processItem(key: AppKey, item: TimelineItem) {
                when (item) {
                    is TimelineItem.AccessItem -> {
                        if (category != null && item.category != category) return
                        val a = item.access
                        if (a.denied) return
                        val i = bucketIndex(a.t)
                        if (i !in 0 until buckets.size) return
                        buckets.total[i] += a.count
                        if (ReportBuilder.isUnattended(a.state, a.screen)) {
                            if (key !in routine) background[i] += a.count
                            if (key in raisedBg && a.count > 0) {
                                counts[i].merge(AttentionRules.BACKGROUND, a.count, Int::plus)
                                who[i] += key
                            }
                        }
                    }
                    is TimelineItem.CallItem -> {
                        if (category != null && item.category != category) return
                        val c = item.call
                        val i = bucketIndex(c.t)
                        if (i !in 0 until buckets.size) return
                        buckets.total[i] += c.count
                        if (ReportBuilder.isUnattended(c.state, c.screen)) {
                            if (key !in routine) background[i] += c.count
                            if (key in raisedBg && c.count > 0) {
                                counts[i].merge(AttentionRules.BACKGROUND, c.count, Int::plus)
                                who[i] += key
                            }
                        }
                    }
                    is TimelineItem.NetItem -> if (category == null && item.sentInBackground && key in raisedSent) {
                        val i = bucketIndex(item.t)
                        if (i in 0 until buckets.size) {
                            counts[i].merge(AttentionRules.SENT_IN_BACKGROUND, 1, Int::plus)
                            who[i] += key
                        }
                    }
                    else -> Unit
                }
            }
            for (e in entries) {
                keys += e.key
                val seg = e.item as? TimelineItem.Segment
                if (seg != null) {
                    for (m in seg.members) processItem(e.key, m)
                } else {
                    processItem(e.key, e.item)
                }
            }
            apps.filter { it.key in keys }.forEach { app ->
                app.frequent?.takeIf { category == null || it.category == category }?.let { add(AttentionRules.FREQUENT, app.key, bucketIndex(it.from), it.count) }
                app.frequentDenied?.takeIf { category == null || it.category == category }
                    ?.let { add(AttentionRules.FREQUENT_DENIED, app.key, bucketIndex(it.from), it.count) }
            }
            // The system's slots, each within one of ours.
            val systemCount = LongArray(buckets.size)
            val systemBackground = LongArray(buckets.size)
            val systemApps = Array(buckets.size) { HashSet<AppKey>() }
            val systemBehind = LongArray(buckets.size)
            val raisedBackground = raisedBg
            val shared = BooleanArray(buckets.size)
            val sharedCount = LongArray(buckets.size)
            val sharedBehind = LongArray(buckets.size)
            system.filter { category == null || it.category == category }.forEach { s ->
                // The system cuts its own slots (a quarter hour lately, about a day or longer before),
                // not on our boundaries: one no longer than ours, give or take a tenth, goes where its
                // middle falls. A longer one is divided by time over the slots it covers within the
                // window; when within it nobody can tell, so it is drawn apart and raises nothing.
                if (s.to - s.from > buckets.stepMs + buckets.stepMs / 10) {
                    share(s, buckets, from, to, fastOffset) { i, count, behind ->
                        sharedCount[i] += count
                        if (s.key !in routine) sharedBehind[i] += behind
                        shared[i] = true
                    }
                    return@forEach
                }
                val i = Behavior.index(buckets, s.from + (s.to - s.from) / 2, fastOffset)
                if (i !in 0 until buckets.size) return@forEach
                systemCount[i] += s.count
                if (s.key !in routine) systemBehind[i] += s.background
                if (s.key in raisedBackground && s.background > 0) { systemBackground[i] += s.background; systemApps[i] += s.key }
            }
            for (i in 0 until buckets.size) {
                // A shared-out count only stands where nothing better placed counts more.
                if (sharedCount[i] > maxOf(systemCount[i], buckets.total[i].toLong())) {
                    systemCount[i] = sharedCount[i]
                    systemBehind[i] = sharedBehind[i]
                } else shared[i] = false
                // Where the system's count stands for the slot, never lose already-observed background counts
                // (e.g. screen-off reads the system does not mark background) or exceed the slot's total.
                if (systemCount[i] > buckets.total[i]) {
                    buckets.total[i] = systemCount[i].coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                }
                background[i] = maxOf(background[i].toLong(), systemBehind[i])
                    .coerceAtMost(buckets.total[i].toLong()).toInt()
                val raisedBg = systemBackground[i].coerceAtMost(background[i].toLong()).toInt()
                if (raisedBg > (counts[i][AttentionRules.BACKGROUND] ?: 0)) {
                    counts[i][AttentionRules.BACKGROUND] = raisedBg
                    who[i] += systemApps[i]
                }
            }
            val hits = (0 until buckets.size).map { Hits(counts[it], who[it]) }
            return Activity(buckets, covered, hits, to, fastOffset, background, shared)
        }

        /**
         * [slot]'s count and background part divided over the buckets it overlaps between [from] and
         * [to], in proportion to the time of each; rounded as it goes, so the shares add up and
         * each bucket's background share stays within its count share.
         */
        private fun share(slot: SystemSlot, buckets: Buckets, from: Long, to: Long, offsetMs: (Long) -> Long,
                          place: (Int, Long, Long) -> Unit) {
            val length = slot.to - slot.from
            val a = maxOf(slot.from, from)
            val b = minOf(slot.to, to)
            if (length <= 0 || a >= b) return
            val first = Behavior.index(buckets, a, offsetMs).coerceAtLeast(0)
            val last = Behavior.index(buckets, b - 1, offsetMs).coerceAtMost(buckets.size - 1)
            val startCovered = a - slot.from
            val endCovered = b - slot.from
            val startCount = slot.count * startCovered / length
            val totalCount = (slot.count * endCovered / length) - startCount
            if (totalCount <= 0L) return
            val startBehind = slot.background * startCovered / length
            val totalBehind = ((slot.background * endCovered / length) - startBehind).coerceIn(0L, totalCount)
            var count = startCount
            var placedCount = 0L
            var placedBehind = 0L
            for (i in first..last) {
                val end = minOf(b, Behavior.startOf(buckets, i + 1, offsetMs))
                val covered = end - slot.from
                val nextCount = slot.count * covered / length
                val deltaCount = nextCount - count
                if (deltaCount > 0L) {
                    val remCount = totalCount - placedCount
                    val remBehind = totalBehind - placedBehind
                    val targetBehind = (slot.background * covered / length) - startBehind
                    val lo = maxOf(0L, remBehind - (remCount - deltaCount))
                    val hi = minOf(deltaCount, remBehind)
                    val deltaBehind = (targetBehind - placedBehind).coerceIn(lo, hi)
                    place(i, deltaCount, deltaBehind)
                    placedCount += deltaCount
                    placedBehind += deltaBehind
                }
                count = nextCount
            }
        }
    }
}
