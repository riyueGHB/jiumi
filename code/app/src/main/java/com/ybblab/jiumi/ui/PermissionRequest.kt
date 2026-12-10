// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ybblab.jiumi.R
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A permission request the system could not show. The system asks through its permission controller
 * (a system app); one frozen or removed leaves nothing to open the dialog, and the launch throws
 * instead of answering. [pkg] is that app's package, when the system named it.
 */
data class PermissionDialogUnavailable(val pkg: String?)

/** Runs [launch]; a dialog the system cannot open is reported, not thrown. Anything else is still thrown. */
internal fun launchPermissionRequest(launch: () -> Unit): PermissionDialogUnavailable? = try {
    launch()
    null
} catch (error: ActivityNotFoundException) {
    PermissionDialogUnavailable(requestedPackage(error.message))
} catch (error: SecurityException) {
    PermissionDialogUnavailable(requestedPackage(error.message))
}

/** The package an "Intent { … pkg=… }" in a launch failure was sent to. */
internal fun requestedPackage(message: String?): String? =
    message?.let { Regex("""\bpkg=([A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+)""").find(it)?.groupValues?.get(1) }

/** A permission dialog the system could not show, until the user has read why; shown over any page. */
object PermissionDialogProblem {
    val shown = MutableStateFlow<PermissionDialogUnavailable?>(null)
}

/**
 * Asks for [permission] through [launcher]. When the system cannot show the dialog, says which
 * system app is missing and that the permission can still be allowed in Settings, and returns false:
 * the caller goes on as if it were declined.
 */
fun requestPermissionOrExplain(launcher: ActivityResultLauncher<String>, permission: String): Boolean {
    val unavailable = launchPermissionRequest { launcher.launch(permission) } ?: return true
    android.util.Log.w("JiumiPermission", "Permission dialog unavailable for $permission (controller=${unavailable.pkg})")
    PermissionDialogProblem.shown.value = unavailable
    return false
}

/** Says why the permission dialog did not appear, and offers this app's settings, where it can still be allowed. */
@Composable
fun PermissionDialogProblemDialog() {
    val problem by PermissionDialogProblem.shown.collectAsStateWithLifecycle()
    val unavailable = problem ?: return
    val context = LocalContext.current
    val close = { PermissionDialogProblem.shown.value = null }
    ConfirmDialog(
        title = stringResource(R.string.permission_dialog_unavailable_title),
        text = {
            Text(unavailable.pkg?.let { stringResource(R.string.permission_dialog_unavailable_text, it) }
                ?: stringResource(R.string.permission_dialog_unavailable_text_unknown))
        },
        confirmLabel = stringResource(R.string.permission_dialog_unavailable_open),
        onConfirm = {
            close()
            runCatching {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        },
        onDismiss = close,
        warningIcon = true
    )
}
