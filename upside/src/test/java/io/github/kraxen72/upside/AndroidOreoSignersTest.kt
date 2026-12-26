package io.github.kraxen72.upside

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.Signature
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Android 8 has another way to read signing certificates than later versions. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class AndroidOreoSignersTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val apk = File(context.cacheDir, "update.apk")

    @Suppress("DEPRECATION")
    private fun packageInfo(version: Int, certificate: String) = PackageInfo().apply {
        packageName = context.packageName
        versionCode = version
        signatures = arrayOf(Signature(certificate.toByteArray()))
        applicationInfo = context.applicationInfo
    }

    private fun check(downloadedCertificate: String): String? {
        val packages = shadowOf(context.packageManager)
        packages.installPackage(packageInfo(version = 1, certificate = "own"))
        packages.setPackageArchiveInfo(apk.path, packageInfo(version = 2, certificate = downloadedCertificate))

        val signer = ApkVerifier.sha256Hex(downloadedCertificate.toByteArray())
        val manifest = UpdateManifest(context.packageName, 2, "2.0", 26, ReleaseApk("app.apk", 1, ""), signer, "")
        return ApkVerifier.forContext(context).check(apk, manifest)
    }

    @Test
    fun `accepts an update with the installed app's certificate`() {
        assertEquals(null, check(downloadedCertificate = "own"))
    }

    @Test
    fun `rejects an update with another certificate`() {
        assertEquals("the APK is signed with a different certificate than the installed app", check(downloadedCertificate = "other"))
    }
}
