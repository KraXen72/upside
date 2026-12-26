package io.github.kraxen72.upside

import android.content.Context
import android.text.format.DateUtils

private val HEADING = Regex("^#{1,6}\\s+")
private val BULLET = Regex("^\\s*[*-]\\s+")
private val LINK = Regex("\\[([^]]+)]\\([^)]*\\)")
private val EMPHASIS = Regex("(\\*\\*|__|`)")

/** User-facing texts for [UpsideState], shared by the Compose and XML UIs. */
public object UpsideTexts {
    /**
     * One line describing the update status, e.g. "Version 1.10.0 is ready to install".
     *
     * Null when nothing is known except the last check's failure; show [error] alone then, since
     * "Not checked yet" or "Up to date" would contradict it.
     */
    public fun status(context: Context, state: UpsideState, now: Long = System.currentTimeMillis()): String? =
        when (val update = state.update) {
            UpdateStatus.Checking -> context.getString(R.string.upside_status_checking)
            UpdateStatus.Idle -> {
                val lastCheck = state.lastCheckMillis
                if (state.error != null) {
                    null
                } else if (lastCheck == null) {
                    context.getString(R.string.upside_status_never_checked)
                } else {
                    val ago = DateUtils.getRelativeTimeSpanString(lastCheck, now, DateUtils.MINUTE_IN_MILLIS)
                    context.getString(R.string.upside_status_up_to_date, ago)
                }
            }
            is UpdateStatus.Available ->
                if (state.isPendingUpdateSkipped) context.getString(R.string.upside_status_skipped, update.manifest.versionName)
                else context.getString(R.string.upside_status_available, update.manifest.versionName)
            is UpdateStatus.Downloading -> context.getString(
                R.string.upside_status_downloading,
                update.manifest.versionName,
                (update.progress * 100).toInt(),
            )
            is UpdateStatus.Ready ->
                if (state.isPendingUpdateSkipped) context.getString(R.string.upside_status_skipped, update.manifest.versionName)
                else context.getString(R.string.upside_status_ready, update.manifest.versionName)
            is UpdateStatus.Installing -> context.getString(R.string.upside_status_installing, update.manifest.versionName)
        }

    public fun error(context: Context, error: UpsideError): String {
        val detail = error.detail.orEmpty()
        return when (error.kind) {
            UpsideError.Kind.NO_ACCESS -> context.getString(R.string.upside_error_no_access, detail)
            UpsideError.Kind.NO_RELEASE -> context.getString(R.string.upside_error_no_release, detail)
            UpsideError.Kind.SESSION_EXPIRED -> context.getString(R.string.upside_error_session_expired)
            UpsideError.Kind.NETWORK -> context.getString(R.string.upside_error_network)
            UpsideError.Kind.INVALID_RELEASE -> context.getString(R.string.upside_error_invalid_release, detail)
            UpsideError.Kind.INCOMPATIBLE -> context.getString(R.string.upside_error_incompatible, detail)
            UpsideError.Kind.SIGN_IN_FAILED -> context.getString(R.string.upside_error_sign_in_failed, detail)
            UpsideError.Kind.INSTALL_FAILED -> context.getString(R.string.upside_error_install_failed, detail)
        }
    }

    public fun checkMode(context: Context, mode: CheckMode): String = context.getString(
        when (mode) {
            CheckMode.AUTOMATIC -> R.string.upside_mode_automatic
            CheckMode.ON_OPEN -> R.string.upside_mode_on_open
            CheckMode.NEVER -> R.string.upside_mode_never
        },
    )

    /** Changelog markdown as plain text: headings, emphasis and link targets removed. */
    public fun changelog(context: Context, manifest: UpdateManifest): String {
        val text = manifest.changelog.trim()
        if (text.isEmpty()) return context.getString(R.string.upside_no_changelog)
        return text.lines().joinToString("\n") { line ->
            line.replace(HEADING, "")
                .replace(BULLET, "• ")
                .replace(LINK, "$1")
                .replace(EMPHASIS, "")
        }
    }
}
