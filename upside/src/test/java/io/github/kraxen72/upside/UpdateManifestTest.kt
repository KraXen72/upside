package io.github.kraxen72.upside

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class UpdateManifestTest {
    private val apkSha = "0f".repeat(32)
    private val signerWithColons = List(32) { "AB" }.joinToString(":")

    private fun document(schema: Int = 1, sha256: String = apkSha, size: Long = 12_345_678) = """
        {
          "schema": $schema,
          "applicationId": "io.github.kraxen72.mast",
          "versionCode": 1010000,
          "versionName": "1.10.0",
          "minSdk": 33,
          "apk": { "name": "mast-1.10.0.apk", "size": $size, "sha256": "$sha256" },
          "signerSha256": "$signerWithColons",
          "changelog": "- fixes"
        }
    """.trimIndent()

    @Test
    fun `reads every field of the documented format`() {
        val manifest = UpdateManifest.parse(document())

        assertEquals(
            UpdateManifest(
                applicationId = "io.github.kraxen72.mast",
                versionCode = 1_010_000,
                versionName = "1.10.0",
                minSdk = 33,
                apkName = "mast-1.10.0.apk",
                apkSize = 12_345_678,
                apkSha256 = apkSha,
                signerSha256 = "ab".repeat(32),
                changelog = "- fixes",
            ),
            manifest,
        )
    }

    @Test
    fun `survives a round trip through the stored form`() {
        val manifest = UpdateManifest.parse(document())

        assertEquals(manifest, UpdateManifest.parse(manifest.toJson()))
    }

    @Test
    fun `rejects documents it cannot trust`() {
        val invalid = mapOf(
            "future schema" to document(schema = 2),
            "short hash" to document(sha256 = "abc"),
            "empty apk" to document(size = 0),
            "not JSON" to "<html>",
            "missing apk" to """{"schema":1,"applicationId":"a","versionCode":1,"versionName":"1","signerSha256":"$apkSha"}""",
        )

        invalid.forEach { (name, json) ->
            assertThrows(name, InvalidManifestException::class.java) { UpdateManifest.parse(json) }
        }
    }
}

class ApkVerifierTest {
    private val manifest = ManifestBuilder().build()
    private val otherSigner = "bb".repeat(32)
    private val apk = File("unused.apk")

    private fun verifier(archive: PackageIdentity?, installedSigners: Set<String> = setOf(SIGNER)) = ApkVerifier(
        readArchive = { archive },
        installed = { PackageIdentity(PACKAGE, 10, installedSigners) },
    )

    private fun archive(
        packageName: String = PACKAGE,
        versionCode: Long = manifest.versionCode,
        signers: Set<String> = setOf(SIGNER),
    ) = PackageIdentity(packageName, versionCode, signers)

    @Test
    fun `accepts an APK of the same app, version and signer`() {
        assertNull(verifier(archive()).check(apk, manifest))
    }

    @Test
    fun `rejects APKs that do not match the release or the installed app`() {
        val rejected = mapOf(
            "unreadable" to verifier(null),
            "other package" to verifier(archive(packageName = "com.example.other")),
            "other version" to verifier(archive(versionCode = manifest.versionCode + 1)),
            "signer not in update.json" to verifier(archive(signers = setOf(otherSigner))),
            "installed app has another signer" to verifier(archive(), installedSigners = setOf(otherSigner)),
        )

        rejected.forEach { (name, verifier) ->
            val reason = verifier.check(apk, manifest)
            assert(reason != null) { "$name was accepted" }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class GeneratedManifestTest {
    /** `tools/upside_manifest.py` output for a real Mast release APK. */
    private val generated = javaClass.classLoader!!.getResource("generated-update.json")!!.readText()

    @Test
    fun `reads what the release script writes`() {
        val manifest = UpdateManifest.parse(generated)

        assertEquals("io.github.kraxen72.mast", manifest.applicationId)
        assertEquals(1_009_001L, manifest.versionCode)
        assertEquals(33, manifest.minSdk)
        assertEquals("525e13920271dc8e0986902005e0223fc7298b30069d66690e6e2af51de666c6", manifest.signerSha256)
    }
}
