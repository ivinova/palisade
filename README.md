# Palisade

A private Android browser. Firefox engine (GeckoView) with **uBlock Origin built in** and an optional **app lock**.

## Install
Repo → **Releases → "Palisade (latest build)"** → download `palisade-arm64-v8a-release.apk`
(or `palisade-universal-release.apk` if unsure) → open it and allow "Install unknown apps".
New builds install over the old one and keep your data. Palisade checks for updates itself
(Settings → Updates). While this repo is private, that needs a read-only GitHub token (Settings → GitHub access token).

## Features
- **uBlock Origin** bundled and on from the first launch (shield button 🛡 → its dashboard: filter lists, my filters, trusted sites). Works in private tabs too.
- **SponsorBlock** bundled and on: automatically skips sponsor segments, intros and self-promotion in YouTube videos (community-submitted). Settings → *SponsorBlock* to choose which segment types to skip.
- **App lock**: Settings → *Lock with password*. Then unlock with fingerprint/face (optional) or the password.
  Choose when it locks (immediately … after 1 hour), *Lock now* in the menu, and *Hide in recent apps* to blank the
  app-switcher preview and block screenshots. Only a salted PBKDF2 hash of the password is stored. Forgot it? Clear the app's data.
- **Search** from the address bar (DuckDuckGo, Google, Brave, Startpage or Bing) with suggestions from your bookmarks and history.
- **Bookmarks start page**: new tabs show your bookmarks. **Private bookmarks**: bookmarks added from a private tab only show up in private tabs (start page, Bookmarks, address-bar suggestions); long-press a bookmark to make it private or normal.
- **Tabs** and **private tabs** (purple bar; no history, cookies wiped when the private tabs close). Normal tabs are restored on restart.
- **History**, **bookmarks** (★ in the menu), **downloads** (saved to the phone's Downloads folder).
- Long-press links/images: open in (private) new tab, copy, share, download.
- Desktop site toggle, full-screen video, file uploads, page dialogs and dropdowns.
- Can be set as the default browser; Share → Palisade opens links.
- Hands videos to the separate VidGrab app for offline saving, if it's installed.

## Build
```
./gradlew collectReleaseApks
```
The APKs land in `dist/`. Needs JDK 17+ and the Android SDK. uBlock Origin and SponsorBlock are downloaded
from addons.mozilla.org during the build.

Every push builds on GitHub Actions (*Build APK*). Pushes to `main` publish to the **latest** release, which the
in-app updater reads; other branches publish to the **preview** prerelease. The version number is the workflow
run number, so every build counts as newer.

## Signing
Release builds are signed with a key that is **not** in this repo. CI reads it from four repository secrets
(Settings → Secrets and variables → Actions):

| Secret | What it is |
|---|---|
| `PALISADE_KEYSTORE_BASE64` | the keystore file, base64-encoded |
| `PALISADE_KEYSTORE_PASSWORD` | keystore password |
| `PALISADE_KEY_ALIAS` | key alias |
| `PALISADE_KEY_PASSWORD` | key password |

Without them CI still builds (with a throwaway debug key) but publishes nothing. Locally, set the same names as
environment variables, with `PALISADE_KEYSTORE` as the path to the keystore file. Keep a backup of the key: a
build signed with a different key can't update an installed Palisade.

## Layout
```
app/src/main/java/com/ivinova/palisade/   the browser
app/src/main/java/.../update/             in-app updater (GitHub releases)
app/src/main/assets/extensions/           built-in background-play extension
gradle/libs.versions.toml                 every library version
.github/workflows/                        build + publish, lint on pull requests
```
