package io.github.kraxen72.upside.xml

import android.Manifest
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import io.github.kraxen72.upside.Upside
import io.github.kraxen72.upside.UpsideConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLooper

/** The XML UI of an app in a public repository, on top of the real [Upside] state. */
@RunWith(RobolectricTestRunner::class)
class UpsidePreferenceCategoryTest {
    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(ApplicationProvider.getApplicationContext())
        Upside.init(
            ApplicationProvider.getApplicationContext(),
            UpsideConfig("friends/app", notificationIcon = 0, requiresSignIn = false),
        )
    }

    private fun launchActivity(): AppCompatActivity {
        val controller = Robolectric.buildActivity(AppCompatActivity::class.java)
        controller.get().setTheme(com.google.android.material.R.style.Theme_MaterialComponents_DayNight_NoActionBar)
        return controller.setup().get()
    }

    @Test
    fun `settings show the status and check modes without sign-in rows`() {
        val fragment = UpsidePreferenceFragment()
        launchActivity().supportFragmentManager.beginTransaction().add(android.R.id.content, fragment).commitNow()
        ShadowLooper.idleMainLooper()

        val category = fragment.preferenceScreen.getPreference(0) as UpsidePreferenceCategory
        fun row(key: String): Preference = category.findPreference(key)!!
        assertTrue(row("upside_status").isVisible)
        assertEquals("Not checked yet\n→ Check now", row("upside_status").summary)
        assertTrue(row("upside_check_mode").isVisible)
        assertEquals("Automatically, once a day", row("upside_check_mode").summary)
        assertFalse(row("upside_sign_in").isVisible)
        assertFalse(row("upside_account").isVisible)
    }

    @Test
    fun `the main screen asks for notifications instead of sign-in`() {
        val activity = launchActivity()

        UpsideDialogs.attach(activity)
        ShadowLooper.idleMainLooper()

        val requested = shadowOf(activity).lastRequestedPermission.requestedPermissions.toList()
        assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), requested)
    }
}
