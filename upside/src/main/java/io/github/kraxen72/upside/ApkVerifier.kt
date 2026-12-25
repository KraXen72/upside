package io.github.kraxen72.upside

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import java.io.File
import java.security.MessageDigest

/** Package name, version and signing certificates read from an APK or an installed app. */
internal data class PackageIdentity(
    val packageName: String,
    val versionCode: Long,
    /** SHA-256 digests of the current signing certificates, lowercase hex. */
    val signers: Set<String>,
)

/**
 * Checks a downloaded APK before Upside offers it for install.
 *
 * The APK must be the same app, have the manifest's version, and be signed by both the
 * certificate named in `update.json` and the certificate of the installed app.
 */
internal class ApkVerifier(
    private val readArchive: (File) -> PackageIdentity?,
    private val installed: () -> PackageIdentity,
) {
    /** Returns null when [apk] may be installed, else the reason it may not. */
    fun check(apk: File, manifest: UpdateManifest): String? {
        val archive = readArchive(apk) ?: return "the downloaded file is not a valid APK"
        val app = installed()

        return when {
            archive.packageName != app.packageName ->
                "the APK is for ${archive.packageName}, expected ${app.packageName}"
            archive.versionCode != manifest.versionCode ->
                "the APK has version code ${archive.versionCode}, update.json says ${manifest.versionCode}"
            manifest.signerSha256 !in archive.signers ->
                "the APK is not signed with the certificate named in update.json"
            archive.signers.none { it in app.signers } ->
                "the APK is signed with a different certificate than the installed app"
            else -> null
        }
    }

    companion object {
        fun forContext(context: Context): ApkVerifier {
            val packageManager = context.packageManager
            return ApkVerifier(
                readArchive = { file ->
                    packageManager.getPackageArchiveInfo(file.path, signerFlag)?.toIdentity()
                },
                installed = {
                    packageManager.getPackageInfo(context.packageName, signerFlag).toIdentity()
                },
            )
        }

        /** Makes Android include the signing certificates in a [PackageInfo]; Android 9 renamed it. */
        @Suppress("DEPRECATION")
        private val signerFlag: Int
            get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES

        private fun PackageInfo.toIdentity(): PackageIdentity {
            @Suppress("DEPRECATION")
            val signers: Array<Signature>? =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) signingInfo?.apkContentsSigners else signatures
            val digests = signers.orEmpty().map { sha256Hex(it.toByteArray()) }.toSet()
            return PackageIdentity(packageName, PackageInfoCompat.getLongVersionCode(this), digests)
        }

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
