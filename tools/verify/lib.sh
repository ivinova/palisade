# Helpers for driving Palisade on the emulator. Source it: `. tools/verify/lib.sh`
export MSYS_NO_PATHCONV=1   # Git Bash would otherwise rewrite /sdcard paths
SDK="${ANDROID_SDK:-C:/Users/noahs/AppData/Local/Android/Sdk}"
A="$SDK/platform-tools/adb"
PKG=com.ivinova.palisade

boot() {   # start the Palisade_Test emulator (if needed) and wait for it
  "$A" get-state >/dev/null 2>&1 || (nohup "$SDK/emulator/emulator" -avd Palisade_Test -no-snapshot-save \
      -no-boot-anim -gpu host -memory 4096 >"${TEMP:-/tmp}/emu.log" 2>&1 &)
  "$A" wait-for-device
  until [ "$("$A" shell getprop sys.boot_completed | tr -d '\r')" = 1 ]; do sleep 3; done
  "$A" reverse tcp:8765 tcp:8765 >/dev/null
}
serve() { (cd "$(dirname "${BASH_SOURCE[0]}")" && nohup python -m http.server 8765 >/dev/null 2>&1 &); }
install() { "$A" install -r app/build/outputs/apk/debug/app-x86_64-debug.apk | tail -1; }
open_url() { "$A" shell am start -n $PKG/.BrowserActivity -a android.intent.action.VIEW -d "$1" >/dev/null; }
ui() {     # every visible text on screen, one line (cheaper than a screenshot)
  "$A" shell uiautomator dump /sdcard/u.xml >/dev/null
  "$A" shell cat /sdcard/u.xml | grep -o 'text="[^"]*"' | grep -v 'text=""' | tr '\n' ' '; echo
}
tap_text() {   # tap the element whose text is exactly $1
  "$A" shell uiautomator dump /sdcard/u.xml >/dev/null
  local b; b=$("$A" shell cat /sdcard/u.xml | tr '>' '\n' | grep "text=\"$1\"" | head -1 \
    | grep -o 'bounds="[^"]*"' | grep -o '[0-9]*' | tr '\n' ' ')
  set -- $b; [ -n "$1" ] || { echo "NOT FOUND"; return 1; }
  "$A" shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 ))
}
shot() { "$A" exec-out screencap -p > "$1"; }
focus_owner() { "$A" shell dumpsys audio | grep -A4 "Audio Focus stack" | grep -o "pack: [^ ]*"; }
