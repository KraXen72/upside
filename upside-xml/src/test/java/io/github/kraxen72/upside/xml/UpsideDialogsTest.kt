package io.github.kraxen72.upside.xml

import android.content.DialogInterface
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import io.github.kraxen72.upside.CheckMode
import io.github.kraxen72.upside.ReleaseApk
import io.github.kraxen72.upside.UpdateManifest
import io.github.kraxen72.upside.UpdateStatus
import io.github.kraxen72.upside.UpsideState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

private val RELEASE = UpdateManifest(
    applicationId = "com.example.app",
    versionCode = 20,
    versionName = "2.0.0",
    minSdk = 28,
    apk = ReleaseApk("app-2.0.0.apk", size = 1_000_000, sha256 = "aa".repeat(32)),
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
    fun `announces the finished download after the update was available for a moment`() {
        val activity = materialActivity()
        // the download itself can run while another screen is open
        val statuses = listOf(UpdateStatus.Available(RELEASE), UpdateStatus.Ready(RELEASE))

        statuses.forEach { status ->
            UpsideDialogs.announce(activity, state(status))
            // the next snackbar appears once the animation of the one before has ended
            ShadowLooper.idleMainLooper(1, TimeUnit.SECONDS)
        }

        val message = activity.findViewById<TextView>(com.google.android.material.R.id.snackbar_text)
        assertEquals("Update 2.0.0 is ready", message.text.toString())
    }

    private fun state(update: UpdateStatus) = UpsideState(
        appName = "Example",
        installedVersionName = "1.0.0",
        installedVersionCode = 10,
        isConfigured = true,
        account = null,
        isSigningIn = false,
        signInPrompted = true,
        checkMode = CheckMode.AUTOMATIC,
        lastCheckMillis = null,
        skippedVersionCode = null,
        update = update,
        error = null,
        requiresSignIn = false,
    )

    @Test
    fun `update dialog offers download when the update is not downloaded yet`() {
        val activity = materialActivity()

        val dialog = UpsideDialogs.showUpdateDialog(activity, RELEASE, ready = false)

        assertEquals("Download", dialog.getButton(DialogInterface.BUTTON_POSITIVE).text)
    }
}
