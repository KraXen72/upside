# Upside

Upside updates Android apps that you publish through GitHub releases. The user installs the app
once. From then on the app finds new releases, downloads them and installs them with at most one
tap.

| App repository | What the user does |
| --- | --- |
| Public | Nothing. Updates work right after the install, without a GitHub account. |
| Private | Taps "Sign in with GitHub" once. You choose who has access to the repository. |

The app works normally without internet or sign-in; it only lacks updates.

## Invite a friend to a private app

A friend needs read access to the app's private repository; that access is what lets Upside
see the releases. Each app repository is shared separately.

1. **The friend creates a GitHub account** and tells you the username.
2. **Invite them with read access.** On the repository, open Settings → Collaborators and teams
   → Add people, enter the username and pick the **Read** role. Or from a terminal:

   ```sh
   gh api -X PUT repos/<org>/<repo>/collaborators/<username> -f permission=pull
   ```

3. **They accept the invitation** from the email GitHub sends, or at
   `https://github.com/<org>/<repo>/invitations` while signed in.
4. **They install the app once.** They download the APK from the repository's latest release
   (`https://github.com/<org>/<repo>/releases/latest`, signed in) and open it. Android asks once
   to allow the browser or file manager to install apps.
5. **They sign in.** On first launch the app asks "Sign in with GitHub to get updates". GitHub
   opens, they tap Authorize, and the app comes back signed in. From then on updates arrive by
   themselves; installing one takes at most one tap.

To remove someone, delete them under Collaborators and teams. Their app keeps working, but its
checks then fail with "No release found".

## How it works

This is the flow of a private app. A public app skips the sign-in.

```mermaid
sequenceDiagram
    participant App as App with Upside
    participant GitHub
    App->>GitHub: Sign in (Custom Tab, GitHub App)
    GitHub-->>App: upside://auth/<applicationId>?code=…
    App->>GitHub: Daily: latest release, update.json
    App->>GitHub: Wi-Fi: download the APK
    App->>App: Check SHA-256 and signing certificate
    App->>App: Notification "Update ready" → install
```

1. **Sign-in (private apps).** The app opens GitHub's authorize page of the "Upside" GitHub App.
   GitHub sends the user back to `upside://auth/<applicationId>`, and Upside exchanges the code for a token. The
   token can only read repositories that the user can see and the GitHub App is installed on.
2. **Check.** Once a day (or when the app opens, or only on "Check now"), Upside reads
   `update.json` from the repository's latest release.
