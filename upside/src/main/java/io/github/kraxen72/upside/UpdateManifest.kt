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
    /** The universal APK, which runs on every processor type the app supports. */
    val apk: ReleaseApk,
    val signerSha256: String,
    val changelog: String,
    /** Smaller APKs for one processor type each, by ABI name such as `arm64-v8a`. */
    val apksByAbi: Map<String, ReleaseApk> = emptyMap(),
) {
    internal fun toJson(): String = JSONObject()
        .put("schema", SCHEMA)
        .put("applicationId", applicationId)
        .put("versionCode", versionCode)
        .put("versionName", versionName)
        .put("minSdk", minSdk)
        .put("apk", apk.toJson())
        .put("apksByAbi", JSONObject(apksByAbi.mapValues { (_, abiApk) -> abiApk.toJson() }))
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

                val abiApks = root.optJSONObject("apksByAbi") ?: JSONObject()
                val manifest = UpdateManifest(
                    applicationId = root.getString("applicationId"),
                    versionCode = root.getLong("versionCode"),
                    versionName = root.getString("versionName"),
                    minSdk = root.optInt("minSdk", 1),
                    apk = ReleaseApk.fromJson(root.getJSONObject("apk")),
                    signerSha256 = normalizeHex(root.getString("signerSha256")),
                    changelog = root.optString("changelog", ""),
                    apksByAbi = abiApks.keys().asSequence().associateWith { abi ->
                        ReleaseApk.fromJson(abiApks.getJSONObject(abi))
                    },
                )
                manifest.validate()
                return manifest
            } catch (e: JSONException) {
                throw InvalidManifestException(e.message ?: "invalid JSON", e)
            }
        }

        internal fun normalizeHex(value: String): String = value.replace(":", "").lowercase()

        internal val SHA256_HEX = Regex("[0-9a-f]{64}")
    }

    private fun validate() {
        apk.validate()
        apksByAbi.values.forEach { it.validate() }
        if (!SHA256_HEX.matches(signerSha256)) throw InvalidManifestException("signerSha256 is not a SHA-256 hex digest")
        if (versionCode <= 0) throw InvalidManifestException("versionCode must be positive")
    }
}

/** One APK asset of a release: its file name, size in bytes and SHA-256. */
public data class ReleaseApk(val name: String, val size: Long, val sha256: String) {
    internal fun toJson(): JSONObject = JSONObject().put("name", name).put("size", size).put("sha256", sha256)

    internal fun validate() {
        if (!UpdateManifest.SHA256_HEX.matches(sha256)) {
            throw InvalidManifestException("the sha256 of $name is not a SHA-256 hex digest")
        }
        if (size <= 0) throw InvalidManifestException("the size of $name must be positive")
    }

    internal companion object {
        fun fromJson(json: JSONObject) = ReleaseApk(
            name = json.getString("name"),
            size = json.getLong("size"),
            sha256 = UpdateManifest.normalizeHex(json.getString("sha256")),
        )
    }
}

/** The release's `update.json` is missing fields or has values Upside cannot use. */
public class InvalidManifestException(message: String, cause: Throwable? = null) : Exception(message, cause)
