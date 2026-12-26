package io.github.kraxen72.upside

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

/** Runs the daily check and notification-triggered downloads. */
internal class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!Upside.isInitialized) return Result.failure()
        val runtime = Upside.requireRuntime

        val error = when (inputData.getString(ACTION)) {
            ACTION_DOWNLOAD -> runtime.updater.download() ?: runtime.afterDownload()
            else -> runtime.checkAndDownload(background = true)
        }
        val retry = error?.kind == UpsideError.Kind.NETWORK && runAttemptCount < MAX_RETRIES
        return if (retry) Result.retry() else Result.success()
    }

    companion object {
        const val ACTION = "action"
        const val ACTION_CHECK = "check"
        const val ACTION_DOWNLOAD = "download"
        private const val MAX_RETRIES = 3
    }
}

/** Receives taps on the "update available" notification and starts the download. */
internal class DownloadReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!Upside.isInitialized) return
        Upside.requireRuntime.enqueueDownload()
    }
}

/** False when Android 13 or newer has not granted the notification permission. */
internal fun Context.canPostNotifications(): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

/** Posts Upside's notifications with the host app's icon. */
internal class Notifier(private val context: Context, private val config: UpsideConfig) {
    fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.upside_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        )
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun showAvailable(manifest: UpdateManifest, apkSize: Long) {
        val appName = Upside.state.value.appName
        val intent = Intent(context, DownloadReceiver::class.java)
        val tap = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
        val size = Formatter.formatShortFileSize(context, apkSize)
        show(
            title = context.getString(R.string.upside_notification_available, appName, manifest.versionName),
            text = context.getString(R.string.upside_notification_tap_download, size),
            tap = tap,
        )
    }

    fun showReady(manifest: UpdateManifest) {
        val appName = Upside.state.value.appName
        val tap = PendingIntent.getActivity(
            context,
            0,
            InstallActivity.intent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        show(
            title = context.getString(R.string.upside_notification_ready, appName, manifest.versionName),
            text = context.getString(R.string.upside_notification_tap_install),
            tap = tap,
        )
    }

    fun cancel() = NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)

    @SuppressLint("MissingPermission") // lint does not look inside canPostNotifications
    private fun show(title: String, text: String, tap: PendingIntent) {
        if (!context.canPostNotifications()) return

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(config.notificationIcon)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    private companion object {
        const val CHANNEL_ID = "upside_updates"
        const val NOTIFICATION_ID = 0x5570
    }
}
