package io.github.kraxen72.upside

import androidx.annotation.DrawableRes

/**
 * Settings the host app passes to [Upside.init].
 *
 * Apps in a public repository set [requiresSignIn] to false and need no GitHub App credentials.
 *
 * Apps in a private repository pass the credentials of a GitHub App. Leave [githubClientSecret]
 * empty in builds without the secret (forks, CI); Upside then reports
 * [UpsideState.isConfigured] = false and the UI shows that updates are unavailable.
 */
public data class UpsideConfig(
    /** GitHub repository that publishes releases, as `owner/name`. */
    val repo: String,
    /** Client ID of the GitHub App users sign in to. Unused when [requiresSignIn] is false. */
    val githubClientId: String = "",
    /** Client secret of the same GitHub App. */
    val githubClientSecret: String = "",
    /** Small icon for update notifications; must be a monochrome drawable. */
    @DrawableRes val notificationIcon: Int,
    /** Check mode until the user picks another one. */
    val defaultCheckMode: CheckMode = CheckMode.AUTOMATIC,
    /** Web address for sign-in; change it for GitHub Enterprise Server or a local test server. */
    val githubUrl: String = "https://github.com",
    /** REST API address that matches [githubUrl]. */
    val githubApiUrl: String = "https://api.github.com",
    /** Set to false when [repo] is public; everyone then gets updates without a GitHub account. */
    val requiresSignIn: Boolean = true,
    /** Redirect URI that the GitHub App has registered for this app. */
    val redirectUri: RedirectUri = RedirectUri.SHARED,
) {
    init {
        require(repo.count { it == '/' } == 1) { "repo must look like owner/name, was '$repo'" }
    }

    internal val isConfigured: Boolean
        get() = !requiresSignIn || (githubClientId.isNotBlank() && githubClientSecret.isNotBlank())
}

/** Address that GitHub returns to after sign-in. The GitHub App must have it registered. */
public enum class RedirectUri {
    /**
     * `upside://auth/<applicationId>`. The GitHub App registers `upside://auth` once, with wildcard
     * matching, for any number of apps.
     */
    SHARED,

    /** `upside://<applicationId>/auth`. The GitHub App registers one for each app, up to 10. */
    PER_APP,
}

/** When Upside looks for new releases. "Check now" works in every mode. */
public enum class CheckMode {
    /** One daily background job while a network is available. */
    AUTOMATIC,

    /** When the app comes to the foreground, at most every 12 hours. */
    ON_OPEN,

    /** Only when the user taps "Check now". */
    NEVER,
}
