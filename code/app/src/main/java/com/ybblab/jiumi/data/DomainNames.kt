// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

import java.net.InetAddress

/** Matches network destinations to prior DNS observations made by the same UID. */
class DomainNames(lookups: List<JiumiStore.Lookup>) {
    private data class Key(val uid: Int, val address: String)

    private val byAddress = buildMap<Key, MutableList<JiumiStore.Lookup>> {
        for (lookup in lookups.filter { it.uid >= 0 && it.rcode == 0 }.sortedBy { it.end }) {
            for (answer in lookup.answers) canonical(answer)?.let { address ->
                getOrPut(Key(lookup.uid, address)) { ArrayList() } += lookup
            }
        }
    }

    fun domainOf(uid: Int, addr: String, connectedAt: Long): String? {
        if (uid < 0 || byAddress.isEmpty()) return null
        val address = canonical(addr) ?: return null
        val matches = byAddress[Key(uid, address)] ?: return null
        var low = 0
        var high = matches.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (matches[middle].end <= connectedAt) low = middle + 1 else high = middle
        }
        // A folded row has no time per IP. Only its end proves that all its answers have been observed.
        val latest = matches.getOrNull(low - 1) ?: return null
        if (connectedAt - latest.end > LOOKBACK_MS) return null
        for (i in low - 2 downTo 0) {
            val candidate = matches[i]
            if (candidate.end != latest.end) break
            if (candidate.domain != latest.domain) return null
        }
        return latest.domain
    }

    companion object {
        /**
         * One spelling per address, so the probe's compressed IPv6 and Java's full form compare
         * equal. Only literal addresses are parsed; nothing is looked up.
         */
        fun canonical(addr: String): String? {
            // A month of records repeats the same few thousand addresses hundreds of thousands of times.
            synchronized(spellings) { spellings[addr] }?.let { return it.ifEmpty { null } }
            val spelled = spell(addr)
            synchronized(spellings) {
                if (spellings.size >= MAX_SPELLINGS) spellings.clear()
                spellings[addr] = spelled.orEmpty()
            }
            return spelled
        }

        private val spellings = HashMap<String, String>()
        private const val MAX_SPELLINGS = 50_000

        private fun spell(addr: String): String? {
            if (!isLiteralAddress(addr)) return null
            return runCatching { InetAddress.getByName(addr).hostAddress }.getOrNull()
        }

        private fun isLiteralAddress(addr: String): Boolean {
            if (addr.isEmpty()) return false
            if (':' !in addr) {
                var parts = 0
                var start = 0
                while (start <= addr.length) {
                    val dot = addr.indexOf('.', start).let { if (it < 0) addr.length else it }
                    val len = dot - start
                    if (len !in 1..3) return false
                    var v = 0
                    for (i in start until dot) {
                        val c = addr[i]
                        if (c !in '0'..'9') return false
                        v = v * 10 + (c - '0')
                    }
                    if (v > 255) return false
                    parts++
                    if (dot == addr.length) break
                    start = dot + 1
                }
                return parts == 4
            }
            // Reject strings like "1:2" that InetAddress.getByName would pass to DNS resolution.
            var colons = 0
            var doubleColons = 0
            var groupDigits = 0
            for (i in addr.indices) {
                when (val c = addr[i]) {
                    ':' -> {
                        colons++
                        if (i > 0 && addr[i - 1] == ':') {
                            doubleColons++
                            if (doubleColons > 1) return false
                        }
                        groupDigits = 0
                    }
                    '.' -> {
                        val lastColon = addr.lastIndexOf(':')
                        return colons >= 2 && isLiteralAddress(addr.substring(lastColon + 1))
                    }
                    in '0'..'9', in 'a'..'f', in 'A'..'F' -> {
                        groupDigits++
                        if (groupDigits > 4) return false
                    }
                    else -> return false
                }
            }
            return colons in 2..7 && (doubleColons == 1 || colons == 7)
        }

        /** Lookups this far before a window still name addresses inside it: answers are cached a while. */
        const val LOOKBACK_MS = 6 * 60 * 60 * 1000L
    }
}

/** A domain an app looked up over a window: how often, when last, and whether any lookup found it. */
data class DomainSummary(val domain: String, val lookups: Int, val last: Long, val found: Boolean)
