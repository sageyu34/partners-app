# Partners for Android

A very light native shell (plain Java, **no libraries**) around one link: `https://tinyurl.com/Partnersonline`.

| | |
|---|---|
| Screenshots / screen recording | Blocked (`FLAG_SECURE`): they come out black and the recent-apps thumbnail is blank. |
| Share a result | The win screen's **Share** button saves a picture to *Pictures/Partners* in your gallery. |
| Notifications | "Your turn", "New deal", "Game over", "Marble sent home" while the app is in the background. |
| Haptics | Your phone vibrates when you or your partner lose a marble. |
| Voice chat | The microphone permission is asked only when you tap the mic in a room; it keeps working with the screen off. |
| Google sign-in | Done natively with Credential Manager (Google refuses its page inside a WebView); the ID token goes to the page. Needs an Android OAuth client for `online.partners.app` + your signing key's SHA-1 in Google Cloud Console. |
| Updates | The app updates itself from your site (see below). A release published with `--mandatory` also locks older app versions out (the app reports `PartnersBuild/<versionCode>`). |
| Stays on the site | Only the short link and the site it redirects to open inside the app; other links open your browser. |
| Offline | A small "Try again" page instead of a browser error. |

## Why not Bubblewrap / a Trusted Web Activity?

A TWA is a Chrome tab in an app costume: it can't block screenshots, can't show turn alerts without a web-push
server, and needs Digital Asset Links on the site's own domain (a `tinyurl.com` link can't be verified).

## Build it

**Without Android Studio:** push this folder to a GitHub repo, add the signing secrets below, then
*Actions → Build APK → Run workflow* (give it a `versionCode` and `versionName`). Download the artifact and install it.

**With Android Studio:** open this folder and *Build → Build APK(s)*, or `gradle assembleRelease`
(`VERSION_CODE=2 VERSION_NAME=1.0.1 gradle assembleRelease`).

## Signing: do this once, and never change it

Updates only install over an existing app if every release is signed with the **same key**. Make one:

```
keytool -genkeypair -v -keystore partners.jks -keyalg RSA -keysize 2048 -validity 10000 -alias partners
base64 -w0 partners.jks      # copy the output
```

Add four GitHub repository secrets: `KEYSTORE_BASE64` (that output), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (`partners`),
`KEY_PASSWORD`. **Keep `partners.jks` safe**: if it is lost, nobody can update without uninstalling.

## Installing and updating (no store, no file to find)

The app comes from your game site (Cloudflare). The build ships with the site but is never reachable by its file path.

* **`https://<your site>/install`** – on an Android phone this starts the download the moment it is tapped (a desktop visitor
  only sees "open this on your Android phone"). Make a short link to it if you like. Android then shows its own
  "Open → Install" prompts and asks once to allow installs from your browser. No website or app can skip that confirmation.
* **`https://<your site>/api/app/latest`** – the update manifest. The installed app reads it **every time it is opened**
  (and again when it comes back after ten minutes). If a higher `versionCode` is listed, the APK downloads quietly (from your
  own site, over https, only if its SHA-256 matches), then a dialog offers **Install update**. After updating, a one-time
  **What's new** dialog shows the release notes.

**To publish a build** (from the web project):

1. Build it: *Actions → Build APK → Run workflow* here (give a `versionCode` higher than the last and a `versionName`), and
   download the `partners-apk-…` artifact.
2. `node scripts/release-android.mjs path/to/app-release.apk 2 1.0.1 "Voice chat" "Faster bots"` (copies it into `public/app/`
   and writes the manifest with its SHA-256).
3. `npm run deploy`.

Every release needs a higher `versionCode` than the last and the **same signing key** (see above).

## Settings you may want to change (`app/build.gradle.kts`)

* `START_URL` – the link the app opens.
* `siteHost` – the real host the short link redirects to, so room invite links open in the app.

## How the alerts work (and their limit)

While you are seated in a running game the app shows a quiet "Game in progress" notification (a foreground service),
which stops Android from freezing the page, so the page keeps checking the room and raises the alert the moment it is
your turn. If the app is fully closed there is no alert; true "app closed" push needs Firebase Cloud Messaging plus a
small sender on the server.

## What it can't do

`FLAG_SECURE` stops the phone from capturing the screen; it can't stop someone photographing it. The artwork in the app
(icons, board, cards) belongs to Game Inventors: keep it among friends and don't publish it to a store.
