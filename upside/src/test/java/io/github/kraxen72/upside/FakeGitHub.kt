package io.github.kraxen72.upside

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList

const val REPO = "friends/app"
const val PACKAGE = "com.example.app"
val SIGNER = "aa".repeat(32)
const val MANIFEST_ASSET_ID = 1L
const val APK_ASSET_ID = 2L
const val ABI_APK_ASSET_ID = 3L

/** Bytes standing in for an APK; [ApkVerifier] is given a fake archive reader in tests. */
val APK_BYTES: ByteArray = ByteArray(200_000) { (it % 251).toByte() }

/** Stands in for the APK of a single processor type. */
val ABI_APK_BYTES: ByteArray = ByteArray(80_000) { (it % 241).toByte() }

fun sha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Builds `update.json` documents; defaults describe a valid release of [PACKAGE]. */
data class ManifestBuilder(
    val applicationId: String = PACKAGE,
    val versionCode: Long = 20,
    val versionName: String = "2.0.0",
    val minSdk: Int = 28,
    val apkSize: Long = APK_BYTES.size.toLong(),
    val apkSha256: String = sha256(APK_BYTES),
    /** Processor types with an APK of their own. */
    val abis: List<String> = emptyList(),
) {
    val apkName: String get() = "app-$versionName.apk"

    fun abiApkName(abi: String) = "app-$versionName-$abi.apk"

    fun build(): UpdateManifest = UpdateManifest(
        applicationId, versionCode, versionName, minSdk,
        ReleaseApk(apkName, apkSize, apkSha256), SIGNER, "## Changes\n- faster",
        apksByAbi = abis.associateWith { abi ->
            ReleaseApk(abiApkName(abi), ABI_APK_BYTES.size.toLong(), sha256(ABI_APK_BYTES))
        },
    )

    fun json(): String = build().toJson()
}

/**
 * A local stand-in for github.com and api.github.com that serves one release.
 *
 * Asset downloads redirect to `/storage/...` like GitHub does, so tests can check that the
 * user's token is not sent to the storage host. The repository is private unless [isPublic].
 */
class FakeGitHub : Dispatcher() {
    val server = MockWebServer()
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    var manifest: ManifestBuilder = ManifestBuilder()
    var manifestJson: String? = null
    var apkBytes: ByteArray = APK_BYTES
    var abiApkBytes: ByteArray = ABI_APK_BYTES

    /** False when the APKs that `update.json` lists for single processor types are not on the release. */
    var hasAbiApks = true

    /** Ends an APK download after this many bytes, like a lost connection. */
    var cutApkAfter: Int? = null
    var supportsRanges = true
    var releaseStatus = 200

    /** Runs while a token request is being answered. */
    var onTokenRequest: () -> Unit = {}
    var tokenStatus = 200

    /** Serves the release's public download links, which need no token. */
    var isPublic = false
    var hasManifestAsset = true

    /** Former `owner/name` of the repository; GitHub redirects it to [REPO]. */
    var formerRepo: String? = null

    /** Access token the API accepts; requests with another token get 401. */
    var validAccessToken = "access-1"
    var issuedAccessToken = "access-1"
    var refreshAccepted = true

    init {
        server.dispatcher = this
        server.start()
    }

    val baseUrl: String get() = server.url("/").toString().trimEnd('/')

    internal fun client(now: () -> Long = { 0 }) =
        GitHub("client-id", "client-secret", webBase = baseUrl, apiBase = baseUrl, now = now)

    fun close() = server.shutdown()

    fun requestsTo(path: String) = requests.filter { it.path?.substringBefore('?') == path }

