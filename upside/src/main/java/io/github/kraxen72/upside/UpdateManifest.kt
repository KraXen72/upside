package io.github.kraxen72.upside

import org.json.JSONException
import org.json.JSONObject

/**
 * Contents of the `update.json` release asset that describes one release.
 *
 * Hashes are lowercase hex without separators; [parse] normalizes `AA:BB` style input.
 */
public data class UpdateManifest(
    val applicationId: String,
    val versionCode: Long,
    val versionName: String,
    val minSdk: Int,
    val apkName: String,
    val apkSize: Long,
    val apkSha256: String,
    val signerSha256: String,
    val changelog: String,
) {
    internal fun toJson(): String = JSONObject()
        .put("schema", SCHEMA)
        .put("applicationId", applicationId)
        .put("versionCode", versionCode)
        .put("versionName", versionName)
        .put("minSdk", minSdk)
        .put(
            "apk",
            JSONObject().put("name", apkName).put("size", apkSize).put("sha256", apkSha256),
        )
        .put("signerSha256", signerSha256)
        .put("changelog", changelog)
        .toString()

    public companion object {
        public const val SCHEMA: Int = 1

        /** Reads an `update.json` document; throws [InvalidManifestException] when it is malformed. */
        public fun parse(json: String): UpdateManifest {
            try {
                val root = JSONObject(json)
                val schema = root.getInt("schema")
                if (schema != SCHEMA) throw InvalidManifestException("unsupported schema $schema")

                val apk = root.getJSONObject("apk")
                val manifest = UpdateManifest(
                    applicationId = root.getString("applicationId"),
                    versionCode = root.getLong("versionCode"),
                    versionName = root.getString("versionName"),
                    minSdk = root.optInt("minSdk", 1),
                    apkName = apk.getString("name"),
                    apkSize = apk.getLong("size"),
                    apkSha256 = normalizeHex(apk.getString("sha256")),
                    signerSha256 = normalizeHex(root.getString("signerSha256")),
                    changelog = root.optString("changelog", ""),
                )
                manifest.validate()
                return manifest
            } catch (e: JSONException) {
                throw InvalidManifestException(e.message ?: "invalid JSON", e)
            }
        }

        internal fun normalizeHex(value: String): String = value.replace(":", "").lowercase()
    }

    private fun validate() {
        val sha256Hex = Regex("[0-9a-f]{64}")
        if (!sha256Hex.matches(apkSha256)) throw InvalidManifestException("apk.sha256 is not a SHA-256 hex digest")
        if (!sha256Hex.matches(signerSha256)) throw InvalidManifestException("signerSha256 is not a SHA-256 hex digest")
        if (apkSize <= 0) throw InvalidManifestException("apk.size must be positive")
        if (versionCode <= 0) throw InvalidManifestException("versionCode must be positive")
    }
}

/** The release's `update.json` is missing fields or has values Upside cannot use. */
public class InvalidManifestException(message: String, cause: Throwable? = null) : Exception(message, cause)
