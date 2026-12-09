// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.data

import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock

/**
 * Per-uid traffic from the system's own network statistics, which count every byte regardless of
 * how short a connection was. Reading them needs usage access, granted to this app when the monitor
 * starts. The system keeps these statistics in buckets of about two hours, so a range boundary is
 * approximate.
 */
class NetworkUsage(context: Context) {
    data class Traffic(val rx: Long, val tx: Long, val background: Long) {
        val total: Long get() = rx + tx
        operator fun plus(other: Traffic) = Traffic(rx + other.rx, tx + other.tx, background + other.background)
    }

    private data class Cached(val key: Pair<Long, Long>, val at: Long, val traffic: Map<Int, Traffic>)

    private val manager = context.getSystemService(NetworkStatsManager::class.java)
    @Volatile private var cached: Cached? = null

    fun clearCache() {
        cached = null
    }

    fun byUid(from: Long, to: Long, include: (Int) -> Boolean): Map<Int, Traffic> {
        val now = SystemClock.elapsedRealtime()
        val key = (from / BUCKET_MS) to (to / BUCKET_MS)
        val raw = cached?.takeIf { it.key == key && now - it.at < CACHE_TTL_MS }?.traffic ?: run {
            val result = HashMap<Int, Traffic>()
            for (type in NETWORK_TYPES) {
                @Suppress("DEPRECATION")
                val stats = runCatching { manager.querySummary(type, null, from, to) }.getOrNull() ?: continue
                stats.use {
                    val bucket = NetworkStats.Bucket()
                    while (it.getNextBucket(bucket)) {
                        val bytes = bucket.rxBytes + bucket.txBytes
                        if (bytes == 0L) continue
                        val background = if (bucket.state == NetworkStats.Bucket.STATE_FOREGROUND) 0L else bytes
                        result[bucket.uid] = (result[bucket.uid] ?: ZERO) + Traffic(bucket.rxBytes, bucket.txBytes, background)
                    }
                }
            }
            cached = Cached(key, now, result)
            result
        }
        return raw.filterKeys(include)
    }

    private companion object {
        @Suppress("DEPRECATION")
        val NETWORK_TYPES = listOf(ConnectivityManager.TYPE_WIFI, ConnectivityManager.TYPE_MOBILE, ConnectivityManager.TYPE_ETHERNET)
        val ZERO = Traffic(0, 0, 0)
        const val BUCKET_MS = 60_000L
        const val CACHE_TTL_MS = 30_000L
    }
}