    override fun dispatch(request: RecordedRequest): MockResponse {
        requests += request
        val path = request.path.orEmpty().substringBefore('?')

        if (path == "/login/oauth/access_token") return tokenResponse(request)
        if (path.startsWith("/storage/")) return storageResponse(path, request.getHeader("Range"))
        if (isPublic) publicResponse(path)?.let { return it }
        if (request.getHeader("Authorization") != "Bearer $validAccessToken") return MockResponse().setResponseCode(401)

        return when (path) {
            "/user" -> json(JSONObject().put("login", "friend"))
            "/repos/$REPO/releases/latest" ->
                if (releaseStatus == 200) json(release()) else MockResponse().setResponseCode(releaseStatus)
            "/repos/$REPO/releases/assets/$MANIFEST_ASSET_ID",
            "/repos/$REPO/releases/assets/$APK_ASSET_ID",
            "/repos/$REPO/releases/assets/$ABI_APK_ASSET_ID",
            -> MockResponse().setResponseCode(302).setHeader("Location", "/storage/${path.substringAfterLast('/')}")
            else -> MockResponse().setResponseCode(404)
        }
    }

    /** Answers github.com's download links like GitHub does; null for other paths. */
    private fun publicResponse(path: String): MockResponse? {
        val former = formerRepo
        if (former != null && path.startsWith("/$former/")) return redirect(path.replaceFirst(former, REPO))

        val latest = "/$REPO/releases/latest/download/"
        if (path.startsWith(latest)) {
            if (releaseStatus != 200) return MockResponse().setResponseCode(releaseStatus)
            return redirect("/$REPO/releases/download/v${manifest.versionName}/${path.removePrefix(latest)}")
        }

        if (!path.startsWith("/$REPO/releases/download/")) return null
        val assetName = path.substringAfterLast('/')
        return when {
            assetName == "update.json" && hasManifestAsset -> redirect("/storage/$MANIFEST_ASSET_ID")
            assetName in abiApkNames() -> redirect("/storage/$ABI_APK_ASSET_ID")
            assetName == manifest.apkName -> redirect("/storage/$APK_ASSET_ID")
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun redirect(location: String) = MockResponse().setResponseCode(302).setHeader("Location", location)

    private fun abiApkNames(): List<String> = if (hasAbiApks) manifest.abis.map(manifest::abiApkName) else emptyList()

    private fun release(): JSONObject {
        val assets = JSONArray()
            .put(JSONObject().put("id", MANIFEST_ASSET_ID).put("name", "update.json").put("size", 500))
            .put(JSONObject().put("id", APK_ASSET_ID).put("name", manifest.apkName).put("size", apkBytes.size))
        abiApkNames().forEach { name ->
            assets.put(JSONObject().put("id", ABI_APK_ASSET_ID).put("name", name).put("size", abiApkBytes.size))
        }
        return JSONObject().put("tag_name", "v${manifest.versionName}").put("assets", assets)
    }

    private fun storageResponse(path: String, range: String?): MockResponse =
        when (path.substringAfterLast('/').toLong()) {
            MANIFEST_ASSET_ID -> MockResponse().setBody(manifestJson ?: manifest.json())
            APK_ASSET_ID -> apkResponse(apkBytes, range)
            ABI_APK_ASSET_ID -> apkResponse(abiApkBytes, range)
            else -> MockResponse().setResponseCode(404)
        }

    private fun apkResponse(bytes: ByteArray, range: String?): MockResponse {
        val offset = if (supportsRanges && range != null) range.removeSurrounding("bytes=", "-").toInt() else 0
        val end = minOf(bytes.size, cutApkAfter?.let { offset + it } ?: bytes.size)
        val status = if (offset > 0) 206 else 200
        return MockResponse().setResponseCode(status).setBody(Buffer().write(bytes.copyOfRange(offset, end)))
    }

    private fun tokenResponse(request: RecordedRequest): MockResponse {
        onTokenRequest()
        if (tokenStatus != 200) return MockResponse().setResponseCode(tokenStatus)
        val body = request.body.clone().readUtf8()
        if ("grant_type=refresh_token" in body && !refreshAccepted) {
            return json(JSONObject().put("error", "bad_refresh_token"))
        }
        validAccessToken = issuedAccessToken
        return json(
            JSONObject()
                .put("access_token", issuedAccessToken)
                .put("expires_in", 28_800)
                .put("refresh_token", "refresh-1")
                .put("refresh_token_expires_in", 15_811_200),
        )
    }

    private fun json(value: JSONObject) = MockResponse().setBody(value.toString())
}
