package io.github.kraxen72.upside.xml

import android.app.Activity
import android.content.Context
import android.view.View
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import io.github.kraxen72.upside.R
import io.github.kraxen72.upside.UpdateManifest
import io.github.kraxen72.upside.UpdateStatus
import io.github.kraxen72.upside.Upside
import io.github.kraxen72.upside.UpsideState
import io.github.kraxen72.upside.UpsideTexts
import kotlinx.coroutines.launch

/**
 * In-app update prompts for View-based screens, styled by the host's Material Components theme.
 *
 * Call [attach] in the main activity's `onCreate`. While the activity is started it shows the
 * one-time sign-in dialog and a snackbar when an update is available or ready; the snackbar's
 * "View" action opens [showUpdateDialog]. Apps that do not require sign-in ask for the
 * notification permission once instead of showing the sign-in dialog.
 */
public object UpsideDialogs {
    /**
     * Version whose snackbar was shown in this process, so it appears once per release, and again
     * when a download has finished.
     */
    private var announcedVersion = 0L

    public fun attach(activity: ComponentActivity) {
        if (!Upside.isInitialized) return
        var signInDialog: AlertDialog? = null

        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                Upside.askForNotifications(activity)
                Upside.state.collect { state ->
                    if (needsSignInPrompt(state)) {
                        if (signInDialog == null) signInDialog = showSignInDialog(activity, state.appName)
                    } else {
                        signInDialog?.dismiss()
                        signInDialog = null
                        announce(activity, state)
                    }
                }
            }
        }
    }

    /** Shows the changelog with Install (or Download), "Skip this version" and Later. */
    public fun showUpdateDialog(context: Context, manifest: UpdateManifest, ready: Boolean): AlertDialog =
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.upside_update_dialog_title, manifest.versionName))
            .setMessage(UpsideTexts.changelog(context, manifest))
            .setPositiveButton(if (ready) R.string.upside_install else R.string.upside_download) { _, _ ->
                if (ready) Upside.install(context) else Upside.download()
            }
            .setNeutralButton(R.string.upside_skip) { _, _ -> Upside.skip(manifest.versionCode) }
            .setNegativeButton(R.string.upside_later, null)
            .show()
            .also(::tintButtons)

    /**
     * Colors the buttons with the theme's accent. Material dialogs use colorPrimary, which some
     * dark themes (uhabits2's) set to black, leaving black text on a dark dialog.
     */
    private fun tintButtons(dialog: AlertDialog) {
        val accent = android.util.TypedValue()
        if (!dialog.context.theme.resolveAttribute(androidx.appcompat.R.attr.colorAccent, accent, true)) return
        val color = if (accent.resourceId != 0) dialog.context.getColor(accent.resourceId) else accent.data
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)
            .forEach { dialog.getButton(it)?.setTextColor(color) }
    }

    private fun needsSignInPrompt(state: UpsideState) =
        state.needsSignIn && !state.signInPrompted

    private fun showSignInDialog(activity: Activity, appName: String): AlertDialog =
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.upside_sign_in_prompt_title)
            .setMessage(activity.getString(R.string.upside_sign_in_prompt, appName))
            .setPositiveButton(R.string.upside_sign_in) { _, _ -> Upside.signIn(activity) }
            .setNegativeButton(R.string.upside_not_now, null)
            .setOnDismissListener { Upside.markSignInPrompted() }
            .show()
            .also(::tintButtons)

    internal fun announce(activity: Activity, state: UpsideState) {
        val update = state.update
        // a check reports the update as available for a moment before its download starts
        if (update is UpdateStatus.Downloading) announcedVersion = 0
        val manifest = state.pendingUpdate ?: return
        if (state.isPendingUpdateSkipped || manifest.versionCode == announcedVersion) return
        val ready = update is UpdateStatus.Ready
        if (!ready && update !is UpdateStatus.Available) return

        val root = activity.findViewById<View>(android.R.id.content) ?: return
        announcedVersion = manifest.versionCode
        val message = activity.getString(
            if (ready) R.string.upside_snackbar_ready else R.string.upside_snackbar_available,
            manifest.versionName,
        )
        Snackbar.make(root, message, Snackbar.LENGTH_LONG)
            .setAction(R.string.upside_view) { showUpdateDialog(activity, manifest, ready) }
            .show()
    }
}