3. **Download.** On an unmetered network Upside downloads the APK right away. On a metered network
   it posts "Update available, tap to download". If the release has an APK for the phone's processor type, Upside
   picks that one, see [Smaller downloads for large apps](#smaller-downloads-for-large-apps).
4. **Verify.** The APK must match the SHA-256 in `update.json`, be the same app with the announced
   version, and be signed with the certificate named in `update.json` and by the installed app.
5. **Install.** "Update ready, tap to install" starts a `PackageInstaller` session. If the app may
   not install apps yet, Upside opens the system switch for it and shows "Toggle this switch to get
   updates for <App>". Android 12 and newer can install later updates without a confirmation.

An interrupted download continues where it stopped. The GitHub tokens stay out of Android backups.

The GitHub App's client secret ships inside each private app's APK, so share those APKs only with people you
trust. Someone who extracts the secret can build an app that asks people to sign in to your GitHub App. If a person
approves that on GitHub, that app can read the repositories that both the person and the GitHub App can access. It
cannot publish updates: Upside installs only APKs signed with the same key as the installed app. Public apps contain no
secret.

Public apps read releases through GitHub's download links
(`https://github.com/<owner>/<repo>/releases/latest/download/update.json`). GitHub limits its REST
API to 60 requests per hour for each IP address without sign-in, which people on the same network
would share.

## Modules

| Artifact | Use it for |
| --- | --- |
| `upside` | Core: sign-in, checks, downloads, install. No UI toolkit dependency. |
| `upside-compose` | Jetpack Compose UI, themed by the app's `MaterialTheme` |
| `upside-xml` | View-based UI: preferences and dialogs, themed by the app's Material Components theme |

Both UI artifacts include `upside`. Coordinates on JitPack are
`com.github.KraXen72.upside:<artifact>:<version>`; versions are the repository's tags.

## One-time setup for private apps

Public apps need none of this; continue with the checklist.

1. Create a GitHub organization, move the private app repositories into it, and invite each friend
   as an outside collaborator with read access. Friends accept the email invitation.
2. In the organization's settings, create a GitHub App (Developer settings → GitHub Apps → New):
   - **Identifying and authorizing users → Redirect URI:** `upside://auth`, with wildcard matching turned on. This
     one entry covers every app, because each app signs in through `upside://auth/<applicationId>`. For a GitHub App
     that serves one app, register that full address without wildcard matching.
   - **Expire user authorization tokens:** on. Upside refreshes tokens.
   - **Webhook:** off.
   - **Repository permissions:** Contents → Read-only. Releases need no other permission.
   - **Where can this app be installed:** only this account.
3. Install the GitHub App on the organization, for all repositories. New apps in the organization then need no further
   change on GitHub. If you select repositories instead, add each new app's repository to the installation.
4. Copy the Client ID and generate a client secret. Each app reads both from a git-ignored file
   (usually `local.properties`) at build time.

### Apps with their own redirect URI

Before version 0.3.0, each app signed in through its own redirect URI, `upside://<applicationId>/auth`. A GitHub App
accepts up to 10 of them. This still works: keep the URI registered and set `redirectUri = RedirectUri.PER_APP` in the
app's `UpsideConfig` when you update Upside to 0.3.0 or newer. To switch the app to the shared URI, leave `redirectUri` out,
and remove the old URI from the GitHub App once nobody uses a version from before the switch.

## Checklist: set up auto-update through Upside

Follow these steps in the app repository. The app needs `minSdk` 26 or higher.

1. **Repository.** In `settings.gradle.kts`, under `dependencyResolutionManagement.repositories`:

   ```kotlin
   maven("https://jitpack.io") { content { includeGroup("com.github.KraXen72.upside") } }
   ```

2. **Dependency.** Compose apps add `com.github.KraXen72.upside:upside-compose:<version>`;
   View-based apps add `com.github.KraXen72.upside:upside-xml:<version>`.
3. **Credentials (private apps).** Read `upside.clientId` and `upside.clientSecret` from
   `local.properties` into `BuildConfig` fields, escaped as string literals, with an empty default. Do not commit them.
4. **Init.** In `Application.onCreate` of a private app:

   ```kotlin
   Upside.init(this, UpsideConfig(
       repo = "my-org/my-app",
       githubClientId = BuildConfig.UPSIDE_CLIENT_ID,
       githubClientSecret = BuildConfig.UPSIDE_CLIENT_SECRET,
       notificationIcon = R.drawable.ic_notification, // monochrome small icon
   ))
   ```

   Of a public app:

   ```kotlin
   Upside.init(this, UpsideConfig(
       repo = "my-org/my-app",
       notificationIcon = R.drawable.ic_notification, // monochrome small icon
       requiresSignIn = false,
   ))
   ```

5. **Settings entry.**
   - Compose: `UpsideSettingsSection()` where the app shows settings or About. In a private app,
     put `UpsideSignInBanner()` at the top of the settings screen if the section is further down.
   - XML: add `<io.github.kraxen72.upside.xml.UpsidePreferenceCategory />` to the preference XML,
     and in a private app `<io.github.kraxen72.upside.xml.UpsideSignInPreference />` at its top. Use
     `app:iconSpaceReserved="false"` on both when the other preferences do. Alternatively,
     `<io.github.kraxen72.upside.xml.UpsidePreference />` is one row that opens a separate screen.
6. **Prompts on the main screen.**
   - Compose: call `UpsideUpdateHost(snackbarHostState)` inside the main screen and pass the
     `SnackbarHostState` of its `Scaffold`. Without an argument it draws its own snackbar.
   - XML: call `UpsideDialogs.attach(this)` in the main activity's `onCreate`.
   - In a public app, this also asks for the notification permission once.
7. **Release script.** Copy [`tools/upside_manifest.py`](tools/upside_manifest.py) into the app
   repository. After building the signed APK, run it and upload `update.json` next to the APK on
   the same GitHub release:

   ```sh
   python3 scripts/upside_manifest.py app-release.apk --apk-name my-app-1.2.0.apk \
       --changelog-file notes.md -o update.json
   gh release create v1.2.0 my-app-1.2.0.apk update.json --notes-file notes.md
   ```

   Upside reads the latest published release only, so publish drafts after all uploads finish.
   The `--apk-name` must equal the APK's asset name on the release. For an app above roughly 50 MB, also set up
   [smaller downloads](#smaller-downloads-for-large-apps).
8. **Access (private apps).** The GitHub App must be installed on the app's repository.
9. **Verify.** "Check now" must report the latest release. In a private app, sign in first. A
   private app built without credentials says "Updates are not set up in this build".

Copies installed before the app included Upside cannot update themselves. Their users install the
first release with Upside by hand, signed with the same key.

The library manifest adds the permissions Upside needs (`INTERNET`, `REQUEST_INSTALL_PACKAGES`,
`UPDATE_PACKAGES_WITHOUT_USER_ACTION`, `ENFORCE_UPDATE_OWNERSHIP`, `POST_NOTIFICATIONS`) and the
activity that receives the redirect after sign-in. On Android 13 and newer, Upside asks for
the notification permission if the app does not have it yet: a private app after sign-in, a public
app when its main screen first opens. Without the permission, updates are announced only inside the
app.

## Smaller downloads for large apps

An APK contains the app's native libraries once for each processor type (ABI) it supports. An app with large native
libraries can publish an additional APK for each type. Upside then downloads the one for the phone's processor by
itself; the user sees no difference except a smaller download.

1. Build the APKs, in the `android` block of the app's `build.gradle.kts`:

   ```kotlin
   splits {
       abi {
           isEnable = true
           isUniversalApk = true
           reset()
           include("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
       }
   }
   ```

   All APKs of a release must have the same version code, which is the default.
2. Pass them to `upside_manifest.py` after `--abi-apks`. The first APK stays the universal one. The script reads the
   processor type from each APK, and takes its file name as the asset name:

   ```sh
   python3 scripts/upside_manifest.py my-app-1.2.0.apk \
       --abi-apks my-app-1.2.0-arm64-v8a.apk my-app-1.2.0-armeabi-v7a.apk \
       --changelog-file notes.md -o update.json
   ```

3. Upload all of these APKs and `update.json` to the release.

Upside downloads the universal APK when the release has no APK for the phone's preferred processor type, or when that
APK is missing or fails verification. Installed copies with Upside 0.3.0 or older always download the universal APK, so
keep it on every release.

## Release manifest (`update.json`)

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

| Field | Meaning |
| --- | --- |
| `schema` | Format version; clients reject versions they do not know |
| `applicationId`, `versionCode`, `versionName`, `minSdk` | From the APK; clients offer the release only when `versionCode` is higher than the installed one and the device runs at least `minSdk` |
| `apk.name`, `apk.size`, `apk.sha256` | The universal APK's asset name on the release, its size in bytes and its SHA-256 (lowercase hex) |
| `apksByAbi` | Optional: APKs for one processor type each, by Android ABI name, with the same fields as `apk` |
| `signerSha256` | SHA-256 of the signing certificate (lowercase hex; colons are accepted) |
| `changelog` | Release notes in Markdown; the dialogs show them as plain text |

## Check modes

The user picks one in the settings; the default is set by `UpsideConfig.defaultCheckMode`.

| Mode | Behaviour |
| --- | --- |
| Automatically, once a day | One daily WorkManager job that needs a network, with backoff retries |
| When opening the app | A check when the app comes to the foreground, at most every 12 hours |
| Only when I tap "Check now" | No automatic checks |

## Development

Requirements: JDK 17 and the Android SDK with platform 36. Android Studio opens the project
directly; in VS Code, use a Kotlin language server extension.

| Action | Command | What it does |
| --- | --- | --- |
| Build | `./gradlew assembleRelease` | Builds the three AARs |
| Test | `./gradlew test` | Runs the JVM and Robolectric tests, including a local fake GitHub |
| Run in an app | `./gradlew publishToMavenLocal` | Publishes the current code as version `version` from `gradle.properties` to `~/.m2`; apps that list `mavenLocal()` for the group use it |
| Release | `scripts/release.sh [minor\|patch\|major]` | Bumps the version, tests, commits, tags, pushes and creates the GitHub release; JitPack then builds the tag |

### Trying it on an emulator

The `sample` app and `tools/fake_github.py` run the whole flow locally: sign-in through a Custom
Tab, check, download, verification, the install permission and the install itself.

1. Build the installed version and the update:
   `./gradlew :sample:assembleDebug -Psample.versionCode=2`, copy the APKs in
   `sample/build/outputs/apk/debug` to `build/e2e`, then build again without the property and
   install the new `sample-universal-debug.apk` with `adb install`.
2. Serve the update: `tools/fake_github.py build/e2e/sample-universal-debug.apk`. The emulator
   reaches it at `http://10.0.2.2:8765`, the address the sample app uses. To also offer the APKs for
   single processor types, add `--abi-apks build/e2e/sample-{arm64-v8a,armeabi-v7a,x86,x86_64}-debug.apk`.
   The server prints the name of each file it sends.
3. Open the sample, sign in ("Authorize" on the fake page), and tap "Check now", then "Install".

To use a phone over USB, add `-Psample.githubUrl=http://127.0.0.1:8765` to both builds and run
`adb reverse tcp:8765 tcp:8765`.

To try a public app, add `-Psample.public=true` to both builds and `--public` to
`tools/fake_github.py`. The sample then has no sign-in.

On emulator images with Google Play, Play Protect asks to scan the unknown app before each
install; "More details" → "Install without scanning" continues.

`scripts/release.sh` prefills the release notes with the commit subjects since the last release
and opens them in `$EDITOR`. It asks for a final confirmation before pushing. `--yes` skips the
editor and the confirmation (also when `CI` is set), `-m <notes>` replaces the notes, and
`--resume` finishes an interrupted push or GitHub release without bumping or rebuilding.

The library builds with AGP 8.9 and Kotlin 2.1 so that apps on those versions can use it. Newer
apps use it unchanged.
