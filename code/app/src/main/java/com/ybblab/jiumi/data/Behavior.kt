// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

/** Occurrences per time bucket starting at [start], each [stepMs] long (minutes, an hour or a local day). */
class Buckets(val start: Long, val stepMs: Long, val total: IntArray) {
    val size: Int get() = total.size
}

/**
 * One kind of data an app reached over a window, as its row tells it: how often, when last, how
 * often while not in use, and how often refused.
 */
data class BehaviorSummary(
    val category: String,
    val count: Int,
    val unattended: Int,
    val denied: Int,
    val last: Long
)

object Behavior {
    private class Record(val t: Long, val end: Long, val count: Int, val category: String,
                         val unattended: Boolean, val denied: Boolean)

    /**
     * One summary per category in [items], most worrying first: unattended and
     * refused reads before plain counts. [routine] callers have no meaningful app state, so none of
     * their reads count as unattended.
     */
    fun summaries(items: List<TimelineItem>, routine: Boolean = false): List<BehaviorSummary> =
        records(items, routine).groupBy { it.category }.map { (category, list) ->
            BehaviorSummary(
                category = category,
                count = list.sumOf { it.count },
                unattended = list.filter { it.unattended }.sumOf { it.count },
                denied = list.filter { it.denied }.sumOf { it.count },
                last = list.maxOf { maxOf(it.t, it.end) }
            )
        }.sortedWith(compareByDescending<BehaviorSummary> { it.unattended + it.denied }.thenByDescending { it.count })

    /** Every behavior in [items] over [from, to], per bucket. */
    fun chart(items: List<TimelineItem>, from: Long, to: Long, offsetMs: (Long) -> Long = ::localOffset): Buckets =
        buckets(records(items, false), from, to, windowOffset(from, to, offsetMs))

    private fun flat(items: List<TimelineItem>) = items.flatMap { (it as? TimelineItem.Segment)?.members ?: listOf(it) }

    private fun records(items: List<TimelineItem>, routine: Boolean): List<Record> = flat(items).mapNotNull { item ->
        when (item) {
            is TimelineItem.AccessItem -> with(item.access) {
                // A refused attempt gave the app nothing, wherever it was.
                Record(t, end, count, item.category, !routine && !denied && unattended(state, screen), denied)
            }
            is TimelineItem.CallItem -> with(item.call) {
                Record(t, end, count, item.category, !routine && unattended(state, screen), false)
            }
            else -> null
        }
    }

    fun unattended(state: String?, screen: Boolean?): Boolean = ReportBuilder.isUnattended(state, screen)

    /**
     * Local days for a window longer than a day. Up to a day, the finest of [STEPS] that keeps it within
     * [MAX_SHORT] buckets, so a short session is told in minutes and a long one in hours; a window
     * starting at local midnight shows all 24 hours, the ones still to come empty, as a clock face would.
     */
    fun buckets(from: Long, to: Long, offsetMs: (Long) -> Long = ::localOffset): Buckets {
        val offset = offsetMs(from)
        val firstDay = Math.floorDiv(from + offset, DAY)
        val lastDay = if (to > from) Math.floorDiv(to - 1 + offsetMs(to - 1), DAY) else firstDay
        val wholeDay = Math.floorMod(from + offset, DAY) == 0L && lastDay <= firstDay
        val multiDay = !wholeDay && to - from > DAY
        val step = when {
            multiDay -> DAY
            wholeDay -> HOUR
            else -> STEPS.firstOrNull { step -> count(from, to, step, offset) <= MAX_SHORT } ?: HOUR
        }
        val bars = when {
            wholeDay -> maxOf(24, count(from, to, HOUR, offset)).coerceAtMost(MAX_BARS)
            step == DAY -> (lastDay - firstDay + 1).toInt().coerceIn(1, MAX_BARS)
            else -> count(from, to, step, offset).coerceIn(1, MAX_BARS)
        }
        return Buckets(Math.floorDiv(from + offset, step) * step - offset, step, IntArray(bars))
    }

    private fun count(from: Long, to: Long, step: Long, offset: Long): Int {
        val start = Math.floorDiv(from + offset, step) * step - offset
        return ((to - start + step - 1) / step).toInt()
    }

    private fun buckets(records: List<Record>, from: Long, to: Long, offsetMs: (Long) -> Long): Buckets {
        val b = buckets(from, to, offsetMs)
        records.forEach { r ->
            val i = indexForWindow(b, r.t, to, offsetMs)
            if (i !in 0 until b.size) return@forEach
            b.total[i] += r.count
        }
        return b
    }

