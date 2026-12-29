package io.github.kraxen72.upside.compose

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.kraxen72.upside.CheckMode
import io.github.kraxen72.upside.ReleaseApk
import io.github.kraxen72.upside.UpdateManifest
import io.github.kraxen72.upside.UpdateStatus
import io.github.kraxen72.upside.UpsideError
import io.github.kraxen72.upside.UpsideState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

private val RELEASE = UpdateManifest(
    applicationId = "com.example.app",
    versionCode = 20,
    versionName = "2.0.0",
    minSdk = 28,
    apk = ReleaseApk("app-2.0.0.apk", size = 1_000_000, sha256 = "aa".repeat(32)),
    signerSha256 = "bb".repeat(32),
    changelog = "## Changes\n- **Faster** start",
)

private val SIGNED_IN = UpsideState(
    appName = "Example",
    installedVersionName = "1.0.0",
    installedVersionCode = 10,
    isConfigured = true,
    account = "friend",
    isSigningIn = false,
    signInPrompted = true,
    checkMode = CheckMode.AUTOMATIC,
    lastCheckMillis = null,
    skippedVersionCode = null,
    update = UpdateStatus.Idle,
    error = null,
)

@RunWith(RobolectricTestRunner::class)
class UpsideComposeTest {
    @get:Rule
    val compose = createComposeRule()

    private fun showSettings(state: UpsideState) = compose.setContent {
        MaterialTheme { UpsideSettingsSection(state) }
    }

    private fun showPrompts(state: UpsideState) = compose.setContent {
        MaterialTheme {
            val snackbars = remember { SnackbarHostState() }
            Box {
                UpdatePrompts(state, snackbars)
                SnackbarHost(snackbars)
            }
        }
    }

    @Test
    fun `settings offer sign-in when signed out`() {
        showSettings(SIGNED_IN.copy(account = null))

        compose.onNodeWithText("Sign in with GitHub").assertIsDisplayed()
        compose.onNodeWithText("Check now").assertDoesNotExist()
        compose.onNodeWithText("Sign out").assertDoesNotExist()
    }

