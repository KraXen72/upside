package io.github.kraxen72.upside

/** Everything the UI needs to show Upside's status. Read it from [Upside.state]. */
public data class UpsideState(
    val appName: String,
    val installedVersionName: String,
    val installedVersionCode: Long,
    /** False when the app requires sign-in and the build has no GitHub client secret. */
    val isConfigured: Boolean,
    /** GitHub login of the signed-in user, or null when signed out. */
    val account: String?,
    val isSigningIn: Boolean,
    /** True once the one-time "Sign in to get updates" dialog was shown. */
    val signInPrompted: Boolean,
    val checkMode: CheckMode,
    /** Time of the last successful check, in epoch milliseconds. */
    val lastCheckMillis: Long?,
    val skippedVersionCode: Long?,
    val update: UpdateStatus,
    /** Failure of the most recent operation; cleared when the next one succeeds. */
    val error: UpsideError?,
    /** False for apps in a public repository, see [UpsideConfig.requiresSignIn]. */
    val requiresSignIn: Boolean = true,
) {
    val isSignedIn: Boolean get() = account != null

    /** True when the user has to sign in before Upside can look for updates. */
    val needsSignIn: Boolean get() = isConfigured && requiresSignIn && !isSignedIn

    /** True when Upside can look for updates now. */
    val canCheck: Boolean get() = isConfigured && !needsSignIn

    /** The newer release Upside knows about, whatever its download state. */
    val pendingUpdate: UpdateManifest? get() = (update as? UpdateStatus.WithUpdate)?.manifest

    /** True when the user chose "Skip this version" for [pendingUpdate]. */
    val isPendingUpdateSkipped: Boolean
        get() = pendingUpdate != null && pendingUpdate?.versionCode == skippedVersionCode
}

/** Progress of the newest release from discovery to install. */
public sealed interface UpdateStatus {
    /** A status that refers to a specific newer release. */
    public sealed interface WithUpdate : UpdateStatus {
        public val manifest: UpdateManifest
    }

    /** No newer release is known: never checked, or the last check found none. */
    public data object Idle : UpdateStatus

    public data object Checking : UpdateStatus

    /** A newer release exists but is not downloaded yet (metered network or download failed). */
    public data class Available(override val manifest: UpdateManifest) : WithUpdate

    /** [progress] runs from 0 to 1. */
    public data class Downloading(override val manifest: UpdateManifest, val progress: Float) : WithUpdate

    /** The APK is downloaded and verified; installing needs at most one tap. */
    public data class Ready(override val manifest: UpdateManifest) : WithUpdate

    public data class Installing(override val manifest: UpdateManifest) : WithUpdate
}

/** Why the last operation failed. [detail] holds technical context for the user, if any. */
public data class UpsideError(val kind: Kind, val detail: String? = null) {
    public enum class Kind {
        /** GitHub returned 404: no release yet, or the user has not accepted the repo invitation. */
        NO_ACCESS,

        /** The app's public repository does not exist or has no release yet. */
        NO_RELEASE,

        /** The sign-in expired and could not be refreshed; the user was signed out. */
        SESSION_EXPIRED,
        NETWORK,

        /** The release is missing `update.json` or the APK, or a check on them failed. */
        INVALID_RELEASE,

        /** The newer release needs a newer Android version; [detail] holds its minSdk. */
        INCOMPATIBLE,
        SIGN_IN_FAILED,
        INSTALL_FAILED,
    }
}
