package io.github.kraxen72.upside

import android.net.Uri
import android.os.Build
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.coroutines.coroutineContext

/** Facts about the running app that [Updater] needs. */
internal data class AppInfo(
    val packageName: String,
    val appName: String,
    val versionName: String,
    val versionCode: Long,
    val sdkInt: Int = Build.VERSION.SDK_INT,
    /** The processor type (ABI) this phone prefers, such as `arm64-v8a`. */
    val abi: String = Build.SUPPORTED_ABIS.first(),
)

/**
 * Checks GitHub for releases, downloads and verifies APKs, and owns the sign-in session.
 *
 * Operations that touch the network run one at a time. Side effects outside Upside's own
 * state (notifications, scheduling, activities) belong to the callers.
 */
internal class Updater(
    private val config: UpsideConfig,
    private val app: AppInfo,
    private val store: Store,
    private val github: GitHub,
    private val verifier: ApkVerifier,
    private val apkDir: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(initialState())
    val state: StateFlow<UpsideState> = mutableState.asStateFlow()

    val redirectUri: String
        get() = when (config.redirectUri) {
            RedirectUri.SHARED -> "upside://auth/${app.packageName}"
            RedirectUri.PER_APP -> "upside://${app.packageName}/auth"
        }

    // ---- sign-in -------------------------------------------------------------------------------

    /** Starts a sign-in and returns GitHub's authorize URL to open in the browser. */
    fun beginSignIn(): String {
        val requestState = randomToken()
        val verifier = randomToken()
        store.authRequest = requestState to verifier
        return github.authorizeUrl(redirectUri, requestState, codeChallenge(verifier))
    }

    /** Finishes a sign-in from GitHub's redirect. Returns true when the user is now signed in. */
    suspend fun completeSignIn(redirect: Uri): Boolean = withContext(Dispatchers.IO) {
        val request = store.authRequest
        val code = redirect.getQueryParameter("code")
        val failure = when {
            request == null -> "no sign-in was in progress"
            // comes first: websites and other apps can open this link too, with an error text of their own
            redirect.getQueryParameter("state") != request.first -> "the sign-in response did not match the request"
            redirect.getQueryParameter("error") != null ->
                redirect.getQueryParameter("error_description") ?: redirect.getQueryParameter("error")
            code == null -> "GitHub sent no authorization code"
            else -> null
        }
        store.authRequest = null
        if (failure != null || request == null || code == null) {
            mutableState.update { it.copy(error = UpsideError(UpsideError.Kind.SIGN_IN_FAILED, failure)) }
            return@withContext false
        }

        mutableState.update { it.copy(isSigningIn = true, error = null) }
        try {
            val tokens = github.exchangeCode(code, redirectUri, request.second)
            val login = github.login(tokens.accessToken)
            store.session = Session(login, tokens)
            mutableState.update { it.copy(account = login, isSigningIn = false) }
            true
        } catch (e: IOException) {
            val error = UpsideError(UpsideError.Kind.SIGN_IN_FAILED, e.message)
            mutableState.update { it.copy(isSigningIn = false, error = error) }
            false
        } catch (e: JSONException) {
            val error = UpsideError(UpsideError.Kind.SIGN_IN_FAILED, e.message)
            mutableState.update { it.copy(isSigningIn = false, error = error) }
            false
        }
    }

    fun signOut() {
        store.session = null
        mutableState.update { it.copy(account = null, error = null) }
    }

    // ---- preferences ---------------------------------------------------------------------------

    fun setCheckMode(mode: CheckMode) {
        store.checkMode = mode
        mutableState.update { it.copy(checkMode = mode) }
    }

    fun skip(versionCode: Long) {
        store.skippedVersionCode = versionCode
        mutableState.update { it.copy(skippedVersionCode = versionCode) }
    }

    fun markSignInPrompted() {
        store.signInPrompted = true
        mutableState.update { it.copy(signInPrompted = true) }
    }

    /**
     * True when Upside should ask for the notification permission now; marks it asked.
     *
     * Only the daily check needs notifications, and apps with sign-in ask after signing in.
     */
    fun claimNotificationPrompt(): Boolean {
        val state = state.value
        if (state.requiresSignIn || state.checkMode != CheckMode.AUTOMATIC || store.notificationsPrompted) return false
        store.notificationsPrompted = true
        return true
    }

    /** True when the update was already announced in a notification; marks it announced. */
    fun claimNotification(versionCode: Long, ready: Boolean): Boolean {
        // ready notifications use a separate marker (negative) so "available" does not suppress them
        val marker = if (ready) -versionCode else versionCode
        if (store.notifiedVersionCode == marker) return true
        store.notifiedVersionCode = marker
        return false
    }

    val lastCheckAttemptMillis: Long get() = store.lastCheckAttemptMillis

    // ---- check ---------------------------------------------------------------------------------

    /** Size in bytes of the APK that [download] fetches for the pending update. */
    val pendingApkSize: Long? get() = store.pending?.downloads?.first()?.apk?.size

    /** Looks for a newer release. Returns the failure, or null on success. */
    suspend fun check(): UpsideError? = mutex.withLock {
        withContext(Dispatchers.IO) {
            store.lastCheckAttemptMillis = now()
            mutableState.update { it.copy(update = UpdateStatus.Checking) }
            try {
                findUpdate()
                mutableState.update { it.copy(error = null) }
                null
            } catch (e: Exception) {
                fail(e)
            } finally {
                mutableState.update { it.copy(update = statusFromStore()) }
            }
        }
    }

    private fun findUpdate() {
        val release = if (config.requiresSignIn) latestPrivateRelease() else latestPublicRelease()
        val manifest = UpdateManifest.parse(release.manifestJson)
        if (manifest.applicationId != app.packageName) {
            throw InvalidReleaseException("$MANIFEST_NAME is for ${manifest.applicationId}, not ${app.packageName}")
        }

        store.lastCheckMillis = now()
        mutableState.update { it.copy(lastCheckMillis = store.lastCheckMillis) }

        if (manifest.versionCode <= app.versionCode) {
            clearPending()
            return
        }
        if (manifest.minSdk > app.sdkInt) {
            clearPending()
            throw IncompatibleException(manifest.minSdk)
        }

        val known = store.pending?.takeIf { it.manifest == manifest }
        // the known downloads no longer contain an APK that was missing or invalid
        val abis = known?.downloads?.map { it.abi } ?: suitableAbis(manifest)
        val downloads = findDownloads(release, manifest, abis)
        if (known == null) clearPending()
        store.pending = PendingUpdate(manifest, downloads)
    }

    /**
     * The release's APKs to try on this phone, best first; null stands for the universal APK.
     *
     * Only the phone's preferred ABI counts. A 64-bit phone can also run a 32-bit APK, but the
     * universal APK serves it better.
     */
    private fun suitableAbis(manifest: UpdateManifest): List<String?> =
        if (app.abi in manifest.apksByAbi) listOf(app.abi, null) else listOf(null)

    /** Locates the APKs for [abis], leaving out one for a single ABI that the release lacks. */
    private fun findDownloads(release: LatestRelease, manifest: UpdateManifest, abis: List<String?>): List<ApkDownload> =
        abis.mapNotNull { abi ->
            val apk = if (abi == null) manifest.apk else manifest.apksByAbi.getValue(abi)
            try {
                ApkDownload(abi, apk, release.findApk(apk))
            } catch (e: InvalidReleaseException) {
                if (abi == null) throw e
                null
            }
        }

    /** The latest release's `update.json`, and how to find an APK it describes. */
    private class LatestRelease(val manifestJson: String, val findApk: (ReleaseApk) -> ApkSource)

    private fun latestPrivateRelease(): LatestRelease {
        val release = withToken { token -> github.latestRelease(config.repo, token) }
        val manifestAsset = release.assets.firstOrNull { it.name == MANIFEST_NAME }
            ?: throw InvalidReleaseException("release ${release.tag} has no $MANIFEST_NAME")
        val manifestJson = withToken { token -> github.openAsset(config.repo, manifestAsset.id, token).readManifest() }

        return LatestRelease(manifestJson) { apk ->
            val apkAsset = release.assets.firstOrNull { it.name == apk.name }
                ?: throw InvalidReleaseException("release ${release.tag} has no ${apk.name}")
            if (apkAsset.size != apk.size) {
                throw InvalidReleaseException("${apk.name} has ${apkAsset.size} bytes, $MANIFEST_NAME says ${apk.size}")
            }
            ApkSource.PrivateAsset(apkAsset.id)
        }
    }

    private fun latestPublicRelease(): LatestRelease {
        val manifestUrl = github.latestPublicAssetUrl(config.repo, MANIFEST_NAME)
        val manifestJson = openPublicAsset(manifestUrl).readManifest()

        return LatestRelease(manifestJson) { apk ->
            // the release's assets share one address, up to the file name
            ApkSource.PublicUrl(URL(manifestUrl, Uri.encode(apk.name)).toString())
        }
    }

    private fun openPublicAsset(url: URL, offset: Long = 0): HttpURLConnection = try {
        github.openPublicAsset(url, offset)
    } catch (e: HttpStatusException) {
        if (e.status != 404) throw e
        val (tag, assetName) = url.path.split('/').takeLast(2).map(Uri::decode)
        throw InvalidReleaseException("release $tag has no $assetName")
    }

    private fun HttpURLConnection.readManifest(): String = inputStream.use { input ->
        val content = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            content.write(buffer, 0, count)
            if (content.size() > MAX_MANIFEST_BYTES) throw InvalidReleaseException("$MANIFEST_NAME is too large")
        }
        content.toByteArray().decodeToString()
    }

    // ---- download ------------------------------------------------------------------------------

    /**
     * Downloads and verifies the pending update's APK. Returns the failure, or null on success.
     *
     * An interrupted download continues where it stopped. Android ends background work after ten
     * minutes, so a large APK can need several runs. When the APK for this phone's processor is
     * missing or invalid, the universal APK is downloaded in the same run.
     */
    suspend fun download(): UpsideError? = mutex.withLock {
        withContext(Dispatchers.IO) {
            val pending = store.pending ?: return@withContext null
            val manifest = pending.manifest
            if (apkFile(manifest).exists()) {
                mutableState.update { it.copy(update = UpdateStatus.Ready(manifest)) }
                return@withContext null
            }

            mutableState.update { it.copy(update = UpdateStatus.Downloading(manifest, 0f)) }
            try {
                fetchFirstValidApk(pending)
                mutableState.update { it.copy(error = null) }
                null
            } catch (e: Exception) {
                fail(e)
            } finally {
                mutableState.update { it.copy(update = statusFromStore()) }
            }
        }
    }

    /** Fetches the best APK of [pending]; when that one is missing or invalid, forgets it and tries the next. */
    private suspend fun fetchFirstValidApk(pending: PendingUpdate) {
        try {
            fetchValidApk(pending.manifest, pending.downloads.first())
        } catch (e: InvalidReleaseException) {
            val others = pending.downloads.drop(1)
            if (others.isEmpty()) throw e

            val fallback = pending.copy(downloads = others)
            store.pending = fallback
            fetchFirstValidApk(fallback)
        }
    }

    private suspend fun fetchValidApk(manifest: UpdateManifest, download: ApkDownload) {
        val partial = File(apkDir, "${manifest.versionCode}-${download.abi ?: "universal"}-partial.apk")
        try {
            fetchApk(manifest, download, partial)
            verifier.check(partial, manifest)?.let { throw InvalidReleaseException(it) }
        } catch (e: InvalidReleaseException) {
            partial.delete()
            throw e
        }
        if (!partial.renameTo(apkFile(manifest))) throw IOException("could not move the downloaded APK")
    }

    private suspend fun fetchApk(manifest: UpdateManifest, download: ApkDownload, target: File) {
        val apk = download.apk
        apkDir.mkdirs()
        val offset = target.length().takeIf { it < apk.size } ?: 0L
        if (apkDir.usableSpace < apk.size - offset) throw IOException("not enough free space for the APK")

        val connection = when (val source = download.source) {
            is ApkSource.PrivateAsset -> withToken { token -> github.openAsset(config.repo, source.id, token, offset) }
            is ApkSource.PublicUrl -> openPublicAsset(URL(source.url), offset)
        }
        // a server that can't continue answers 200 with the whole file
        val continues = connection.responseCode == HttpURLConnection.HTTP_PARTIAL

        val digest = MessageDigest.getInstance("SHA-256")
        if (continues) digest.updateFrom(target)
        var written = if (continues) offset else 0L
        var reportedPercent = -1

        connection.inputStream.use { input ->
            FileOutputStream(target, continues).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    coroutineContext.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    written += count
                    if (written > apk.size) throw InvalidReleaseException("the APK is larger than $MANIFEST_NAME says")
                    digest.update(buffer, 0, count)
                    output.write(buffer, 0, count)

                    val percent = (written * 100 / apk.size).toInt()
                    if (percent != reportedPercent) {
                        reportedPercent = percent
                        mutableState.update { it.copy(update = UpdateStatus.Downloading(manifest, percent / 100f)) }
                    }
                }
            }
        }

        if (written != apk.size) throw IOException("download ended after $written of ${apk.size} bytes")
        val sha256 = with(ApkVerifier) { digest.digest().toHex() }
        if (sha256 != apk.sha256) throw InvalidReleaseException("the APK's SHA-256 does not match $MANIFEST_NAME")
    }

    private fun MessageDigest.updateFrom(file: File) = file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            update(buffer, 0, count)
        }
    }

    // ---- install -------------------------------------------------------------------------------

    /** The verified APK of the pending update, or null when none is downloaded. */
    fun readyApk(): Pair<UpdateManifest, File>? {
        val manifest = store.pending?.manifest ?: return null
        val file = apkFile(manifest)
        return if (file.exists()) manifest to file else null
    }

    fun setInstalling(installing: Boolean) {
        mutableState.update { current ->
            val manifest = current.pendingUpdate ?: return@update current
            current.copy(update = if (installing) UpdateStatus.Installing(manifest) else statusFromStore())
        }
    }

    fun reportInstallFailure(message: String?) {
        mutableState.update {
            it.copy(update = statusFromStore(), error = UpsideError(UpsideError.Kind.INSTALL_FAILED, message))
        }
    }

    // ---- helpers -------------------------------------------------------------------------------

    private fun initialState(): UpsideState {
        // an update that is now installed (or older) is no longer pending
        val pending = store.pending
        val isInstalled = pending != null && pending.manifest.versionCode <= app.versionCode
        // a restored backup can contain the pending update of a phone with another processor
        val isForOtherPhone = pending != null && pending.downloads.any { it.abi != null && it.abi != app.abi }
        if (pending == null || isInstalled || isForOtherPhone) clearPending()

        return UpsideState(
            appName = app.appName,
            installedVersionName = app.versionName,
            installedVersionCode = app.versionCode,
            isConfigured = config.isConfigured,
            account = store.session?.account,
            isSigningIn = false,
            signInPrompted = store.signInPrompted,
            checkMode = store.checkMode ?: config.defaultCheckMode,
            lastCheckMillis = store.lastCheckMillis,
            skippedVersionCode = store.skippedVersionCode,
            update = statusFromStore(),
            error = null,
            requiresSignIn = config.requiresSignIn,
        )
    }

    private fun statusFromStore(): UpdateStatus {
        val manifest = store.pending?.manifest ?: return UpdateStatus.Idle
        return if (apkFile(manifest).exists()) UpdateStatus.Ready(manifest) else UpdateStatus.Available(manifest)
    }

    private fun clearPending() {
        store.pending = null
        apkDir.listFiles()?.forEach { it.delete() }
    }

    private fun apkFile(manifest: UpdateManifest) = File(apkDir, "${manifest.versionCode}.apk")

    private val releaseNotFound: UpsideError.Kind
        get() = if (config.requiresSignIn) UpsideError.Kind.NO_ACCESS else UpsideError.Kind.NO_RELEASE

    private fun fail(e: Exception): UpsideError {
        val error = when (e) {
            is SessionExpiredException -> UpsideError(UpsideError.Kind.SESSION_EXPIRED)
            is IncompatibleException -> UpsideError(UpsideError.Kind.INCOMPATIBLE, e.minSdk.toString())
            is HttpStatusException ->
                if (e.status == 404) UpsideError(releaseNotFound, config.repo)
                else UpsideError(UpsideError.Kind.NETWORK, e.message)
            is InvalidReleaseException, is InvalidManifestException, is JSONException ->
                UpsideError(UpsideError.Kind.INVALID_RELEASE, e.message)
            is IOException -> UpsideError(UpsideError.Kind.NETWORK, e.message)
            else -> throw e
        }
        mutableState.update { it.copy(error = error, account = store.session?.account) }
        return error
    }

    /** Runs [request] with a valid access token, refreshing it once when GitHub rejects it. */
    private fun <T> withToken(request: (String) -> T): T {
        val session = store.session ?: throw SessionExpiredException()
        val tokens = session.tokens
        val fresh = tokens.accessExpiresAt == 0L || now() < tokens.accessExpiresAt - EXPIRY_MARGIN_MILLIS
        val accessToken = if (fresh) tokens.accessToken else refresh(session).accessToken
        return try {
            request(accessToken)
        } catch (e: HttpStatusException) {
            if (e.status != 401) throw e
            request(refresh(store.session ?: throw SessionExpiredException()).accessToken)
        }
    }

    private fun refresh(session: Session): Tokens {
        val tokens = session.tokens
        val refreshToken = tokens.refreshToken
        val refreshExpired = tokens.refreshExpiresAt != 0L && now() >= tokens.refreshExpiresAt
        if (refreshToken == null || refreshExpired) expireSession()

        val refreshed = try {
            github.refresh(refreshToken!!)
        } catch (e: OAuthException) {
            expireSession()
        } catch (e: HttpStatusException) {
            // others, such as 403 and 429 for too many requests, are temporary
            if (e.status in REJECTED_STATUSES) expireSession() else throw e
        }
        if (!store.renewTokens(session, refreshed)) throw SessionExpiredException()
        return refreshed
    }

    private fun expireSession(): Nothing {
        store.session = null
        throw SessionExpiredException()
    }

    private class SessionExpiredException : Exception()

    private class IncompatibleException(val minSdk: Int) : Exception()

    private class InvalidReleaseException(message: String) : Exception(message)

    companion object {
        const val MANIFEST_NAME = "update.json"
        private const val EXPIRY_MARGIN_MILLIS = 5 * 60_000L

        /** Leaves room for GitHub's longest release notes, 125,000 characters. */
        private const val MAX_MANIFEST_BYTES = 1024 * 1024

        /** Answers that mean GitHub does not accept the refresh token or the GitHub App anymore. */
        private val REJECTED_STATUSES = setOf(400, 401, 404)

        private fun randomToken(): String {
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            return base64Url(bytes)
        }

        private fun codeChallenge(verifier: String): String =
            base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

        private fun base64Url(bytes: ByteArray): String =
            Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    }
}
