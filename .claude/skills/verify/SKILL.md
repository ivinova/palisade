---
name: verify
description: Test a Palisade change on the Android emulator before pushing — build, install, and drive the app with adb (site permissions, audio focus, settings, YouTube add-ons). Use when asked to test, verify or "try it locally", or before opening a PR for a behaviour change.
---

# Verifying Palisade locally

Build and lint passing is not verification. Run the change in the app on the `Palisade_Test` emulator
(Android 34, x86_64) and check what the user would see.

## Setup (Git Bash, from the repo root)

```bash
./gradlew assembleDebug lintDebug -q          # must pass first
. tools/verify/lib.sh
boot; serve; install                           # emulator up, test pages on :8765, app installed
```

- If install fails with `INSTALL_FAILED_VERSION_DOWNGRADE`, the APK is stale: rebuild after any versionCode bump.
- `localhost:8765` (via `adb reverse`) counts as a secure origin, so camera/mic/location APIs work there.
- Read the screen with `ui` (text dump). Use `shot file.png` + Read only when layout matters.
- Use `-gpu host` (lib.sh does): with software graphics the emulator freezes or dies on YouTube. If `adb devices` is empty, kill leftover `qemu-system-*` processes, delete `~/.android/avd/Palisade_Test.avd/*.lock`, and re-run `boot`.

## Test pages (tools/verify/)

| Page | What it checks | Result shown on page |
|---|---|---|
| `permissions.html` | Camera / Microphone / Location buttons | `MEDIA OK video`, `MEDIA FAIL NotAllowedError`, `LOC OK`, `LOC FAIL n` |
| `audio.html` | Play button with a generated tone | `PLAYING` / `PAUSED` |
| `dialogs.html` | alert / confirm / prompt | `ALERT done`, `CONFIRM true`, `PROMPT abc` |
| `password.html` | A sign-in form for password saving | `FILLED <username> <password length>` |
| `downloads.html` | Plain, `download`-attribute, blob and data-URL downloads; single and multiple file upload | files in `/sdcard/Download/`; `UPLOAD OK <input> <count> name:size:bytesRead` |
| `login.html` | Pretend login (cookie + localStorage) for private/normal isolation | `COOKIE yes / STORAGE yes` or `no` |

Open one with `open_url http://localhost:8765/permissions.html`.

## Checks

**Site permissions:** tap a button and expect the dialog `Use your camera?` with Allow / This time / Block (`ui`).
- Allow should give `MEDIA OK`; Block should give `MEDIA FAIL NotAllowedError`.
- For location, Android's own dialog follows the first time (`tap_text "While using the app"`).
- A second Location tap must not ask again.
- Settings → Site permissions lists `localhost:8765` with `Location allowed`. Tapping it and confirming forgets it.
- The emulator has no GPS fix, so `LOC FAIL 3` (timeout) after Allow is expected. Check that Palisade
  registered with the location service: `adb shell dumpsys location | grep palisade`.

**Audio focus:** play `audio.html` in Palisade and expect `focus_owner` to show palisade.
- Open the same page in Chrome (`am start -n com.android.chrome/com.google.android.apps.chrome.Main -d <url>`)
  and press Play there. Palisade must then show `PAUSED`.
- Play in Palisade again: Chrome must show `PAUSED`.
- The headphone-unplug pause (`AUDIO_BECOMING_NOISY`) is a protected broadcast that adb can't send. Check it on a real phone.

**YouTube add-ons (hide community posts, Unhook fixes):** these need youtube.com.
- Open a channel's posts page (`https://m.youtube.com/@<channel>/posts`) and wait about 30 s.
- Take a screenshot with the setting off and one with it on, then compare.

**Private mode:** log in on `login.html` in a private tab (⋮ → New private tab, type the address, tap the
keyboard's Go key; `input keyevent ENTER` doesn't submit). A normal tab (`open_url`) must show `COOKIE no`.
After `am force-stop` a new private tab must still show `COOKIE yes`. History → ⋮ → Clear private data → All time
must turn it to `no`, leave normal logins alone, and History in a private tab lists only private pages.

**Downloads and uploads:** tap each download, then `adb shell ls /sdcard/Download/`. Long-press the plain file
link → `Download link` must save it too. For uploads, tap `Browse…` and pick a file (long-press to select
several in the second input). The page must show `UPLOAD OK` with each file's real size.

**Page dialogs:** OK in each of `dialogs.html`'s dialogs must update the page and must not crash Palisade
(`adb logcat -d | grep "FATAL EXCEPTION"`).

**Saved passwords:** in `password.html` type a made-up username and password and tap Sign in. Expect
`Save password for <user>?`. After Save, reload: the fields fill in by themselves (`FILLED <user> <length>`).
The database must not hold the password in plain text:
`adb exec-out run-as com.ivinova.palisade cat databases/logins.db` and search the output for it.
Settings → Saved passwords lists it; on a phone with a screen lock it asks for that first.

**Reopen closed tabs:** close a tab in the tab switcher and tap Undo (it comes back in the same place), then close
one, leave the switcher, and use ⋮ → Reopen closed tab.

## Report

Say what passed, what failed (with the `ui` output), and what couldn't be tested on the emulator.
