package io.github.kraxen72.upside

import android.content.Context
import android.util.AtomicFile
import androidx.core.content.edit
import androidx.core.util.readText
import androidx.core.util.writeText
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Upside's persisted state: a private SharedPreferences file, and files that stay out of Android backups. */
internal class Store(context: Context) {
    private val prefs = context.getSharedPreferences("io.github.kraxen72.upside", Context.MODE_PRIVATE)
    private val dailyCheckMarker = File(context.noBackupFilesDir, "upside-daily-check")

    // the tokens open private repositories, so a backup must not contain them
    private val sessionFile = AtomicFile(File(context.noBackupFilesDir, "upside-session"))

    init {
        moveSessionOutOfPreferences()
    }

    /** The signed-in account, or null when signed out. */
    var session: Session?
        @Synchronized get() = try {
            Session.fromJson(sessionFile.readText())
        } catch (e: IOException) {
            null
        } catch (e: JSONException) {
            null
        }

        @Synchronized set(value) {
            if (value == null) sessionFile.delete() else sessionFile.writeText(value.toJson())
        }

    /** Replaces the tokens of [renewed]. Returns false when the user signed out or in again meanwhile. */
    @Synchronized
    fun renewTokens(renewed: Session, tokens: Tokens): Boolean {
        if (session != renewed) return false
        session = renewed.copy(tokens = tokens)
        return true
    }

    /** Upside kept the session in the preferences before version 0.3.0. */
    private fun moveSessionOutOfPreferences() {
        val accessToken = prefs.getString(ACCESS_TOKEN, null) ?: return
        val tokens = Tokens(
            accessToken = accessToken,
            accessExpiresAt = prefs.getLong(ACCESS_EXPIRES_AT, 0),
            refreshToken = prefs.getString(REFRESH_TOKEN, null),
            refreshExpiresAt = prefs.getLong(REFRESH_EXPIRES_AT, 0),
        )
        session = Session(prefs.getString(ACCOUNT, null).orEmpty(), tokens)
        prefs.edit {
            listOf(ACCESS_TOKEN, ACCESS_EXPIRES_AT, REFRESH_TOKEN, REFRESH_EXPIRES_AT, ACCOUNT).forEach(::remove)
        }
    }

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

    /** The newer release found by the last check, with the places to download its APKs from. */
    var pending: PendingUpdate?
        get() {
            val manifestJson = prefs.getString(PENDING_MANIFEST, null) ?: return null
            val downloadsJson = prefs.getString(PENDING_DOWNLOADS, null) ?: return null
            return runCatching { PendingUpdate.fromJson(manifestJson, downloadsJson) }.getOrNull()
        }
        set(value) = prefs.edit {
            putString(PENDING_MANIFEST, value?.manifest?.toJson())
            putString(PENDING_DOWNLOADS, value?.downloadsToJson())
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
        const val PENDING_DOWNLOADS = "pending_downloads"
        const val AUTH_STATE = "auth_state"
        const val AUTH_VERIFIER = "auth_verifier"
    }
}

/** A GitHub sign-in: the login name and its tokens. */
internal data class Session(val account: String, val tokens: Tokens) {
    fun toJson(): String = JSONObject()
        .put("account", account)
        .put("accessToken", tokens.accessToken)
        .put("accessExpiresAt", tokens.accessExpiresAt)
        .put("refreshToken", tokens.refreshToken)
        .put("refreshExpiresAt", tokens.refreshExpiresAt)
        .toString()

    companion object {
        fun fromJson(json: String): Session {
            val root = JSONObject(json)
            val tokens = Tokens(
                accessToken = root.getString("accessToken"),
                accessExpiresAt = root.getLong("accessExpiresAt"),
                refreshToken = root.optString("refreshToken").ifEmpty { null },
                refreshExpiresAt = root.getLong("refreshExpiresAt"),
            )
            return Session(root.getString("account"), tokens)
        }
    }
}

/**
 * A newer release and its APKs that suit this phone.
 *
 * @property downloads the APKs to try, best first. The last one is the universal APK. Upside removes
 *   an APK that turned out to be missing or invalid.
 */
internal data class PendingUpdate(val manifest: UpdateManifest, val downloads: List<ApkDownload>) {
    fun downloadsToJson(): String = JSONArray(downloads.map { it.toJson() }).toString()

    companion object {
        fun fromJson(manifestJson: String, downloadsJson: String): PendingUpdate {
            val manifest = UpdateManifest.parse(manifestJson)
            val array = JSONArray(downloadsJson)
            val downloads = (0 until array.length()).map { ApkDownload.fromJson(array.getJSONObject(it), manifest) }
            return PendingUpdate(manifest, downloads)
        }
    }
}

/** One APK of a release and where to get it. [abi] is null for the universal APK. */
internal data class ApkDownload(val abi: String?, val apk: ReleaseApk, val source: ApkSource) {
    fun toJson(): JSONObject {
        val json = JSONObject().put("abi", abi)
        return when (source) {
            is ApkSource.PrivateAsset -> json.put("assetId", source.id)
            is ApkSource.PublicUrl -> json.put("url", source.url)
        }
    }

    companion object {
        fun fromJson(json: JSONObject, manifest: UpdateManifest): ApkDownload {
            val abi = if (json.has("abi")) json.getString("abi") else null
            val apk = if (abi == null) manifest.apk else manifest.apksByAbi.getValue(abi)
            val source =
                if (json.has("url")) ApkSource.PublicUrl(json.getString("url"))
                else ApkSource.PrivateAsset(json.getLong("assetId"))
            return ApkDownload(abi, apk, source)
        }
    }
}

/** Where to download a release's APK from. */
internal sealed interface ApkSource {
    /** A release asset in a private repository, readable with the user's token. */
    data class PrivateAsset(val id: Long) : ApkSource

    /** A download link of a public release. */
    data class PublicUrl(val url: String) : ApkSource
}
