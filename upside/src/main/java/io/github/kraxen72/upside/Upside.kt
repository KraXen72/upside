package io.github.kraxen72.upside

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Entry point of the Upside updater. Call [init] once in `Application.onCreate`; everything
 * else is safe to call from the main thread afterwards.
 */
public object Upside {
    private var runtime: Runtime? = null

    internal val requireRuntime: Runtime
        get() = runtime ?: error("Call Upside.init() in Application.onCreate first")

    /** True after [init]; UI components show nothing before that. */
    public val isInitialized: Boolean get() = runtime != null

    /** Current sign-in, check and download state. */
    public val state: StateFlow<UpsideState> get() = requireRuntime.updater.state

    public fun init(context: Context, config: UpsideConfig) {
        if (runtime != null) return
        val created = Runtime(context.applicationContext, config)
        runtime = created
        created.start()
    }

    /** Opens GitHub's sign-in page in a Custom Tab; returns to the app afterwards. */
    public fun signIn(context: Context) {
        val intent = Intent(context, AuthActivity::class.java)
        if (context !is Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    public fun signOut() {
        val current = requireRuntime
        current.updater.signOut()
        current.reconcileSchedule()
    }

    /** Checks for a new release right away and downloads it on unmetered networks. */
    public fun checkNow() {
        val current = requireRuntime
        current.scope.launch { current.checkAndDownload(background = false) }
    }

    /** Downloads the pending update on any network. */
    public fun download() {
        val current = requireRuntime
        current.scope.launch { current.updater.download() }
    }

    /** Installs the downloaded update, asking for the install permission first if needed. */
    public fun install(context: Context) {
        context.startActivity(InstallActivity.intent(context))
    }

    /** Stops prompting for [versionCode]; a later release prompts again. */
    public fun skip(versionCode: Long) {
        val current = requireRuntime
        current.updater.skip(versionCode)
        current.notifier.cancel()
    }

    public fun setCheckMode(mode: CheckMode) {
        val current = requireRuntime
        current.updater.setCheckMode(mode)
        current.reconcileSchedule()
    }

    /** Records that the one-time "Sign in to get updates" prompt was shown. */
    public fun markSignInPrompted() {
        requireRuntime.updater.markSignInPrompted()
    }

    /**
     * Asks once for the notification permission, so that the daily check can announce updates.
     *
     * Does nothing in apps that require sign-in; those ask after signing in. `UpsideUpdateHost`
     * and `UpsideDialogs.attach` call this for the main screen. [context] must belong to an activity.
     */
    public fun askForNotifications(context: Context) {
        val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull() ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || activity.canPostNotifications()) return
        if (!requireRuntime.updater.claimNotificationPrompt()) return
        activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_REQUEST_CODE)
    }

    // the host activity also receives the result, so the code should not match one of its own
    private const val NOTIFICATION_REQUEST_CODE = 0x5570
}

