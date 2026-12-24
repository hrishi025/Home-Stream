<div align="center">
  <img src="docs/assets/homestream-logo.svg" alt="HomeStream house, play and Wi-Fi logo" width="112">
  <h1>HomeStream</h1>
  <p><strong>Your media. Your Wi-Fi. Your big screen.</strong><br>
    A small, lightweight DLNA media server for Android.</p>
  <p>
    <a href="https://github.com/hrishi025/Home-Stream/actions/workflows/android.yml">
      <img src="https://github.com/hrishi025/Home-Stream/actions/workflows/android.yml/badge.svg?branch=main" alt="Android build">
    </a>
    <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 8.0 and newer">
    <img src="https://img.shields.io/badge/Java-17-ED8B00?logo=openjdk&logoColor=white" alt="Java 17">
    <img src="https://img.shields.io/badge/UPnP-DLNA-315A8A" alt="UPnP and DLNA">
    <a href="https://github.com/hrishi025/Home-Stream/stargazers">
      <img src="https://img.shields.io/github/stars/hrishi025/Home-Stream?style=social" alt="GitHub stars">
    </a>
  </p>
  <p>
    <a href="https://github.com/hrishi025/Home-Stream/releases">
      <img src="https://img.shields.io/badge/Download-HomeStream%20APKs-23345A?style=for-the-badge&logo=android&logoColor=white" alt="Download HomeStream APKs">
    </a>
    <a href="https://buymeacoffee.com/hrishi025">
      <img src="https://img.shields.io/badge/Buy%20Me%20a%20Coffee-Support%20HomeStream-FFDD00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=black" alt="Buy me a coffee">
    </a>
  </p>
</div>

<p align="center">
  <a href="#app-preview">Preview</a> |
  <a href="#features">Features</a> |
  <a href="#download-and-install">Download</a> |
  <a href="#build-from-source">Build</a> |
  <a href="#privacy-and-network">Privacy</a> |
  <a href="#support">Support</a>
</p>

HomeStream turns an Android phone into a local media server. Choose the folders
you want to share, tap **Go live**, then browse to
**VLC > Browse > Local network > UPnP** on your TV.

No account, desktop server, or media-library scan is required to start
streaming. HomeStream shares only the folders you select.

<a id="app-preview"></a>
## App preview

<p align="center">
  <img src="docs/screenshots/home.png" alt="HomeStream home screen" width="30%">
  <img src="docs/screenshots/activity.png" alt="HomeStream activity and session screen" width="30%">
  <img src="docs/screenshots/settings.png" alt="HomeStream settings screen" width="30%">
</p>

<a id="features"></a>
## Features

- **One-tap streaming:** Start or stop the server from the Home screen.
- **Folder-first library:** Grant access with Android's system folder picker;
  use quick-add shortcuts for Movies, Music, Downloads, Camera and Pictures.
- **TV discovery:** Advertises a UPnP/DLNA MediaServer on the local network.
- **Direct streaming:** Serves selected media over HTTP with byte-range support
  for seeking.
- **Session activity:** See the live timer, data streamed, play count, recent
  clients and the last or currently playing title.
- **Auto-stop:** Set a 30-minute, 1-hour, 2-hour or 4-hour session limit.
- **Background playback:** Runs as an Android foreground service with a
  persistent notification, timer and Stop action.
- **Custom TV name:** Choose the name VLC and other DLNA browsers display.
- **Adaptive icon:** HomeStream advertises its own device artwork to compatible
  players.

## Download and install