    /** Shows the settings [width] dp wide and returns the lines that "Not signed in" breaks into. */
    private fun signedOutLines(width: Int, fontScale: Float): List<String> {
        compose.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                    UpsideSettingsSection(SIGNED_IN.copy(account = null), Modifier.width(width.dp))
                }
            }
        }

        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Not signed in", useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val layout = layouts.single()
        val text = layout.layoutInput.text.text
        return (0 until layout.lineCount).map { text.substring(layout.getLineStart(it), layout.getLineEnd(it)).trim() }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `large text on a narrow screen moves the sign-in button below the whole words`() {
        assertEquals(listOf("Not signed in"), signedOutLines(width = 296, fontScale = 1.5f))

        val text = compose.onNodeWithText("Not signed in", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithText("Sign in with GitHub", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(button.top >= text.bottom)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the sign-in button stays beside the text at the normal size`() {
        assertEquals(listOf("Not signed in"), signedOutLines(width = 360, fontScale = 1f))

        val text = compose.onNodeWithText("Not signed in", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val button = compose.onNodeWithText("Sign in with GitHub", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(button.left >= text.right && button.top < text.bottom)
    }

    @Test
    fun `settings offer install with the account and check modes when an update is ready`() {
        showSettings(SIGNED_IN.copy(update = UpdateStatus.Ready(RELEASE)))

        compose.onNodeWithText("Version 2.0.0 is ready to install").assertIsDisplayed()
        compose.onNodeWithText("Install").assertIsDisplayed()
        compose.onNodeWithText("Signed in as friend").assertIsDisplayed()
        compose.onNodeWithText("Automatically, once a day").assertIsDisplayed()
    }

    @Test
    fun `settings offer checks without an account when the app does not require sign-in`() {
        showSettings(SIGNED_IN.copy(account = null, requiresSignIn = false))

        compose.onNodeWithText("Check now").assertIsDisplayed()
        compose.onNodeWithText("Automatically, once a day").assertIsDisplayed()
        compose.onNodeWithText("When opening the app").assertIsDisplayed()
        compose.onNodeWithText("Sign in with GitHub").assertDoesNotExist()
        compose.onNodeWithText("Not signed in").assertDoesNotExist()
        compose.onNodeWithText("Sign out").assertDoesNotExist()
    }

    @Test
    fun `does not ask to sign in when the app does not require it`() {
        showPrompts(SIGNED_IN.copy(account = null, signInPrompted = false, requiresSignIn = false))

        compose.onNodeWithText("Get updates").assertDoesNotExist()
    }

    @Test
    fun `settings show only the error when the first check failed`() {
        val error = UpsideError(UpsideError.Kind.INVALID_RELEASE, "release v1.9.1 has no update.json")

        showSettings(SIGNED_IN.copy(error = error))

        compose.onNodeWithText("release v1.9.1 has no update.json", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Not checked yet").assertDoesNotExist()
    }

    @Test
    fun `settings explain a missing secret instead of offering sign-in`() {
        showSettings(SIGNED_IN.copy(isConfigured = false, account = null))

        compose.onNodeWithText("Updates are not set up", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Sign in with GitHub").assertDoesNotExist()
    }

    @Test
    fun `asks once to sign in on first launch`() {
        showPrompts(SIGNED_IN.copy(account = null, signInPrompted = false))

        compose.onNodeWithText("Sign in with GitHub to get updates for Example.").assertIsDisplayed()
        compose.onNodeWithText("Not now").assertIsDisplayed()
    }

    @Test
    fun `shows the changelog from the ready snackbar`() {
        showPrompts(SIGNED_IN.copy(update = UpdateStatus.Ready(RELEASE)))

        compose.onNodeWithText("Update 2.0.0 is ready").assertIsDisplayed()
        compose.onNodeWithText("View").performClick()

        compose.onNodeWithText("Update to 2.0.0").assertIsDisplayed()
        compose.onNodeWithText("Changes\n• Faster start").assertIsDisplayed()
        compose.onNodeWithText("Skip this version").assertIsDisplayed()
        compose.onNodeWithText("Install").assertIsDisplayed()
    }

    @Test
    fun `announces the finished download after the update was available for a moment`() {
        var state by mutableStateOf(SIGNED_IN.copy(update = UpdateStatus.Available(RELEASE)))
        compose.setContent {
            MaterialTheme {
                val snackbars = remember { SnackbarHostState() }
                Box {
                    UpdatePrompts(state, snackbars)
                    SnackbarHost(snackbars)
                }
            }
        }
        compose.waitForIdle()

        state = state.copy(update = UpdateStatus.Downloading(RELEASE, 0f))
        compose.waitForIdle()
        state = state.copy(update = UpdateStatus.Ready(RELEASE))

        compose.onNodeWithText("Update 2.0.0 is ready").assertIsDisplayed()
    }

    @Test
    fun `announces a download that finished while another screen was open`() {
        var state by mutableStateOf(SIGNED_IN.copy(update = UpdateStatus.Available(RELEASE)))
        var mainScreenOpen by mutableStateOf(true)
        compose.setContent {
            MaterialTheme {
                val screens = rememberSaveableStateHolder()
                if (mainScreenOpen) {
                    screens.SaveableStateProvider("main") {
                        val snackbars = remember { SnackbarHostState() }
                        Box {
                            UpdatePrompts(state, snackbars)
                            SnackbarHost(snackbars)
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("Update 2.0.0 is available").assertIsDisplayed()

        mainScreenOpen = false
        compose.waitForIdle()
        state = state.copy(update = UpdateStatus.Ready(RELEASE))
        mainScreenOpen = true

        compose.onNodeWithText("Update 2.0.0 is ready").assertIsDisplayed()
    }

    @Test
    fun `stays quiet about a skipped version`() {
        showPrompts(SIGNED_IN.copy(update = UpdateStatus.Ready(RELEASE), skippedVersionCode = RELEASE.versionCode))

        compose.onNodeWithText("Update 2.0.0 is ready").assertDoesNotExist()
    }
}
