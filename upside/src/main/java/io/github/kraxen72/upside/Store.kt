package io.github.kraxen72.upside

import android.content.Context
import androidx.core.content.edit
import java.io.File

/** Upside's persisted state, in a private SharedPreferences file. */
internal class Store(context: Context) {
    private val prefs = context.getSharedPreferences("io.github.kraxen72.upside", Context.MODE_PRIVATE)
    private val dailyCheckMarker = File(context.noBackupFilesDir, "upside-daily-check")

    var tokens: Tokens?
        get() {
            val access = prefs.getString(ACCESS_TOKEN, null) ?: return null
            return Tokens(
                accessToken = access,
                accessExpiresAt = prefs.getLong(ACCESS_EXPIRES_AT, 0),
                refreshToken = prefs.getString(REFRESH_TOKEN, null),
                refreshExpiresAt = prefs.getLong(REFRESH_EXPIRES_AT, 0),
            )
        }
        set(value) = prefs.edit {
            putString(ACCESS_TOKEN, value?.accessToken)
            putLong(ACCESS_EXPIRES_AT, value?.accessExpiresAt ?: 0)
            putString(REFRESH_TOKEN, value?.refreshToken)
            putLong(REFRESH_EXPIRES_AT, value?.refreshExpiresAt ?: 0)
        }

    var account: String?
        get() = prefs.getString(ACCOUNT, null)
        set(value) = prefs.edit { putString(ACCOUNT, value) }

    var signInPrompted: Boolean
        get() = prefs.getBoolean(SIGN_IN_PROMPTED, false)
        set(value) = prefs.edit { putBoolean(SIGN_IN_PROMPTED, value) }

    /** Whether Upside asked for the notification permission outside of a sign-in. */
    var notificationsPrompted: Boolean
        get() = prefs.getBoolean(NOTIFICATIONS_PROMPTED, false)
        set(value) = prefs.edit { putBoolean(NOTIFICATIONS_PROMPTED, value) }

    /** Null until the user picks a mode, so a changed default in the host config still applies. */
    var checkMode: CheckMode?
        get() = prefs.getString(CHECK_MODE, null)?.let { name -> CheckMode.entries.firstOrNull { it.name == name } }
        set(value) = prefs.edit { putString(CHECK_MODE, value?.name) }

    var lastCheckMillis: Long?
        get() = prefs.getLong(LAST_CHECK, 0).takeIf { it > 0 }
        set(value) = prefs.edit { putLong(LAST_CHECK, value ?: 0) }

    var lastCheckAttemptMillis: Long
        get() = prefs.getLong(LAST_CHECK_ATTEMPT, 0)
        set(value) = prefs.edit { putLong(LAST_CHECK_ATTEMPT, value) }

    var skippedVersionCode: Long?
        get() = prefs.getLong(SKIPPED_VERSION, 0).takeIf { it > 0 }
        set(value) = prefs.edit { putLong(SKIPPED_VERSION, value ?: 0) }

    /**
     * Whether the daily WorkManager check is enqueued, as far as Upside last decided.
     *
     * Android backups contain the preferences but not WorkManager's jobs, so this is a file outside
     * the backup. A phone restored from one then schedules its own check.
     */
    var dailyCheckScheduled: Boolean
        get() = dailyCheckMarker.exists()
        set(value) {
            if (value) dailyCheckMarker.createNewFile() else dailyCheckMarker.delete()
        }

    /** Version whose notification was already posted, so each release notifies once. */
    var notifiedVersionCode: Long
        get() = prefs.getLong(NOTIFIED_VERSION, 0)
        set(value) = prefs.edit { putLong(NOTIFIED_VERSION, value) }

    /** The newer release found by the last check, with the place to download its APK from. */
    var pending: PendingUpdate?
        get() {
            val json = prefs.getString(PENDING_MANIFEST, null) ?: return null
            val manifest = runCatching { UpdateManifest.parse(json) }.getOrNull() ?: return null
            val url = prefs.getString(PENDING_URL, null)
            val apk = if (url != null) ApkSource.PublicUrl(url) else ApkSource.PrivateAsset(prefs.getLong(PENDING_ASSET, 0))
            return PendingUpdate(manifest, apk)
        }
        set(value) = prefs.edit {
            putString(PENDING_MANIFEST, value?.manifest?.toJson())
            putLong(PENDING_ASSET, (value?.apk as? ApkSource.PrivateAsset)?.id ?: 0)
            putString(PENDING_URL, (value?.apk as? ApkSource.PublicUrl)?.url)
        }

    /** OAuth `state` and PKCE verifier of the sign-in in progress; kept across process death. */
    var authRequest: Pair<String, String>?
        get() {
            val state = prefs.getString(AUTH_STATE, null) ?: return null
            val verifier = prefs.getString(AUTH_VERIFIER, null) ?: return null
            return state to verifier
        }
        set(value) = prefs.edit {
            putString(AUTH_STATE, value?.first)
            putString(AUTH_VERIFIER, value?.second)
        }

    fun clearSession() = prefs.edit {
        remove(ACCESS_TOKEN)
        remove(ACCESS_EXPIRES_AT)
        remove(REFRESH_TOKEN)
        remove(REFRESH_EXPIRES_AT)
        remove(ACCOUNT)
    }

    private companion object {
        const val ACCESS_TOKEN = "access_token"
        const val ACCESS_EXPIRES_AT = "access_expires_at"
        const val REFRESH_TOKEN = "refresh_token"
        const val REFRESH_EXPIRES_AT = "refresh_expires_at"
        const val ACCOUNT = "account"
        const val SIGN_IN_PROMPTED = "sign_in_prompted"
        const val NOTIFICATIONS_PROMPTED = "notifications_prompted"
        const val CHECK_MODE = "check_mode"
        const val LAST_CHECK = "last_check"
        const val LAST_CHECK_ATTEMPT = "last_check_attempt"
        const val SKIPPED_VERSION = "skipped_version"
        const val NOTIFIED_VERSION = "notified_version"
        const val PENDING_MANIFEST = "pending_manifest"
        const val PENDING_ASSET = "pending_asset"
        const val PENDING_URL = "pending_url"
        const val AUTH_STATE = "auth_state"
        const val AUTH_VERIFIER = "auth_verifier"
    }
}

internal data class PendingUpdate(val manifest: UpdateManifest, val apk: ApkSource)

/** Where to download a release's APK from. */
internal sealed interface ApkSource {
    /** A release asset in a private repository, readable with the user's token. */
    data class PrivateAsset(val id: Long) : ApkSource

    /** A download link of a public release. */
    data class PublicUrl(val url: String) : ApkSource
}