Open [Releases](https://github.com/hrishi025/Home-Stream/releases) to download a
production build. Every push and pull request also runs the Android checks and
uploads development APKs as a workflow artifact:

1. Open **Actions > Android** and choose a successful run.
2. Download the **HomeStream-dev-apks** artifact.
3. Extract and install `HomeStream-debug.apk` for an easy-to-install build.

To publish a production release, increment both `versionName` and `versionCode`
in `app/build.gradle` (use `x.y.z` for `versionName`), then push the change to
`main`. The workflow creates the version tag (for example, `v1.0.2`) and GitHub
Release automatically; no manual tag or release creation is needed. It
verifies that `versionCode` is greater than the most recent versioned tag. Pull
requests, manually dispatched runs, and pushes for an already-published version
remain development builds only. Pushing a matching `v*` tag is also supported
for manual release workflows.

Without production signing secrets, CI signs the release APK with its debug
key and publishes it as an installable preview pre-release. This is suitable for
fresh installs and testing, but the debug signing identity is not a stable
production key, so updating between preview releases may require uninstalling
the previous preview. To publish a signed production release with reliable
in-place upgrades, configure the HDWorks organization secrets (or repository
secrets if not using an org):

| Secret | Value |
| --- | --- |
| `HDWORKS_KEYSTORE_BASE64` | Base64-encoded signing keystore |
| `HDWORKS_KEYSTORE_PASSWORD` | Keystore password |
| `HDWORKS_KEY_ALIAS` | Signing key alias (e.g., `hdworks`) |
| `HDWORKS_KEY_PASSWORD` | Signing key password |

After signing secrets are configured, the automatic versioned release is
signed and published as a standard GitHub Release. Development artifacts
continue to include both debug and release APKs for 30 days. Keep the keystore
and passwords private; never commit them.

## Google Play Store publishing

To publish to Google Play Store, the workflow can automatically upload the
Android App Bundle (AAB) to Play Console when a versioned release is created.

**Important:** Play Store requires a production signing key. Debug signing is not
allowed. Configure the four signing secrets listed above before enabling Play
Store publishing.

### Play Console API setup

1. Go to [Google Play Console](https://play.google.com/console) and open your app.
2. Navigate to **Settings > API access**.
3. Create a new service account or link an existing Google Cloud project.
4. Grant the service account the **Release Manager** role.
5. Create a service account key in Google Cloud Console and download the JSON
   credentials file.
6. Add the JSON credentials as a GitHub Actions secret:
   - Secret name: `HDWORKS_PLAY_SERVICE_ACCOUNT_JSON` (shared across all HDWorks apps)
   - Value: the full contents of the JSON file

### Release tracks

By default, the workflow publishes to the **internal testing** track. To change
the track (alpha, beta, or production), edit `app/build.gradle`:

```gradle
play {
    serviceAccountCredentials.set(file(System.getenv("PLAY_SERVICE_ACCOUNT_JSON") ?: "play-service-account.json"))
    track.set("internal")  // Change to "alpha", "beta", or "production"
    defaultToAppBundles.set(true)
}
```

### Required Play Console metadata

Before publishing, complete these in Play Console (cannot be automated):
- App listing: title, description, screenshots, icon
- Privacy policy URL (hosted externally)
- Content rating questionnaire
- Target audience and age groups
- Pricing and distribution settings

Once the service account secret is configured, each versioned release push to
`main` will build and upload the AAB to the configured Play Console track.

## Build from source

### Requirements

- JDK 17
- Android SDK Platform 36

Build, lint and run the available unit tests:

```shell
# Windows
gradlew.bat lintDebug testDebugUnitTest assembleDebug assembleRelease

# macOS / Linux
./gradlew lintDebug testDebugUnitTest assembleDebug assembleRelease
```

Debug APK output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

Release output:

```text
app/build/outputs/apk/release/app-release.apk
```

## Privacy and network

- HomeStream has no account, analytics SDK or HomeStream-operated cloud
  service. The media server is reachable by devices on the same local network
  while it is running.
- Any device on that network can browse the folders you selected. Stop the
  server when you no longer want them shared.
- Keep the phone and TV on the same Wi-Fi. Guest Wi-Fi or client isolation can
  block device discovery.
- Allow unrestricted battery use if Android pauses long-running playback in
  the background.
- Some TV and VLC versions ignore UPnP device artwork and may show a generic
  icon even when the advertised HomeStream icon is available.

<a id="support"></a>
## Support

If HomeStream is useful, a ⭐ or a coffee helps support its development:

<p>
  <a href="https://github.com/hrishi025/Home-Stream/stargazers">
    <img src="https://img.shields.io/badge/Star%20HomeStream-181717?style=for-the-badge&logo=github&logoColor=white" alt="Star HomeStream on GitHub">
  </a>
  <a href="https://buymeacoffee.com/hrishi025">
    <img src="https://img.shields.io/badge/Buy%20Me%20a%20Coffee-Support%20HomeStream-FFDD00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=black" alt="Buy me a coffee">
  </a>
</p>

Found a bug or have an idea? [Open an issue](https://github.com/hrishi025/Home-Stream/issues).

The UI font is Manrope, licensed under the SIL Open Font License 1.1. See
[`Manrope-OFL.txt`](app/src/main/assets/fonts/Manrope-OFL.txt).
