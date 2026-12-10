// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.dns

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The user's choice to record domains, kept across restarts. On, the DNS-only VPN runs whenever
 * the app's process does; the system asks the user once before the first VPN is set up.
 */
class DomainCapture(private val context: Context) {
    private val prefs = context.getSharedPreferences("jiumi_settings", Context.MODE_PRIVATE)
    private val _enabled = MutableStateFlow(prefs.getBoolean(KEY_ENABLED, false))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    val running: StateFlow<Boolean> get() = DomainVpnService.running
    val strictPrivateDns: StateFlow<Boolean> get() = DomainVpnService.strictPrivateDns

    /** Other apps' VPNs: Android tells only the owner a VPN's owner, so a network not ours is someone else's. */
    private val others = java.util.concurrent.ConcurrentHashMap.newKeySet<Network>()
    private val _vpnPresent = MutableStateFlow(false)
    /**
     * Another app's VPN is up on the phone: domains cannot be recorded then, and a proxy VPN hides
     * where apps really connect.
     */
    val vpnPresent: StateFlow<Boolean> = _vpnPresent.asStateFlow()

    private val _paused = MutableStateFlow(prefs.getBoolean(KEY_PAUSED, false))
    /**
     * Recording gave way to another app's VPN, which took the phone's one VPN slot; it starts again
     * on its own once that VPN is gone, as long as the consent given before still stands.
     */
    val paused: StateFlow<Boolean> = _paused.asStateFlow()
    @Volatile private var revokedAt = 0L
    private val createdAt = android.os.SystemClock.elapsedRealtime()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val resumeAfterOtherTask = Runnable { resumeAfterOther() }

    init {
        runCatching {
            context.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        if (caps.ownerUid == android.os.Process.myUid()) return
                        others += network
                        _vpnPresent.value = true
                        // Taken over just now: the VPN that replaced this one is the reason.
                        if (revokedAt != 0L && android.os.SystemClock.elapsedRealtime() - revokedAt < TAKEOVER_MS) markPaused(true)
                    }
                    override fun onLost(network: Network) {
                        if (!others.remove(network)) return
                        _vpnPresent.value = others.isNotEmpty()
                        if (others.isEmpty()) main.post(resumeAfterOtherTask)
                    }
                })
        }
    }

    /** The system's consent screen to show first, or null when the VPN may be set up now. */
    fun consentIntent(): Intent? = runCatching { VpnService.prepare(context) }.getOrNull()

    fun setEnabled(on: Boolean) {
        markPaused(false)
        prefs.edit().putBoolean(KEY_ENABLED, on).apply()
        _enabled.value = on
        if (on) DomainVpnService.start(context) else DomainVpnService.stop(context)
    }

    /**
     * Picks recording up again when it was enabled or paused for another VPN and consent still stands.
     * Safe to call from both process creation (which may run in the background, where Android refuses
     * startService) and Activity.onResume (where the start succeeds in the foreground).
     */
    fun resume() {
        if (_enabled.value && !running.value && !vpnPresent.value && consentIntent() == null) {
            DomainVpnService.start(context)
        }
        // Paused for a VPN that has gone since the process last ran: on cold start wait briefly for
        // NetworkCallback to report any VPN already up; once settled, resume immediately.
        if (_paused.value && others.isEmpty()) {
            main.removeCallbacks(resumeAfterOtherTask)
            val remaining = TAKEOVER_MS - (android.os.SystemClock.elapsedRealtime() - createdAt)
            if (remaining > 0L) main.postDelayed(resumeAfterOtherTask, remaining)
            else resumeAfterOther()
        }
    }

    private fun resumeAfterOther() {
        if (!_paused.value || others.isNotEmpty()) return
        // Without the earlier consent the system would ask again; the switch offers that instead.
        if (consentIntent() != null) return
        // Keep paused when Android refuses background startService so returning to the app resumes it.
        if (!DomainVpnService.start(context)) return
        markPaused(false)
        prefs.edit().putBoolean(KEY_ENABLED, true).apply()
        _enabled.value = true
    }

    private fun markPaused(on: Boolean) {
        if (_paused.value == on) return
        prefs.edit().putBoolean(KEY_PAUSED, on).apply()
        _paused.value = on
    }

    /** The VPN was taken away from outside; the choice follows, so it is not set up again unasked. */
    fun onRevoked(at: Long) {
        prefs.edit().putBoolean(KEY_ENABLED, false).apply()
        _enabled.value = false
        revokedAt = at
        if (others.isNotEmpty()) markPaused(true)
    }

    private companion object {
        const val KEY_ENABLED = "record_domains"
        const val KEY_PAUSED = "record_domains_paused"
        /** How soon after this VPN was revoked another must appear to count as having taken over. */
        const val TAKEOVER_MS = 15_000L
    }
}
