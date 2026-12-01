// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.ZoneId

/**
 * Keeps the persistent notification while a monitoring session runs: how long it has run, the
 * session's summary when the user wants it, and a tap to open the Monitor screen. The
 * monitor itself runs outside the app; this only shows it. What it says is built by [MonitorNotice].
 */
class MonitorNotificationService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    private val refresh = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshNotice()
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(this, refresh, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = synchronized(lock) {
        val running = shown
        // A stop can race the service's queued start. Complete the foreground start before exiting.
        val notice = running ?: MonitorNotice.Running(System.currentTimeMillis(), SystemClock.elapsedRealtime(), null)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, MonitorNotice.RUNNING_ID, MonitorNotice.running(this, notice), type)
        if (running == null) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        } else {
            scheduleRefresh(this, running)
        }
        START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterReceiver(refresh)
        synchronized(lock) { handler.removeCallbacksAndMessages(null) }
        super.onDestroy()
    }

    private fun refreshNotice() = synchronized(lock) {
        shown?.let { running ->
            MonitorNotice.update(this, running)
            scheduleRefresh(this, running)
        }
        Unit
    }

    companion object {
        /** What the notification shows now; null while it is not shown. */
        private var shown: MonitorNotice.Running? = null
        private val lock = Any()
        private val handler = Handler(Looper.getMainLooper())

        private fun scheduleRefresh(context: Context, running: MonitorNotice.Running) {
            handler.removeCallbacksAndMessages(null)
            val app = context.applicationContext
            val delay = MonitorNotice.refreshDelay(running, SystemClock.elapsedRealtime(), Instant.now(), ZoneId.systemDefault())
            handler.postDelayed({
                synchronized(lock) {
                    if (shown == running) {
                        MonitorNotice.update(app, running)
                        scheduleRefresh(app, running)
                    }
                }
            }, delay)
        }

        /** Shows the notification for [running]; refused while the app is in the background. */
        fun show(context: Context, running: MonitorNotice.Running): Boolean = synchronized(lock) {
            shown = running
            runCatching { context.startForegroundService(Intent(context, MonitorNotificationService::class.java)) }
                .onFailure { shown = null }.isSuccess
        }

        /** Changes what the shown notification says; nothing when it is not shown for the same session. */
        fun update(context: Context, since: Long, change: (MonitorNotice.Running) -> MonitorNotice.Running) = synchronized(lock) {
            val current = shown?.takeIf { it.since == since } ?: return@synchronized
            val updated = change(current)
            if (updated == current) return@synchronized
            shown = updated
            MonitorNotice.update(context, updated)
            scheduleRefresh(context, updated)
        }

        fun hide(context: Context) = synchronized(lock) {
            shown = null
            handler.removeCallbacksAndMessages(null)
            context.stopService(Intent(context, MonitorNotificationService::class.java))
        }
    }
}
