package io.github.kraxen72.upside

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import kotlinx.coroutines.launch

/**
 * Runs one GitHub sign-in: opens the authorize page in a Custom Tab and receives the redirect.
 *
 * [AuthRedirectActivity] forwards the redirect here with `CLEAR_TOP`, which also closes the
 * Custom Tab that sits above this activity. The activity has no UI of its own.
 */
internal class AuthActivity : Activity() {
    private var browserOpened = false
    private var leftForBrowser = false
    private var handlingRedirect = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Upside.isInitialized) return finish()

        browserOpened = savedInstanceState?.getBoolean(KEY_BROWSER_OPENED) ?: false
        leftForBrowser = browserOpened

        val redirect = intent.data
        when {
            redirect != null -> handleRedirect(redirect)
            !browserOpened -> openBrowser()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.data?.let(::handleRedirect)
    }

    override fun onPause() {
        super.onPause()
        if (browserOpened) leftForBrowser = true
    }

    override fun onResume() {
        super.onResume()
        // back from the browser without a redirect: the user cancelled
        if (leftForBrowser && !handlingRedirect) finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_BROWSER_OPENED, browserOpened)
    }

    private fun openBrowser() {
        val url = Upside.requireRuntime.updater.beginSignIn()
        try {
            CustomTabsIntent.Builder().build().launchUrl(this, Uri.parse(url))
            browserOpened = true
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, R.string.upside_no_browser, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun handleRedirect(redirect: Uri) {
        if (handlingRedirect) return
        handlingRedirect = true

        val runtime = Upside.requireRuntime
        runtime.scope.launch {
            val signedIn = runtime.updater.completeSignIn(redirect)
            if (signedIn) {
                runtime.reconcileSchedule()
                Upside.checkNow()
            }
            if (isDestroyed) return@launch
            if (signedIn && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !canPostNotifications()) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            } else {
                finish()
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        finish()
    }

    private companion object {
        const val KEY_BROWSER_OPENED = "browser_opened"
        const val REQUEST_NOTIFICATIONS = 1
    }
}

/** Receives the [RedirectUri] from the browser and hands it to [AuthActivity]. */
internal class AuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()

        // other apps can start this activity with any data, or none
        val redirect = intent.data?.takeIf { it.isHierarchical } ?: return
        val forward = Intent(this, AuthActivity::class.java)
            .setData(redirect)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(forward)
    }
}