/** Everything [Upside] holds after init. */
internal class Runtime(val context: Context, val config: UpsideConfig) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = Store(context)
    val updater = Updater(
        config = config,
        app = appInfo(context),
        store = store,
        github = GitHub(
            config.githubClientId,
            config.githubClientSecret,
            webBase = config.githubUrl.trimEnd('/'),
            apiBase = config.githubApiUrl.trimEnd('/'),
        ),
        verifier = ApkVerifier.forContext(context),
        apkDir = File(context.noBackupFilesDir, "upside"),
    )
    val notifier = Notifier(context, config)

    fun start() {
        notifier.createChannel()
        reconcileSchedule()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = onAppForeground()
        })
    }

    private val isForeground: Boolean
        get() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    private fun onAppForeground() {
        val state = updater.state.value

        // an install that ended without a result (e.g. its dialog was closed) must not stay "Installing"
        val installing = state.update is UpdateStatus.Installing
        if (installing && context.packageManager.packageInstaller.mySessions.isEmpty()) {
            updater.setInstalling(false)
        }

        if (!state.canCheck || state.checkMode != CheckMode.ON_OPEN) return
        if (System.currentTimeMillis() - updater.lastCheckAttemptMillis < ON_OPEN_INTERVAL_MILLIS) return
        scope.launch { checkAndDownload(background = true) }
    }

    /**
     * Schedules the daily check when it should run and cancels it otherwise.
     *
     * WorkManager is touched only when that decision changes, so app starts stay cheap. Without
     * WorkManager, as in host tests that never initialize it, the next app start tries again.
     */
    fun reconcileSchedule() {
        val state = updater.state.value
        val wanted = state.canCheck && state.checkMode == CheckMode.AUTOMATIC
        if (wanted == store.dailyCheckScheduled) return

        val workManager = try {
            WorkManager.getInstance(context)
        } catch (e: IllegalStateException) {
            Log.e("Upside", "The daily update check needs WorkManager, which this app did not initialize", e)
            return
        }
        if (wanted) {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(1, TimeUnit.DAYS)
                .setConstraints(networkConstraint())
                .setInitialDelay(1, TimeUnit.DAYS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .setInputData(workDataOf(UpdateWorker.ACTION to UpdateWorker.ACTION_CHECK))
                .build()
            workManager.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            workManager.cancelUniqueWork(PERIODIC_WORK)
        }
        store.dailyCheckScheduled = wanted
    }

    /** Downloads in the background, e.g. after the user taps an "update available" notification. */
    fun enqueueDownload() {
        val request = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setConstraints(networkConstraint())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
            .setInputData(workDataOf(UpdateWorker.ACTION to UpdateWorker.ACTION_DOWNLOAD))
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(DOWNLOAD_WORK, ExistingWorkPolicy.KEEP, request)
    }

    /**
     * Checks, then downloads on unmetered networks or notifies on metered ones.
     *
     * Skipped versions are not downloaded in the [background]. Notifications appear only while
     * the app is not in the foreground; in the foreground the in-app UI shows the update.
     */
    suspend fun checkAndDownload(background: Boolean): UpsideError? {
        updater.check()?.let { return it }

        val state = updater.state.value
        val manifest = state.pendingUpdate ?: return null
        if (background && state.isPendingUpdateSkipped) return null

        if (state.update is UpdateStatus.Available) {
            if (isMetered()) {
                notifyUnlessForeground(manifest, ready = false)
                return null
            }
            updater.download()?.let { return it }
        }
        return afterDownload()
    }

    /** Announces a finished download. */
    fun afterDownload(): UpsideError? {
        val state = updater.state.value
        val update = state.update
        if (update is UpdateStatus.Ready && !state.isPendingUpdateSkipped) {
            notifyUnlessForeground(update.manifest, ready = true)
        }
        return state.error
    }

    private fun notifyUnlessForeground(manifest: UpdateManifest, ready: Boolean) {
        if (isForeground) return
        if (updater.claimNotification(manifest.versionCode, ready)) return
        if (ready) return notifier.showReady(manifest)
        val apkSize = updater.pendingApkSize ?: return
        notifier.showAvailable(manifest, apkSize)
    }

    private fun isMetered(): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        return connectivity.isActiveNetworkMetered
    }

    private fun networkConstraint() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    private companion object {
        const val PERIODIC_WORK = "upside-check"
        const val DOWNLOAD_WORK = "upside-download"
        const val ON_OPEN_INTERVAL_MILLIS = 12 * 60 * 60 * 1000L

        fun appInfo(context: Context): AppInfo {
            val packageInfo = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_META_DATA)
            return AppInfo(
                packageName = context.packageName,
                appName = context.applicationInfo.loadLabel(context.packageManager).toString(),
                versionName = packageInfo.versionName.orEmpty(),
                versionCode = PackageInfoCompat.getLongVersionCode(packageInfo),
            )
        }
    }
}
