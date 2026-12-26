# Upside: APK updater for apps on GitHub releases

Status: spec round 2, decisions settled. Ownership: instrumental.

## Goal

Friends install a private app once. After a one-time "Sign in with GitHub", the app finds new
releases, downloads them, and installs them with at most one tap. App repos stay private. Upside
itself is a public repo.

The app never requires sign-in or internet. Without sign-in it works normally and only lacks
updates.

Apps in a public repository get updates without sign-in, see [Public apps](#public-apps).

## Pieces

| Piece | Where | Job |
|---|---|---|
| GitHub organization (free) | github.com | Owns the private app repos. Friends are invited as read-only outside collaborators. |
| GitHub App "Upside" | the org | Login target. Its tokens can only read repo contents and releases. |
| `upside` library | public repo, published via JitPack | Sign-in, check, download, install, permission prompts, UI. |
| Release script | each app repo | Builds, signs, writes `update.json`, uploads both to a GitHub release. |

No server. The GitHub App client secret ships inside each private APK (accepted risk: private
distribution only). If that changes, a small Cloudflare Worker can broker the token exchange
without changing the app-facing API.

## Friend onboarding

1. Friend creates a GitHub account. You invite them to the repo; they click Accept in the email.
2. They download the APK from the release page on GitHub (or you send the file) and install it.
   Android asks once to allow the browser/file manager to install apps.
3. On first launch the app shows a one-time dialog "Sign in with GitHub to get updates", and
   the app's settings show the same as a banner at the top until signed in.
4. Sign-in opens GitHub's authorize page in a Custom Tab. They are usually already logged in,
   so it is one tap. GitHub redirects back to the app.

## Update flow

1. Check (see modes) reads the latest release's `update.json` with the friend's token.
2. Unmetered network: download in the background. Metered: notify only; download on tap. The APK
   for the phone's processor type is used if the release has one, else the universal APK.
3. Ready: notification "Update ready, tap to install", or a snackbar/dialog if the app is opened
   first. The dialog shows the changelog and offers "Skip this version".
4. Install permission: if `canRequestPackageInstalls()` is false, Upside shows `"Toggle this switch to get updates for <App>"` and opens `ACTION_MANAGE_UNKNOWN_APP_SOURCES` for the app. On return it resumes the install.
5. Install via `PackageInstaller` session with `USER_ACTION_NOT_REQUIRED` and, on Android 14+,
   `setRequestUpdateOwnership(true)`. The first self-update shows the system dialog once; later
   ones are silent when Android allows. Downloaded-but-not-installed updates survive restarts.

## Public apps

A public app sets `requiresSignIn = false` and passes no GitHub App credentials. The update flow,
check modes and `update.json` are the same as for private apps, with these differences:

- `update.json` and the APK come from the release's public download links, which need no token and
  do not count towards the REST API's hourly limit.
- The settings show the status and check modes right away. There are no sign-in prompts or account
  rows.
- `UpsideUpdateHost` and `UpsideDialogs.attach` ask for the notification permission once, if checks
  are automatic. Private apps ask after sign-in.

## Release manifest (`update.json`)

Release asset next to the APK; language-agnostic so other clients can implement it.

```json
{
  "schema": 1,
  "applicationId": "io.github.kraxen72.mast",
  "versionCode": 1010000,
  "versionName": "1.10.0",
  "minSdk": 33,
  "apk": { "name": "mast-1.10.0.apk", "size": 12345678, "sha256": "…" },
  "signerSha256": "…",
  "changelog": "markdown",
  "apksByAbi": {
    "arm64-v8a": { "name": "mast-1.10.0-arm64-v8a.apk", "size": 5678901, "sha256": "…" }
  }
}
```

`apk` is the universal APK. The optional `apksByAbi` lists smaller ones for a single processor type
each, by Android ABI name. Clients that do not know the field use `apk`.

The client checks sha256 and the signing certificate before installing.

## Check modes (per app, user-changeable)

| Mode | Behaviour |
|---|---|
| Automatic (default) | One daily WorkManager periodic job, network required, backoff retries. |
| On open | Check when the app comes to the foreground, at most every 12 h. |
| Never | Only "Check now". |

## UI shipped by the library

Upside ships its UI and themes itself from the host app, tested on both apps:

- Compose: `UpsideSettingsSection()` and `UpsideUpdateHost()` (snackbar + dialogs), using the
  host's `MaterialTheme`.
- XML: `UpsidePreferenceFragment` / `UpsidePreference` and dialog helpers using the host's
  Material Components theme attributes.
- Notifications use the host's small icon from config.

The core module has no Compose dependency; `upside-compose` is a separate artifact.

## Integration (the agent prompt "set up auto-update through Upside")

```kotlin
// Application.onCreate
Upside.init(this, UpsideConfig(
    repo = "my-org/mast",
    githubClientId = "Iv23…",
    githubClientSecret = BuildConfig.UPSIDE_SECRET,
    notificationIcon = R.drawable.ic_notification,
))
```

Plus: one settings entry, `UpsideUpdateHost` in the main screen, and the release script
uploading `update.json`. The library README will carry a step-by-step checklist for agents.

## Per-app notes

- **Mast** (Compose, minSdk 33): Updates section in `AboutScreen.kt` area; extend
  `scripts/release.sh publish`. AGENTS.md now allows the daily check.
- **uhabits2** (XML, minSdk 28, AGP 8.9, Kotlin 2.1): integration in one fork-owned file plus a
  preference entry; extend `tools/publish-release.py`. Library must compile against these versions.

## Library publishing

JitPack: builds tagged commits of the public repo on demand; apps add
`maven("https://jitpack.io")`. Works for any Gradle Android app. Maven Central can replace it
later by changing the dependency coordinates.

## Next steps

1. Create org, move repos, create GitHub App (contents: read, redirect URI `upside://auth` with
   wildcard matching; each app uses `upside://auth/<applicationId>`).
2. Build `upside` core + compose + XML UI.
3. Integrate Mast, release, test update on phone; then uhabits2.
