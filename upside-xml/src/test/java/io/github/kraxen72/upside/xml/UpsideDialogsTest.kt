package io.github.kraxen72.upside.xml

import android.content.DialogInterface
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import io.github.kraxen72.upside.UpdateManifest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper

private val RELEASE = UpdateManifest(
    applicationId = "com.example.app",
    versionCode = 20,
    versionName = "2.0.0",
    minSdk = 28,
    apkName = "app-2.0.0.apk",
    apkSize = 1_000_000,
    apkSha256 = "aa".repeat(32),
    signerSha256 = "bb".repeat(32),
    changelog = "## Changes\n- [Faster](https://example.com) start",
)

@RunWith(RobolectricTestRunner::class)
class UpsideDialogsTest {
    /** An activity with a Material Components theme, like uhabits2's. */
    private fun materialActivity(): AppCompatActivity {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        controller.get().setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar)
        return controller.setup().get()
    }

    @Test
    fun `update dialog shows the changelog and offers install, skip and later when ready`() {
        val activity = materialActivity()

        val dialog = UpsideDialogs.showUpdateDialog(activity, RELEASE, ready = true)
        ShadowLooper.idleMainLooper()

        val message = dialog.findViewById<TextView>(android.R.id.message)!!.text.toString()
        assertEquals("Changes\n• Faster start", message)
        assertEquals("Install", dialog.getButton(DialogInterface.BUTTON_POSITIVE).text)
        assertEquals("Skip this version", dialog.getButton(DialogInterface.BUTTON_NEUTRAL).text)
        assertEquals("Later", dialog.getButton(DialogInterface.BUTTON_NEGATIVE).text)
    }

    @Test
    fun `update dialog offers download when the update is not downloaded yet`() {
        val activity = materialActivity()

        val dialog = UpsideDialogs.showUpdateDialog(activity, RELEASE, ready = false)

        assertEquals("Download", dialog.getButton(DialogInterface.BUTTON_POSITIVE).text)
    }
}
