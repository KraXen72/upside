package io.github.kraxen72.upside.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.kraxen72.upside.R
import io.github.kraxen72.upside.UpdateManifest
import io.github.kraxen72.upside.UpdateStatus
import io.github.kraxen72.upside.Upside
import io.github.kraxen72.upside.UpsideState
import io.github.kraxen72.upside.UpsideTexts

/**
 * In-app update prompts for the main screen: the one-time sign-in dialog, a snackbar when an
 * update is available or ready, and the update dialog with changelog and "Skip this version".
 * Apps that do not require sign-in ask for the notification permission once instead.
 *
 * Pass the screen's [snackbarHostState] when it has a `Scaffold`; otherwise the host draws its
 * own snackbar at the bottom of the space it is placed in.
 */
@Composable
public fun UpsideUpdateHost(snackbarHostState: SnackbarHostState? = null) {
    if (!Upside.isInitialized) return
    val state by Upside.state.collectAsState()
    val ownSnackbarHost = remember { SnackbarHostState() }
    val snackbars = snackbarHostState ?: ownSnackbarHost

    val context = LocalContext.current
    LaunchedEffect(Unit) { Upside.askForNotifications(context) }
    UpdatePrompts(state, snackbars)

    if (snackbarHostState == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            SnackbarHost(ownSnackbarHost)
        }
    }
}

@Composable
internal fun UpdatePrompts(state: UpsideState, snackbars: SnackbarHostState) {
    val context = LocalContext.current
    var dialogOpen by rememberSaveable { mutableStateOf(false) }
    // the snackbar appears once per version and screen, and again when a download has finished
    var announcedVersion by rememberSaveable { mutableLongStateOf(0L) }

    if (state.needsSignIn && !state.signInPrompted) {
        SignInDialog(state.appName)
        return
    }

    val update = state.update
    val manifest = state.pendingUpdate
    val prompt = manifest != null && !state.isPendingUpdateSkipped &&
        (update is UpdateStatus.Available || update is UpdateStatus.Ready)

    // the effect stays in composition while the snackbar shows, so marking the version as
    // announced does not cancel the snackbar
    val announce = if (prompt && manifest != null) manifest else null
    LaunchedEffect(announce?.versionCode) {
        // a check reports the update as available for a moment before its download starts
        if (update is UpdateStatus.Downloading) announcedVersion = 0
        if (announce == null || announcedVersion == announce.versionCode) return@LaunchedEffect
        announcedVersion = announce.versionCode
        val message = context.getString(
            if (update is UpdateStatus.Ready) R.string.upside_snackbar_ready else R.string.upside_snackbar_available,
            announce.versionName,
        )
        val action = context.getString(R.string.upside_view)
        val result = snackbars.showSnackbar(message, actionLabel = action, duration = SnackbarDuration.Long)
        if (result == SnackbarResult.ActionPerformed) dialogOpen = true
    }

    if (dialogOpen && manifest != null && update is UpdateStatus.WithUpdate) {
        UpdateDialog(manifest, ready = update is UpdateStatus.Ready, onDismiss = { dialogOpen = false })
    }
}

@Composable
private fun SignInDialog(appName: String) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = { Upside.markSignInPrompted() },
        title = { Text(stringResource(R.string.upside_sign_in_prompt_title)) },
        text = { Text(stringResource(R.string.upside_sign_in_prompt, appName)) },
        confirmButton = {
            TextButton(onClick = {
                Upside.markSignInPrompted()
                Upside.signIn(context)
            }) { Text(stringResource(R.string.upside_sign_in)) }
        },
        dismissButton = {
            TextButton(onClick = { Upside.markSignInPrompted() }) { Text(stringResource(R.string.upside_not_now)) }
        },
    )
}

/** Changelog with Install (or Download), Skip this version, and Later. */
@Composable
internal fun UpdateDialog(manifest: UpdateManifest, ready: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.upside_update_dialog_title, manifest.versionName)) },
        text = {
            Text(
                text = UpsideTexts.changelog(context, manifest),
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                if (ready) Upside.install(context) else Upside.download()
            }) { Text(stringResource(if (ready) R.string.upside_install else R.string.upside_download)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    onDismiss()
                    Upside.skip(manifest.versionCode)
                }) { Text(stringResource(R.string.upside_skip)) }
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.upside_later)) }
            }
        },
    )
}
