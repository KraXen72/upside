package io.github.kraxen72.upside

import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Tokens from GitHub's OAuth endpoint. Expiry times are epoch milliseconds; 0 means never. */
internal data class Tokens(
    val accessToken: String,
    val accessExpiresAt: Long,
    val refreshToken: String?,
    val refreshExpiresAt: Long,
)

internal data class ReleaseAsset(val id: Long, val name: String, val size: Long)

internal data class Release(val tag: String, val assets: List<ReleaseAsset>)

/** GitHub answered with an HTTP error status. */
internal class HttpStatusException(val status: Int, message: String) : IOException(message)

/** GitHub's OAuth endpoint rejected the request, e.g. `bad_verification_code`. */
internal class OAuthException(val code: String, description: String?) :
    IOException(description ?: code)

/**
 * Minimal client for the GitHub REST and OAuth endpoints and the release downloads Upside uses.
 *
 * The base URLs are parameters so tests can point the client at a local server.
 */
internal class GitHub(
    private val clientId: String,
    private val clientSecret: String,
    private val webBase: String = "https://github.com",
    private val apiBase: String = "https://api.github.com",
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun authorizeUrl(redirectUri: String, state: String, codeChallenge: String): String =
        "$webBase/login/oauth/authorize?" + formEncode(
            "client_id" to clientId,
            "redirect_uri" to redirectUri,
            "state" to state,
            "code_challenge" to codeChallenge,
            "code_challenge_method" to "S256",
        )

    fun exchangeCode(code: String, redirectUri: String, codeVerifier: String): Tokens =
        requestTokens(
            "client_id" to clientId,
            "client_secret" to clientSecret,
            "code" to code,
            "redirect_uri" to redirectUri,
            "code_verifier" to codeVerifier,
        )

    fun refresh(refreshToken: String): Tokens =
        requestTokens(
            "client_id" to clientId,
            "client_secret" to clientSecret,
            "grant_type" to "refresh_token",
            "refresh_token" to refreshToken,
        )

    fun login(token: String): String =
        JSONObject(apiGet("/user", token).readText()).getString("login")

    fun latestRelease(repo: String, token: String): Release {
        val json = JSONObject(apiGet("/repos/$repo/releases/latest", token).readText())
        val assets = json.getJSONArray("assets")
        val parsedAssets = (0 until assets.length()).map { index ->
            val asset = assets.getJSONObject(index)
            ReleaseAsset(asset.getLong("id"), asset.getString("name"), asset.getLong("size"))
        }
        return Release(json.getString("tag_name"), parsedAssets)
    }

    /**
     * Opens a release asset's bytes. The caller closes the connection's stream.
     *
     * GitHub redirects asset downloads to a signed storage URL. The redirect is followed manually
     * so the user's token never reaches the storage host. With an [offset] the storage host sends
     * only the bytes from there on, with status 206.
     */
    fun openAsset(repo: String, assetId: Long, token: String, offset: Long = 0): HttpURLConnection {
        val connection = open("$apiBase/repos/$repo/releases/assets/$assetId", token)
        connection.setRequestProperty("Accept", "application/octet-stream")
        connection.instanceFollowRedirects = false

        val status = connection.responseCode
        if (status in 300..399) {
            val target = connection.redirectTarget()
            connection.disconnect()
            val storage = target.openConnection() as HttpURLConnection
            storage.connectTimeout = TIMEOUT_MILLIS
            storage.readTimeout = TIMEOUT_MILLIS
            storage.startAt(offset)
            storage.checkStatus()
            return storage
        }
        connection.checkStatus()
        return connection
    }

    /**
     * Finds [assetName] in the latest release of a public [repo], without a token.
     *
     * GitHub redirects `releases/latest/download/<asset>` to `releases/download/<tag>/<asset>`. The
     * returned second URL keeps pointing at the same release when a newer one appears. GitHub
     * redirects there even when the release has no such asset; opening the URL then fails with 404.
     *
     * The REST API is avoided because GitHub limits it to 60 requests per hour for each IP
     * address without a token, and users on the same network share that address.
     */
    fun latestPublicAssetUrl(repo: String, assetName: String): URL {
        var url = URL("$webBase/$repo/releases/latest/download/$assetName")
        // a renamed repository adds a redirect before the one to the release
        repeat(MAX_REDIRECTS) {
            val connection = open(url.toString())
            connection.instanceFollowRedirects = false
            val status = connection.responseCode
            if (status !in 300..399) {
                connection.checkStatus()
                throw HttpStatusException(status, "expected a redirect to the latest release")
            }
            url = connection.redirectTarget()
            connection.disconnect()
            if ("/releases/download/" in url.path) return url
        }
        throw IOException("too many redirects for the latest release of $repo")
    }

    /** Opens an asset of a public release, from [offset] on. The caller closes the connection's stream. */
    fun openPublicAsset(url: URL, offset: Long = 0): HttpURLConnection {
        val connection = open(url.toString())
        connection.startAt(offset)
        connection.checkStatus()
        return connection
    }

    private fun requestTokens(vararg fields: Pair<String, String>): Tokens {
        val connection = URL("$webBase/login/oauth/access_token").openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        connection.requestMethod = "POST"
        connection.doOutput = true
        connection.setRequestProperty("Accept", "application/json")
        connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        connection.setRequestProperty("User-Agent", USER_AGENT)
        connection.outputStream.use { it.write(formEncode(*fields).toByteArray()) }
        connection.checkStatus()

        // GitHub reports OAuth errors with status 200 and an "error" field.
        val json = JSONObject(connection.inputStream.readText())
        if (json.has("error")) {
            throw OAuthException(json.getString("error"), json.optString("error_description").ifEmpty { null })
        }
        return Tokens(
            accessToken = json.getString("access_token"),
            accessExpiresAt = expiryFromSeconds(json.optLong("expires_in")),
            refreshToken = json.optString("refresh_token").ifEmpty { null },
            refreshExpiresAt = expiryFromSeconds(json.optLong("refresh_token_expires_in")),
        )
    }

    private fun expiryFromSeconds(seconds: Long): Long = if (seconds > 0) now() + seconds * 1000 else 0

    private fun apiGet(path: String, token: String): InputStream {
        val connection = open("$apiBase$path", token)
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.checkStatus()
        return connection.inputStream
    }

    private fun open(url: String, token: String? = null): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        connection.setRequestProperty("User-Agent", USER_AGENT)
        if (token != null) {
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        return connection
    }

    private fun HttpURLConnection.startAt(offset: Long) {
        if (offset > 0) setRequestProperty("Range", "bytes=$offset-")
    }

    private fun HttpURLConnection.redirectTarget(): URL {
        val location = getHeaderField("Location") ?: throw HttpStatusException(responseCode, "redirect without Location")
        return URL(url, location) // Location may be relative
    }

    private fun HttpURLConnection.checkStatus() {
        val status = responseCode
        if (status !in 200..299) {
            val body = errorStream?.readText().orEmpty().take(200)
            disconnect()
            throw HttpStatusException(status, "HTTP $status from ${url.host}: $body")
        }
    }

    private companion object {
        const val TIMEOUT_MILLIS = 30_000
        const val MAX_REDIRECTS = 5
        const val USER_AGENT = "Upside"

        fun InputStream.readText(): String = use { it.readBytes().decodeToString() }

        fun formEncode(vararg fields: Pair<String, String>): String =
            fields.joinToString("&") { (key, value) -> "$key=${URLEncoder.encode(value, "UTF-8")}" }
    }
}
