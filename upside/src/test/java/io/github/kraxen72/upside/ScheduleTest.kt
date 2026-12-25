package io.github.kraxen72.upside

import android.annotation.SuppressLint
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScheduleTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val config = UpsideConfig("friends/app", "client-id", "client-secret", notificationIcon = 0)

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    private fun dailyCheckStates(): List<WorkInfo.State> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork("upside-check").get().map { it.state }

    private fun signIn() {
        Store(context).apply {
            tokens = Tokens("access", 0, null, 0)
            account = "friend"
        }
    }

    @Test
    fun `schedules the daily check for a signed-in user in automatic mode`() {
        signIn()
        val runtime = Runtime(context, config)

        runtime.reconcileSchedule()

        assertEquals(listOf(WorkInfo.State.ENQUEUED), dailyCheckStates())
    }

    @Test
    fun `cancels the daily check when the user switches to checking on open`() {
        signIn()
        val runtime = Runtime(context, config)
        runtime.reconcileSchedule()

        runtime.updater.setCheckMode(CheckMode.ON_OPEN)
        runtime.reconcileSchedule()

        assertEquals(listOf(WorkInfo.State.CANCELLED), dailyCheckStates())
    }

    @Test
    fun `cancels the daily check after sign-out`() {
        signIn()
        val runtime = Runtime(context, config)
        runtime.reconcileSchedule()

        runtime.updater.signOut()
        runtime.reconcileSchedule()

        assertEquals(listOf(WorkInfo.State.CANCELLED), dailyCheckStates())
    }

    @Test
    fun `schedules the daily check without sign-in when the repository is public`() {
        val runtime = Runtime(context, UpsideConfig("friends/app", notificationIcon = 0, requiresSignIn = false))

        runtime.reconcileSchedule()

        assertEquals(listOf(WorkInfo.State.ENQUEUED), dailyCheckStates())
    }

    @Test
    @SuppressLint("RestrictedApi") // only setDelegate can undo the WorkManager from setUp
    fun `schedules the daily check later when WorkManager is missing at first`() {
        val runtime = Runtime(context, UpsideConfig("friends/app", notificationIcon = 0, requiresSignIn = false))
        WorkManagerImpl.setDelegate(null)
        runtime.reconcileSchedule()

        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        runtime.reconcileSchedule()

        assertEquals(listOf(WorkInfo.State.ENQUEUED), dailyCheckStates())
    }

    @Test
    fun `schedules the daily check on a phone restored from a backup`() {
        // Upside 0.1 stored this in the preferences, which a backup contains
        context.getSharedPreferences("io.github.kraxen72.upside", Context.MODE_PRIVATE).edit()
            .putBoolean("daily_check_scheduled", true).commit()
        val runtime = Runtime(context, UpsideConfig("friends/app", notificationIcon = 0, requiresSignIn = false))

        runtime.reconcileSchedule()

        assertEquals(listOf(WorkInfo.State.ENQUEUED), dailyCheckStates())
    }

    @Test
    fun `schedules nothing when a private app lacks its credentials`() {
        signIn()
        val runtime = Runtime(context, UpsideConfig("friends/app", notificationIcon = 0))

        runtime.reconcileSchedule()

        assertEquals(emptyList<WorkInfo.State>(), dailyCheckStates())
    }

    @Test
    fun `schedules nothing while signed out`() {
        val runtime = Runtime(context, config)

        runtime.reconcileSchedule()

        assertEquals(emptyList<WorkInfo.State>(), dailyCheckStates())
    }
}
