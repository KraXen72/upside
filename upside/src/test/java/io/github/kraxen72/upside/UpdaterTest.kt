package io.github.kraxen72.upside

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.security.MessageDigest
import android.util.Base64

private const val INSTALLED_VERSION = 10L
private const val START_MILLIS = 1_700_000_000_000L
private const val HOUR_MILLIS = 3_600_000L

@RunWith(RobolectricTestRunner::class)
class UpdaterTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var github: FakeGitHub
    private lateinit var store: Store
    private lateinit var apkDir: File
    private var clock = START_MILLIS

    /** What the fake archive reader reports for a downloaded APK; null means "not an APK". */
    private var archiveSigners: Set<String>? = setOf(SIGNER)

    @Before
    fun setUp() {
        github = FakeGitHub()
        store = Store(ApplicationProvider.getApplicationContext())
        apkDir = File(temp.root, "upside")
    }

    @After
    fun tearDown() = github.close()

    private fun updater(
        installedVersion: Long = INSTALLED_VERSION,
        sdkInt: Int = 34,
        config: UpsideConfig = UpsideConfig(REPO, "client-id", "client-secret", notificationIcon = 0),
        abi: String = "arm64-v8a",
    ): Updater {
        val verifier = ApkVerifier(
            readArchive = { _ -> archiveSigners?.let { PackageIdentity(PACKAGE, github.manifest.versionCode, it) } },
            installed = { PackageIdentity(PACKAGE, installedVersion, setOf(SIGNER)) },
        )
        return Updater(
            config = config,
            app = AppInfo(PACKAGE, "App", "1.0.0", installedVersion, sdkInt, abi),
            store = store,
            github = github.client { clock },
            verifier = verifier,
            apkDir = apkDir,
            now = { clock },
        )
    }

    /** An updater for an app whose repository is public. */
    private fun publicUpdater(repo: String = REPO): Updater {
        github.isPublic = true
        return updater(config = UpsideConfig(repo, notificationIcon = 0, requiresSignIn = false))
    }

    private fun signIn(accessExpiresAt: Long = 0) {
        store.session = Session("friend", Tokens("access-1", accessExpiresAt, "refresh-1", 0))
    }

    // ---- check ---------------------------------------------------------------------------------

    @Test
    fun `reports the newer release as available when its version code is higher`() = runTest {
        signIn()
        val updater = updater()

        val error = updater.check()

        assertNull(error)
        val state = updater.state.value
        assertEquals(UpdateStatus.Available(github.manifest.build()), state.update)
        assertEquals(START_MILLIS, state.lastCheckMillis)
        assertNull(state.error)
    }

    @Test
    fun `stays idle when the latest release is the installed version`() = runTest {
        signIn()
        github.manifest = ManifestBuilder(versionCode = INSTALLED_VERSION)
        val updater = updater()

        val error = updater.check()

        assertNull(error)
        assertEquals(UpdateStatus.Idle, updater.state.value.update)
        assertNull(store.pending)
    }

    @Test
    fun `reports no access when GitHub hides the repository`() = runTest {
        signIn()
        github.releaseStatus = 404
        val updater = updater()

        val error = updater.check()

        assertEquals(UpsideError(UpsideError.Kind.NO_ACCESS, REPO), error)
        assertEquals(UpdateStatus.Idle, updater.state.value.update)
        assertNull(updater.state.value.lastCheckMillis)
    }

    @Test
    fun `rejects an update json written for another app`() = runTest {
        signIn()
        github.manifest = ManifestBuilder(applicationId = "com.example.other")
        val updater = updater()

        val error = updater.check()

        assertEquals(UpsideError.Kind.INVALID_RELEASE, error?.kind)
        assertNull(store.pending)
    }

    @Test
    fun `rejects a malformed update json`() = runTest {
        signIn()
        github.manifestJson = """{"schema": 1, "applicationId": "$PACKAGE"}"""
        val updater = updater()

        val error = updater.check()

        assertEquals(UpsideError.Kind.INVALID_RELEASE, error?.kind)
        assertEquals(UpdateStatus.Idle, updater.state.value.update)
    }

    @Test
    fun `reports an incompatible release when it needs a newer Android`() = runTest {
        signIn()
        github.manifest = ManifestBuilder(minSdk = 35)
        val updater = updater(sdkInt = 34)

        val error = updater.check()

        assertEquals(UpsideError(UpsideError.Kind.INCOMPATIBLE, "35"), error)
        assertEquals(UpdateStatus.Idle, updater.state.value.update)
    }

    @Test
    fun `reports an expired session when checking while signed out`() = runTest {
        val updater = updater()

        val error = updater.check()

        assertEquals(UpsideError.Kind.SESSION_EXPIRED, error?.kind)
        assertTrue(github.requests.isEmpty())
    }

    // ---- tokens --------------------------------------------------------------------------------

    @Test
    fun `refreshes an access token that is about to expire before calling the API`() = runTest {
        signIn(accessExpiresAt = START_MILLIS + 60_000)
        github.validAccessToken = "stale"
        github.issuedAccessToken = "access-2"
        val updater = updater()

        val error = updater.check()

        assertNull(error)
        assertEquals("access-2", store.session?.tokens?.accessToken)
        assertEquals(START_MILLIS + 8 * HOUR_MILLIS, store.session?.tokens?.accessExpiresAt)
        assertEquals(1, github.requestsTo("/login/oauth/access_token").size)
    }

    @Test
    fun `refreshes once and retries when GitHub rejects a token it should accept`() = runTest {
        signIn()
        github.validAccessToken = "revoked"
        github.issuedAccessToken = "access-2"
        val updater = updater()

        val error = updater.check()

        assertNull(error)
        assertEquals("access-2", store.session?.tokens?.accessToken)
    }

    @Test
    fun `stays signed in when GitHub limits token requests for a while`() = runTest {
        signIn(accessExpiresAt = START_MILLIS)
        github.tokenStatus = 429
        val updater = updater()

        val error = updater.check()

        assertEquals(UpsideError.Kind.NETWORK, error?.kind)
        assertEquals("friend", updater.state.value.account)
        assertEquals("refresh-1", store.session?.tokens?.refreshToken)
    }

    @Test
    fun `keeps no token when the user signs out while it is being renewed`() = runTest {
        signIn(accessExpiresAt = START_MILLIS)
        val updater = updater()
        github.onTokenRequest = { updater.signOut() }

        updater.check()

        assertNull(store.session)
        assertFalse(updater.state.value.isSignedIn)
    }

    @Test
    fun `moves a sign-in from an older version out of the backed-up preferences`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val preferences = context.getSharedPreferences("io.github.kraxen72.upside", Context.MODE_PRIVATE)
        preferences.edit()
            .putString("access_token", "access-1").putLong("access_expires_at", 5)
            .putString("refresh_token", "refresh-1").putLong("refresh_expires_at", 6)
            .putString("account", "friend")
            .commit()

        val session = Store(context).session

        assertEquals(Session("friend", Tokens("access-1", 5, "refresh-1", 6)), session)
        assertEquals(emptySet<String>(), preferences.all.keys)
        assertEquals(session, Store(context).session)
    }

    @Test
    fun `signs the user out when the refresh token is rejected`() = runTest {
        signIn()
        github.validAccessToken = "revoked"
        github.refreshAccepted = false
        val updater = updater()

        val error = updater.check()

        assertEquals(UpsideError.Kind.SESSION_EXPIRED, error?.kind)
        assertNull(store.session)
        assertFalse(updater.state.value.isSignedIn)
    }

    // ---- download ------------------------------------------------------------------------------

    @Test
    fun `downloads and verifies the APK so it is ready to install`() = runTest {
        signIn()
        val updater = updater()
        updater.check()

        val error = updater.download()

        assertNull(error)
        val manifest = github.manifest.build()
        assertEquals(UpdateStatus.Ready(manifest), updater.state.value.update)
        val (readyManifest, apk) = updater.readyApk()!!
        assertEquals(manifest, readyManifest)
        assertTrue(APK_BYTES.contentEquals(apk.readBytes()))
    }

    @Test
    fun `does not send the GitHub token to the storage host`() = runTest {
        signIn()
        val updater = updater()
        updater.check()

        updater.download()

        val storageRequests = github.requests.filter { it.path.orEmpty().startsWith("/storage/") }
        assertEquals(2, storageRequests.size)
        assertTrue(storageRequests.all { it.getHeader("Authorization") == null })
    }

    @Test
    fun `discards the download when its SHA-256 differs from update json`() = runTest {
        signIn()
        github.apkBytes = APK_BYTES.copyOf().also { it[0] = (it[0] + 1).toByte() }
        val updater = updater()
        updater.check()

        val error = updater.download()

        assertEquals(UpsideError.Kind.INVALID_RELEASE, error?.kind)
        assertEquals(UpdateStatus.Available(github.manifest.build()), updater.state.value.update)
        assertEquals(emptyList<String>(), apkDir.list()?.toList())
    }

    @Test
    fun `continues an interrupted download where it stopped`() = runTest {
        signIn()
        updater().run {
            check()
            github.cutApkAfter = 150_000
            assertEquals(UpsideError.Kind.NETWORK, download()?.kind)
        }
        github.cutApkAfter = null
        val restarted = updater()

        val error = restarted.download()

        assertNull(error)
        assertTrue(APK_BYTES.contentEquals(restarted.readyApk()!!.second.readBytes()))
        assertEquals("bytes=150000-", github.requestsTo("/storage/$APK_ASSET_ID").last().getHeader("Range"))
    }

    @Test
    fun `starts over when the server can't continue a download`() = runTest {
        val updater = publicUpdater()
        updater.check()
        github.cutApkAfter = 150_000
        updater.download()
        github.cutApkAfter = null
        github.supportsRanges = false

        val error = updater.download()

        assertNull(error)
        assertTrue(APK_BYTES.contentEquals(updater.readyApk()!!.second.readBytes()))
    }

    @Test
    fun `refuses an update json too large to be one`() = runTest {
        signIn()
        github.manifestJson = " ".repeat(2 * 1024 * 1024)
        val updater = updater()

        val error = updater.check()

        assertEquals(UpsideError(UpsideError.Kind.INVALID_RELEASE, "update.json is too large"), error)
    }

    @Test
    fun `discards the download when the APK is signed by someone else`() = runTest {
        signIn()
        archiveSigners = setOf("bb".repeat(32))
        val updater = updater()
        updater.check()

        val error = updater.download()

        assertEquals(UpsideError.Kind.INVALID_RELEASE, error?.kind)
        assertNull(updater.readyApk())
    }

    @Test
    fun `keeps a downloaded update across restarts`() = runTest {
        signIn()
        updater().run {
            check()
            download()
        }

        val restarted = updater()

        assertEquals(UpdateStatus.Ready(github.manifest.build()), restarted.state.value.update)
    }

    @Test
    fun `forgets the downloaded update once it is installed`() = runTest {
        signIn()
        updater().run {
            check()
            download()
        }

        val afterInstall = updater(installedVersion = github.manifest.versionCode)

        assertEquals(UpdateStatus.Idle, afterInstall.state.value.update)
        assertEquals(emptyList<String>(), apkDir.list()?.toList())
    }

    @Test
    fun `replaces a downloaded update when a newer release appears`() = runTest {
        signIn()
        val updater = updater()
        updater.check()
        updater.download()
        github.manifest = ManifestBuilder(versionCode = 30, versionName = "3.0.0")

        updater.check()

        assertEquals(UpdateStatus.Available(github.manifest.build()), updater.state.value.update)
        assertEquals(emptyList<String>(), apkDir.list()?.toList())
    }

    // ---- processor types -----------------------------------------------------------------------

    private fun Updater.readyBytes(): ByteArray = readyApk()!!.second.readBytes()

    @Test
    fun `downloads only the APK for this phone's processor`() = runTest {
        signIn()
        github.manifest = ManifestBuilder(abis = listOf("armeabi-v7a", "arm64-v8a"))
        val updater = updater(abi = "arm64-v8a")
        updater.check()

        val size = updater.pendingApkSize
        val error = updater.download()

        assertNull(error)
        assertEquals(ABI_APK_BYTES.size.toLong(), size)
        assertTrue(ABI_APK_BYTES.contentEquals(updater.readyBytes()))
        assertTrue(github.requestsTo("/storage/$APK_ASSET_ID").isEmpty())
    }

    @Test
    fun `downloads the universal APK when no other one is made for this phone's processor`() = runTest {
        signIn()
        github.manifest = ManifestBuilder(abis = listOf("armeabi-v7a"))
        val updater = updater(abi = "arm64-v8a")
        updater.check()

        val error = updater.download()

        assertNull(error)
        assertTrue(APK_BYTES.contentEquals(updater.readyBytes()))
    }

    @Test
    fun `falls back to the universal APK when a private release lacks the one for this processor`() = runTest {
        signIn()
        github.manifest = ManifestBuilder(abis = listOf("arm64-v8a"))
        github.hasAbiApks = false
        val updater = updater()

        val checkError = updater.check()
        val downloadError = updater.download()

        assertNull(checkError)
        assertNull(downloadError)
        assertTrue(APK_BYTES.contentEquals(updater.readyBytes()))
    }

    @Test
    fun `falls back to the universal APK when a public release lacks the one for this processor`() = runTest {
        github.manifest = ManifestBuilder(abis = listOf("arm64-v8a"))
        github.hasAbiApks = false
        val updater = publicUpdater()
        updater.check()

        val error = updater.download()

        assertNull(error)
        assertNull(updater.state.value.error)
        assertTrue(APK_BYTES.contentEquals(updater.readyBytes()))
    }

    @Test
    fun `continues with the universal APK after the one for this processor was invalid`() = runTest {
        signIn()
        github.manifest = ManifestBuilder(abis = listOf("arm64-v8a"))
        github.abiApkBytes = ABI_APK_BYTES.reversedArray()
        updater().run {
            check()
            github.cutApkAfter = 150_000
            assertEquals(UpsideError.Kind.NETWORK, download()?.kind)
        }
        github.cutApkAfter = null
        val restarted = updater()
        restarted.check()

        val error = restarted.download()

        assertNull(error)
        assertTrue(APK_BYTES.contentEquals(restarted.readyBytes()))
        assertEquals(1, github.requestsTo("/storage/$ABI_APK_ASSET_ID").size)
        assertEquals("bytes=150000-", github.requestsTo("/storage/$APK_ASSET_ID").last().getHeader("Range"))
    }

    @Test
    fun `forgets the update for another processor that a backup brought to this phone`() = runTest {
        signIn()
        github.manifest = ManifestBuilder(abis = listOf("armeabi-v7a", "arm64-v8a"))
        updater(abi = "armeabi-v7a").check()

        val onNewPhone = updater(abi = "arm64-v8a")

        assertEquals(UpdateStatus.Idle, onNewPhone.state.value.update)
        assertNull(store.pending)
    }

    // ---- public repository ---------------------------------------------------------------------

    @Test
    fun `updates from a public repository without a token or the rate-limited API`() = runTest {
        val updater = publicUpdater()

        val checkError = updater.check()
        val downloadError = updater.download()

        assertNull(checkError)
        assertNull(downloadError)
        assertEquals(UpdateStatus.Ready(github.manifest.build()), updater.state.value.update)
        assertTrue(APK_BYTES.contentEquals(updater.readyApk()!!.second.readBytes()))
        assertTrue(github.requests.all { it.getHeader("Authorization") == null })
        assertTrue(github.requests.none { it.path.orEmpty().startsWith("/repos/") })
    }

    @Test
    fun `downloads the public release it found after a restart and a newer release`() = runTest {
        publicUpdater().check()
        github.manifest = ManifestBuilder(versionCode = 30, versionName = "3.0.0")

        publicUpdater().download()

        assertEquals(1, github.requestsTo("/$REPO/releases/download/v2.0.0/app-2.0.0.apk").size)
    }

    @Test
    fun `follows a renamed public repository`() = runTest {
        github.formerRepo = "friends/old-name"
        val updater = publicUpdater(repo = "friends/old-name")

        val error = updater.check()

        assertNull(error)
        assertEquals(UpdateStatus.Available(github.manifest.build()), updater.state.value.update)
    }

    @Test
    fun `reports a public repository without releases`() = runTest {
        github.releaseStatus = 404
        val updater = publicUpdater()

        val error = updater.check()

        assertEquals(UpsideError(UpsideError.Kind.NO_RELEASE, REPO), error)
    }

    @Test
    fun `reports a public release without update json`() = runTest {
        github.hasManifestAsset = false
        val updater = publicUpdater()

        val error = updater.check()

        assertEquals(UpsideError(UpsideError.Kind.INVALID_RELEASE, "release v2.0.0 has no update.json"), error)
    }

    @Test
    fun `asks for notifications once and only for automatic checks without sign-in`() {
        assertFalse(updater().claimNotificationPrompt())

        val updater = publicUpdater()
        updater.setCheckMode(CheckMode.ON_OPEN)
        assertFalse(updater.claimNotificationPrompt())

        updater.setCheckMode(CheckMode.AUTOMATIC)
        assertTrue(updater.claimNotificationPrompt())
        assertFalse(updater.claimNotificationPrompt())
    }

    // ---- sign-in -------------------------------------------------------------------------------

    @Test
    fun `signs in with the code GitHub returns and proves the PKCE verifier`() = runTest {
        val updater = updater()
        val authorizeUrl = Uri.parse(updater.beginSignIn())
        val state = authorizeUrl.getQueryParameter("state")
        val challenge = authorizeUrl.getQueryParameter("code_challenge")

        val signedIn = updater.completeSignIn(Uri.parse("upside://auth/$PACKAGE?code=abc&state=$state"))

        assertTrue(signedIn)
        assertEquals("friend", updater.state.value.account)
        assertEquals("access-1", store.session?.tokens?.accessToken)
        val tokenRequest = Uri.parse("?" + github.requestsTo("/login/oauth/access_token").single().body.readUtf8())
        assertEquals("abc", tokenRequest.getQueryParameter("code"))
        assertEquals("upside://auth/$PACKAGE", authorizeUrl.getQueryParameter("redirect_uri"))
        assertEquals("upside://auth/$PACKAGE", tokenRequest.getQueryParameter("redirect_uri"))
        assertEquals(challenge, s256(tokenRequest.getQueryParameter("code_verifier")!!))
    }

    @Test
    fun `signs in through the app's own redirect URI when the app asks for it`() = runTest {
        val perApp = UpsideConfig(
            REPO, "client-id", "client-secret", notificationIcon = 0, redirectUri = RedirectUri.PER_APP,
        )
        val updater = updater(config = perApp)
        val authorizeUrl = Uri.parse(updater.beginSignIn())
        val state = authorizeUrl.getQueryParameter("state")

        val signedIn = updater.completeSignIn(Uri.parse("upside://$PACKAGE/auth?code=abc&state=$state"))

        assertTrue(signedIn)
        val tokenRequest = Uri.parse("?" + github.requestsTo("/login/oauth/access_token").single().body.readUtf8())
        assertEquals("upside://$PACKAGE/auth", authorizeUrl.getQueryParameter("redirect_uri"))
        assertEquals("upside://$PACKAGE/auth", tokenRequest.getQueryParameter("redirect_uri"))
    }

    @Test
    fun `refuses a redirect whose state does not match the request`() = runTest {
        val updater = updater()
        updater.beginSignIn()

        val signedIn = updater.completeSignIn(Uri.parse("upside://auth/$PACKAGE?code=abc&state=forged"))

        assertFalse(signedIn)
        assertEquals(UpsideError.Kind.SIGN_IN_FAILED, updater.state.value.error?.kind)
        assertNull(store.session)
        assertTrue(github.requests.isEmpty())
    }

    @Test
    fun `does not show the text of an error link that GitHub did not send`() = runTest {
        val updater = updater()
        updater.beginSignIn()

        updater.completeSignIn(Uri.parse("upside://auth/$PACKAGE?error=x&error_description=Visit+evil.example"))

        val expected = UpsideError(UpsideError.Kind.SIGN_IN_FAILED, "the sign-in response did not match the request")
        assertEquals(expected, updater.state.value.error)
    }

    @Test
    fun `reports the reason when the user denies access on GitHub`() = runTest {
        val updater = updater()
        val state = Uri.parse(updater.beginSignIn()).getQueryParameter("state")

        val signedIn = updater.completeSignIn(
            Uri.parse("upside://auth/$PACKAGE?error=access_denied&error_description=denied&state=$state"),
        )

        assertFalse(signedIn)
        assertEquals(UpsideError(UpsideError.Kind.SIGN_IN_FAILED, "denied"), updater.state.value.error)
    }

    @Test
    fun `sign out forgets the account but keeps preferences`() = runTest {
        signIn()
        val updater = updater()
        updater.setCheckMode(CheckMode.NEVER)

        updater.signOut()

        assertFalse(updater.state.value.isSignedIn)
        assertNull(store.session)
        assertEquals(CheckMode.NEVER, updater().state.value.checkMode)
    }

    private fun s256(verifier: String): String = Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()),
        Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP,
    )
}