    /** Bucket index for a record inside [from, to], keeping exact-boundary [t] == [to] in the last bucket. */
    internal fun indexForWindow(b: Buckets, t: Long, to: Long, offsetMs: (Long) -> Long = ::localOffset): Int {
        val i = index(b, t, offsetMs)
        return if (t == to && i == b.size && b.size > 0) b.size - 1 else i
    }

    /** The bucket [t] falls in. Days are counted on the local calendar, so a daylight-saving change does not shift them. */
    fun index(b: Buckets, t: Long, offsetMs: (Long) -> Long = ::localOffset): Int =
        if (b.stepMs < DAY) Math.floorDiv(t - b.start, b.stepMs).toInt()
        else (Math.floorDiv(t + offsetMs(t), DAY) - Math.floorDiv(b.start + offsetMs(b.start), DAY)).toInt()

    /** Where bucket [i] begins: local midnight for days, so a daylight-saving day is 23 or 25 hours. */
    fun startOf(b: Buckets, i: Int, offsetMs: (Long) -> Long = ::localOffset): Long {
        if (b.stepMs < DAY) return b.start + i * b.stepMs
        val targetDay = Math.floorDiv(b.start + offsetMs(b.start), DAY) + i
        val guess = b.start + i * DAY
        var candidate = targetDay * DAY - offsetMs(guess)
        if (Math.floorDiv(candidate + offsetMs(candidate), DAY) == targetDay) return candidate
        // Handle midnight DST transitions (e.g. 00:00 -> 01:00 spring-forward where local 00:00 does not exist).
        val probe = candidate + HOUR * 2
        val adjusted = targetDay * DAY - offsetMs(probe)
        if (Math.floorDiv(adjusted + offsetMs(adjusted), DAY) == targetDay) return adjusted
        var lo = adjusted
        var hi = probe
        while (lo < hi) {
            val mid = lo + (hi - lo) / 2
            if (Math.floorDiv(mid + offsetMs(mid), DAY) < targetDay) lo = mid + 1 else hi = mid
        }
        return lo
    }

    fun localOffset(t: Long): Long = java.time.ZoneId.systemDefault().rules.getOffset(java.time.Instant.ofEpochMilli(t)).totalSeconds * 1_000L

    /**
     * Returns an allocation-free offset function for [from]..[to] when using the default system
     * timezone, avoiding per-event TimeZone cloning and ZoneRules lookups across 30-day windows.
     */
    internal fun windowOffset(from: Long, to: Long, offsetMs: (Long) -> Long): (Long) -> Long {
        if (offsetMs !== ::localOffset) return offsetMs
        val rules = java.time.ZoneId.systemDefault().rules
        if (rules.isFixedOffset) {
            val fixed = rules.getOffset(java.time.Instant.EPOCH).totalSeconds * 1_000L
            return { fixed }
        }
        val lo = minOf(from, to) - 2 * DAY
        val hi = maxOf(from, to) + 2 * DAY
        val baseOffset = rules.getOffset(java.time.Instant.ofEpochMilli(lo)).totalSeconds * 1_000L
        val transitions = ArrayList<Pair<Long, Long>>(2)
        var cursor = java.time.Instant.ofEpochMilli(lo)
        while (true) {
            val next = rules.nextTransition(cursor) ?: break
            val instantMs = next.instant.toEpochMilli()
            if (instantMs > hi) break
            transitions += instantMs to (next.offsetAfter.totalSeconds * 1_000L)
            cursor = next.instant
        }
        if (transitions.isEmpty()) return { t -> if (t in lo..hi) baseOffset else rules.getOffset(java.time.Instant.ofEpochMilli(t)).totalSeconds * 1_000L }
        val times = LongArray(transitions.size) { transitions[it].first }
        val offsets = LongArray(transitions.size) { transitions[it].second }
        return { t ->
            if (t !in lo..hi) rules.getOffset(java.time.Instant.ofEpochMilli(t)).totalSeconds * 1_000L
            else {
                var off = baseOffset
                for (i in times.indices) {
                    if (t >= times[i]) off = offsets[i] else break
                }
                off
            }
        }
    }

    /** A month of days at most; longer windows are not offered. */
    const val MAX_BARS = 31
    /** Most buckets a window of under a day is cut into. */
    const val MAX_SHORT = 24
    private val STEPS = listOf(60_000L, 5 * 60_000L, 15 * 60_000L, 30 * 60_000L, 60 * 60_000L, 2 * 60 * 60_000L)
    const val HOUR = 3_600_000L
    const val DAY = 24 * HOUR
}
