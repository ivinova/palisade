<p align="center">
  <img src="docs/logo.svg" width="120" height="120" alt="Palisade logo">
</p>

<h1 align="center">Palisade</h1>

<p align="center">
  A private browser for Android, built on Firefox's engine, with uBlock Origin and SponsorBlock built in.
</p>

<p align="center">
  <a href="https://github.com/ivinova/palisade/releases/tag/latest">Download</a> ·
  <a href="#features">Features</a> ·
  <a href="#privacy">Privacy</a> ·
  <a href="#building">Building</a> ·
  <a href="#license">License</a>
</p>

---

Palisade blocks ads and trackers from the first launch, with nothing to set up. It uses
[GeckoView](https://mozilla.github.io/geckoview/), the engine inside Firefox for Android. It sends no telemetry
and no crash reports.

## Install

1. Open the **[latest release](https://github.com/ivinova/palisade/releases/tag/latest)** on your phone.
2. Download `palisade-arm64-v8a-release.apk`. It fits almost every phone from the last few years. On an older
   phone where it won't install, use `palisade-armeabi-v7a-release.apk`. `x86_64` is for emulators and Chromebooks.
3. Open the file and allow your browser to install unknown apps when Android asks.

Palisade checks for new builds once a day and installs them in place, keeping your tabs, bookmarks and settings.
You can turn this off, or check by hand, under **Settings → Updates**.

Requires Android 10 or newer.

## Features

**Blocking**
- **uBlock Origin**, on from the first launch and in private tabs too. Open its dashboard from the shield button
  for filter lists, your own filters and trusted sites. You can allow ads on one site from the menu.
- **SponsorBlock** skips sponsor segments, intros and self-promotion in YouTube videos. The segments are submitted by
  the community. Pick which types to skip under **Settings → SponsorBlock**.
- **Your own add-ons** from [addons.mozilla.org](https://addons.mozilla.org/android/): open an add-on's page and tap
  **Add to Firefox**. Palisade shows what the add-on will be able to do and asks before it installs. Open their
  settings or remove them under **Settings → Add-ons**.

**Private tabs**
- Private tabs are a separate world: their history and logins stay, but only private tabs see them, and normal
  tabs never share their cookies. Their toolbar is purple, so you always know which kind of tab you're in.
- **Private history** is only shown in private tabs, behind the lock.
- **Clear private data** from the last hour, the last 7 days or all time (History → ⋮, or Settings → Private tabs).
  All time also signs you out of every private site.
- **Lock private tabs** behind a password, with fingerprint or face unlock as an option. Choose how long until they
  lock again, from immediately to an hour. Only a salted PBKDF2 hash of the password is stored.
- **Private bookmarks**: bookmarks saved from a private tab only appear in private tabs.
- Optionally close private tabs as soon as you leave the app, and hide Palisade's preview in the app switcher
  (this also blocks screenshots).

**Browsing**
- Tabs, with a grid tab switcher. Swipe the address bar left or right to change tabs.
- Closed a tab by mistake? Tap **Undo**, or reopen it later from **⋮ → Reopen closed tab**.
- Your tabs reopen as you left them, back/forward history included. Private tabs are never saved. You can turn
  this off under **Settings → Tabs**.
- **Saved passwords**: Palisade offers to save a login after you sign in and fills it in next time. Passwords stay
  on the phone, encrypted with a key in Android's secure storage, and the list under **Settings → Saved passwords**
  asks for your screen lock. Private tabs never save logins.
- **Password managers** (Bitwarden, 1Password, Proton Pass and others) can fill in logins through Android's autofill.
  Not in private tabs unless you turn it on under **Settings → Private tabs**.
- A start page with your bookmarks as tiles.
- Search from the address bar with DuckDuckGo, Google, Brave Search, Startpage or Bing, plus suggestions from your
  bookmarks and history. While you type, tap another engine to search with it once, or long-press it to make
  it your default.
- Pull down to refresh, find in page, and a desktop-site toggle. Pull-to-refresh only starts where the page itself
  would go past its top, so scrolling boxes, maps and sliders keep their swipes.
- **Camera and microphone** are asked for per site: allow or block a site for good, or allow it just this once.
  Private tabs forget their answers when they close. See or reset sites under **Settings → Camera & microphone**.
- A page can't send you to another app on its own: links you tap open apps right away, anything else asks first.
- The address bar can sit at the top or the bottom, and the toolbar can hide while you scroll.
- History, bookmarks and downloads. Downloads are saved to the phone's Downloads folder.
- Long-press a link or image to open it in a new or private tab, copy, share or download it.
- Can be set as your default browser. Sharing a link to Palisade opens it.
- **Custom Tabs**: links from apps like Gmail open in a Palisade page on top of that app, in the app's colors.
  Close it to go straight back, or move it into a normal tab with **⋮ → Open in Palisade**.

**Video**
- Videos keep playing in the background, with media controls in the notification.
- Picture-in-picture: a fullscreen video moves into a small floating window when you leave the app.

## Privacy

What Palisade does:
- Doesn't register GeckoView's crash reporter or telemetry, so neither crash reports nor usage data are sent anywhere.
- Turns off Safe Browsing, which regularly contacts Google. uBlock Origin's malware lists cover it instead.
- Uses Enhanced Tracking Protection in strict mode, isolates third-party cookies, and sends the
  [Global Privacy Control](https://globalprivacycontrol.org/) signal.
- Never copies its data (history, bookmarks, cookies, password hash) to cloud backup or to another device.

What the app connects to:
- **The websites you visit.**
- **api.github.com**, once a day, to check this repo's releases for updates. You can turn this off under
  Settings → Updates.
- **uBlock Origin's filter list hosts**, to keep the lists up to date.
- **SponsorBlock's server**, when you watch a YouTube video, to fetch that video's segments. It's asked by a short
  hash prefix of the video ID, not the full ID.

## Building

You need JDK 17 or newer and the Android SDK (compile SDK 37).

```sh
./gradlew collectReleaseApks
```

The APKs are written to `dist/`. uBlock Origin and SponsorBlock are downloaded from addons.mozilla.org during the
build and bundled into the APK. Each is pinned to one release and checked against its SHA-256 (top of
`app/build.gradle.kts`), so a given commit always ships the same add-ons. GeckoView is not pinned: every build uses
Mozilla's newest GeckoView release, so engine security fixes reach Palisade with the next build
(`gradle/libs.versions.toml`). Google's FIDO library, which GeckoView would bring in for passkeys, is left out, so
Palisade contains no Google code.
Without a release key, release builds are signed with the debug key. That's fine for
trying a build, but such a build can't update a Palisade installed from the releases.

### Project layout

```
app/src/main/java/com/ivinova/palisade/   the browser
app/src/main/java/.../update/             in-app updater (GitHub releases)
app/src/main/assets/extensions/           built-in background-play extension
gradle/libs.versions.toml                 every library version
.github/workflows/                        build + publish on push, lint on pull requests
```

### Continuous integration

Every push builds on GitHub Actions. The version is set by hand in `app/build.gradle.kts` (`versionCode` and
`versionName`). To release, raise both and merge to `main`: CI publishes the build as a release tagged
`v<versionName>` and also to the **latest** release, which the in-app updater reads. Pushes to `main` that keep the
same version are built but not published. Other branches publish to the **preview** prerelease, which the updater
never offers. Pull requests also run Android lint.

## Contributing

Bug reports and pull requests are welcome. Please open an issue first for anything larger than a small fix, so we
can agree on the approach before you put time into it. Lint runs on every pull request.

## Credits

Palisade bundles or builds on:
- [GeckoView](https://mozilla.github.io/geckoview/) by Mozilla (MPL-2.0)
- [uBlock Origin](https://github.com/gorhill/uBlock) by Raymond Hill and contributors (GPL-3.0)
- [SponsorBlock](https://github.com/ajayyy/SponsorBlock) by Ajay Ramachandran and contributors (LGPL-3.0;
  segment data CC BY-NC-SA 4.0)

Palisade isn't affiliated with or endorsed by Mozilla or any of these projects.

## License

Palisade is free software under the [GNU General Public License v3.0](LICENSE). You may use, study, share and
change it. If you distribute a modified version, you must make its source available under the same license.
