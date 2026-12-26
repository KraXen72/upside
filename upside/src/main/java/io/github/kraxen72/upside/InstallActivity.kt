package io.github.kraxen72.upside

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.IntentCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Installs the downloaded update: gets the install permission if needed, then commits a
 * [PackageInstaller] session. The session reports back to this activity, so the system's
 * confirmation dialog can open from the foreground. The activity has no UI of its own.
 */
internal class InstallActivity : Activity() {
    private var waitingForPermission = false
    private var leftForSettings = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Upside.isInitialized) return finish()

        waitingForPermission = savedInstanceState?.getBoolean(KEY_WAITING) ?: false
        leftForSettings = waitingForPermission

        when {
            intent.action == ACTION_STATUS -> handleStatus(intent)
            savedInstanceState == null -> start()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == ACTION_STATUS) handleStatus(intent)
    }

    override fun onPause() {
        super.onPause()
        if (waitingForPermission) leftForSettings = true
    }

    override fun onResume() {
        super.onResume()
        if (!leftForSettings) return

        // back from the "install unknown apps" screen
        waitingForPermission = false
        leftForSettings = false
        if (packageManager.canRequestPackageInstalls()) start() else finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_WAITING, waitingForPermission)
    }

    private fun start() {
        val runtime = Upside.requireRuntime
        val (_, apk) = runtime.updater.readyApk() ?: return finish()

        if (!packageManager.canRequestPackageInstalls()) {
            val hint = getString(R.string.upside_install_permission_hint, runtime.updater.state.value.appName)
            Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
            val settings = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            startActivity(settings)
            waitingForPermission = true
            return
        }

        runtime.notifier.cancel()
        runtime.updater.setInstalling(true)
        runtime.scope.launch {
            try {
                withContext(Dispatchers.IO) { commitSession(apk) }
            } catch (e: IOException) {
                reportFailure(e)
            } catch (e: SecurityException) {
                // the phone's owner or a policy forbids installs
                reportFailure(e)
            } catch (e: IllegalStateException) {
                // the system ended the session, or has too many of them
                reportFailure(e)
            }
        }
    }

    private fun reportFailure(e: Exception) {
        Upside.requireRuntime.updater.reportInstallFailure(e.message)
        if (!isDestroyed) finish()
    }

    private fun commitSession(apk: File) {
        val installer = packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                setRequestUpdateOwnership(true)
            }
        }

        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            session.openWrite("base.apk", 0, apk.length()).use { output ->
                apk.inputStream().use { it.copyTo(output) }
                session.fsync(output)
            }
            session.commit(statusReceiver().intentSender)
            session.close()
        } catch (e: Exception) {
            session.abandon()
            throw e
        }
    }

    private fun statusReceiver(): PendingIntent {
        val intent = Intent(this, InstallActivity::class.java).setAction(ACTION_STATUS)
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getActivity(this, 0, intent, mutable or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun handleStatus(result: Intent) {
        val updater = Upside.requireRuntime.updater
        when (val status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(result, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) startActivity(confirm)
                // the outcome arrives as a new status intent
            }
            // on success Android replaces this process; nothing else runs
            PackageInstaller.STATUS_SUCCESS -> updater.setInstalling(false)
            PackageInstaller.STATUS_FAILURE_ABORTED -> updater.setInstalling(false)
            else -> {
                val message = result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
                updater.reportInstallFailure(message)
                Toast.makeText(this, getString(R.string.upside_install_failed, message), Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }

    companion object {
        private const val ACTION_STATUS = "io.github.kraxen72.upside.INSTALL_STATUS"
        private const val KEY_WAITING = "waiting_for_permission"

        fun intent(context: Context): Intent {
            val intent = Intent(context, InstallActivity::class.java)
            if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return intent
        }
    }
}
