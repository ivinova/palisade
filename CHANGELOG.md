# Changelog

What changed in each Palisade release, newest first. Add a line under **Unreleased** with every change;
to release, rename it to the new version (matching `versionName` in `app/build.gradle.kts`). The release
workflow copies that version's section into the GitHub release notes.

## [1.4.0] - 2026-12-20

- Fixed a crash when pressing OK in a website's confirm or prompt dialog.
- Palisade can save your passwords: after you sign in it offers to save the login, and fills it in next time.
  They stay on this phone, encrypted with a key kept in Android's secure storage. See, copy or delete them under
  Settings → Saved passwords, which asks for your screen lock first. Private tabs never save logins.
- Reopen closed tabs: Undo right after closing a tab, or ⋮ → Reopen closed tab for the last 20. Private tabs
  aren't remembered.
- File uploads work again: files picked from the phone now reach the page instead of coming up empty.
- Long-press → Download link / Download image now goes through Palisade itself. It works for files behind a
  login, plain http:// links and private tabs, and a failed download no longer shows as done.

## [1.3.0] - 2026-12-10

- Private mode redesigned: private tabs keep their history and logins instead of wiping them. Both stay in
  private tabs, behind the lock, and normal tabs never see them.
- Clear history from the last hour, the last 7 days or all time. For private data, all time also signs you out
  of private sites. Find it under History → ⋮ or Settings → Private tabs.
- Add-ons now also run in private tabs.

## [1.2.1] - 2026-12-10

- Location is asked per site like camera and microphone (Allow / This time / Block). Remembered choices are
  listed under Settings → Site permissions.
- Only one player at a time: starting a video pauses Spotify and other apps, and Palisade pauses when they
  start. A call or navigation prompt pauses playback and resumes it afterwards.
- Playback pauses when headphones are unplugged or Bluetooth disconnects.
- New setting under YouTube: hide community posts (works with or without Unhook).
- Updated Kotlin, Gradle, AndroidX and Material.

## [1.2.0] - 2026-12-06

- Add-ons: install your own from addons.mozilla.org. Palisade shows what an add-on can do and asks first.
  Settings → Add-ons lists them.
- Camera and microphone, asked per site: Allow / This time / Block, remembered per site.
- Pull-to-refresh leaves inner scrolling boxes, maps and sliders alone.
- Links from other apps only open web addresses; a page can only open another app from a tap.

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
