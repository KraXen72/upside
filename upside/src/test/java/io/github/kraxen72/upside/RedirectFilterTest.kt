package io.github.kraxen72.upside

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Which links the app receives as a sign-in redirect. */
@RunWith(RobolectricTestRunner::class)
class RedirectFilterTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun receivers(link: String): List<String> {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(link))
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .setPackage(context.packageName)
        return context.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.name }
    }

    @Test
    fun `receives both kinds of redirect URI`() {
        val receiver = listOf(AuthRedirectActivity::class.java.name)

        assertEquals(receiver, receivers("upside://auth/${context.packageName}?code=abc&state=xyz"))
        assertEquals(receiver, receivers("upside://${context.packageName}/auth?code=abc&state=xyz"))
    }

    @Test
    fun `ignores an intent from another app that is no redirect`() {
        for (data in listOf(null, Uri.parse("mailto:someone"))) {
            val intent = Intent(context, AuthRedirectActivity::class.java).setData(data)
            val activity = Robolectric.buildActivity(AuthRedirectActivity::class.java, intent).create().get()

            assertTrue(activity.isFinishing)
            assertNull(shadowOf(activity).nextStartedActivity)
        }
    }

    @Test
    fun `leaves other apps' redirects alone`() {
        assertEquals(emptyList<String>(), receivers("upside://auth/com.example.other?code=abc&state=xyz"))
        assertEquals(emptyList<String>(), receivers("upside://auth/auth?code=abc&state=xyz"))
    }
}
