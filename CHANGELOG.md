# Changelog

What changed in each Palisade release, newest first. Add a line under **Unreleased** with every change;
to release, rename it to the new version (matching `versionName` in `app/build.gradle.kts`). The release
workflow copies that version's section into the GitHub release notes.

## [1.1.3] - 2026-12-10

- Sites can use the camera, microphone and location after you allow them. Remembered location choices can be
  undone in Settings → Privacy → Site permissions.
- Only one player at a time: starting a video pauses Spotify and other apps, and Palisade pauses when they
  start. A call or navigation prompt pauses playback and resumes it afterwards.
- Playback pauses when headphones are unplugged or Bluetooth disconnects.
- New setting under YouTube: hide community posts (works with or without Unhook).
- Updated Kotlin, Gradle, AndroidX and Material.

## [1.1.2]

- Pull-to-refresh needs a longer, deliberate pull.

## [1.1.1]

- Private tabs stay until you exit Palisade.
- Site icons in address bar suggestions.

## [1.1.0]

- Password manager autofill, Custom Tabs and full tab restore.
- Search engine picker in the address bar.
- YouTube section in Settings with optional Unhook.
- Tab cards show a picture of the page and the site's icon; the tabs button shows the tab count.
- Address bar on top, buttons along the bottom.
- Always uses the newest GeckoView engine; bundled add-ons are pinned and checked.
- New stake-shield logo.
