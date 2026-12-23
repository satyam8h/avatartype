#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Checks a new APK on a running emulator (root allowed, 1080x2400), the way the owner gets it:
#   1. installs over the previous dev build and keeps a pinned clip
#   2. the keyboard opens, types and suggests words without crashing
#   3. a clip saved by an older database version survives the upgrade
#   4. a database from a newer build is kept aside instead of deleted
# Usage: run.sh OLD_APK NEW_APK OUT_DIR
set -uo pipefail
OLD=$1; NEW=$2; OUT=$3; mkdir -p "$OUT"
PKG=com.avatartype.keyboard.debug
IME=$PKG/dev.patrickgold.florisboard.FlorisImeService
DB=/data/data/$PKG/databases/clipboard_history
KEPT=/data/data/$PKG/no_backup/kept-databases
HERE="$(cd "$(dirname "$0")" && pwd)"
failures=0
ok()   { echo "PASS $*"; }
fail() { echo "FAIL $*"; echo "::error::Smoke test: $*"; failures=$((failures + 1)); }
sh_()  { adb shell "$@" | tr -d '\r'; }
sql()  { sh_ "sqlite3 $1 \"$2\""; }
shot() { adb exec-out screencap -p > "$OUT/$1.png"; }
own()  { sh_ "chown \$(stat -c %u:%g /data/data/$PKG) $DB*; restorecon $DB*"; }

no_crash() {
    adb logcat -d > "$OUT/logcat-$1.txt"
    if grep -A25 "FATAL EXCEPTION\|ANR in $PKG\|Fatal signal" "$OUT/logcat-$1.txt" | grep -q "$PKG\|florisboard"; then
        grep -A40 "FATAL EXCEPTION\|ANR in $PKG\|Fatal signal" "$OUT/logcat-$1.txt" | head -80
        fail "$1: the app crashed"
    elif [ -z "$(sh_ pidof $PKG)" ]; then
        fail "$1: the keyboard is not running"
    else
        ok "$1: no crash"
    fi
}

open_keyboard() {
    sh_ am force-stop com.android.settings > /dev/null
    sh_ am force-stop com.google.android.settings.intelligence > /dev/null
    sh_ ime enable $IME > /dev/null; sh_ ime set $IME
    sh_ am start -a android.settings.APP_SEARCH_SETTINGS > /dev/null
    sleep 8
}

field_text() {
    sh_ uiautomator dump /sdcard/ui.xml > /dev/null
    sh_ cat /sdcard/ui.xml | grep -o '<node[^>]*class="android.widget.EditText"[^>]*>' | head -1 | sed 's/.* text="\([^"]*\)".*/\1/'
}

# Frame timing while typing the same 40 letters. Emulator numbers: only good for comparing builds.
measure() {
    sh_ dumpsys gfxinfo $PKG reset > /dev/null
    python3 "$HERE/keys.py" "thequickbrownfoxjumpsoverthelazydogagain" | adb shell > /dev/null
    sleep 2
    echo "--- frame timing: $1"
    sh_ dumpsys gfxinfo $PKG | grep -E "Total frames|Janky frames:|50th percentile|90th percentile|95th percentile|99th percentile" | grep -v gpu | head -6
}

adb root > /dev/null; adb wait-for-device; sleep 3
sh_ wm size; sh_ wm density
sh_ settings put global window_animation_scale 0 > /dev/null

echo "== Previous build"
adb install "$OLD" | tail -1
open_keyboard; shot old-keyboard
for _ in 1 2; do measure "previous build"; done
sh_ am force-stop $PKG
sql $DB "PRAGMA user_version;"
sql $DB "INSERT INTO clipboard_history(type,text,creationTimestampMs,isPinned,mimeTypes) VALUES(1,'keep me',1766000000000,1,'text/plain');"
own

echo "== New build over it"
adb logcat -c
result=$(adb install -r "$NEW" | tail -1)
[ "$result" = Success ] && ok "installs over the previous build" || fail "install over the previous build: $result"
sh_ dumpsys package $PKG | grep -m1 "pkgFlags\|flags=" 
open_keyboard; shot new-keyboard
python3 "$HERE/keys.py" "teh" | adb shell > /dev/null; sleep 2; shot new-typed
text=$(field_text); [ "${text,,}" = teh ] && ok "typing works" || fail "typed teh, field has '$text'"
python3 "$HERE/keys.py" "%1" | adb shell > /dev/null; sleep 2; shot new-suggestion
text=$(field_text); [[ "${text,,}" =~ ^the\ ?$ ]] && ok "suggestion the works" || fail "tapped suggestion, field has '$text'"
for _ in 1 2; do measure "new build"; done
sh_ cmd package compile -m speed-profile -f $PKG
sh_ dumpsys package dexopt | grep -A4 "\[$PKG\]" | head -6
open_keyboard
for _ in 1 2; do measure "new build, profile compiled"; done
[ "$(sql $DB "SELECT count(*) FROM clipboard_history WHERE text='keep me' AND isPinned=1;")" = 1 ] \
    && ok "pinned clip survived the update" || fail "pinned clip lost in the update"
no_crash "update"

echo "== Settings screen"
sh_ am start -n $PKG/dev.patrickgold.florisboard.SettingsLauncherAlias > /dev/null; sleep 6; shot new-settings
no_crash "settings"

echo "== Clip from database version 3"
sh_ am force-stop $PKG; sh_ "rm -f $DB*"
python3 "$HERE/old_db.py" 3 | adb shell "sqlite3 $DB"
own; adb logcat -c; open_keyboard; sleep 3
[ "$(sql $DB "SELECT count(*) FROM clipboard_history WHERE text='from v3' AND isPinned=1 AND is_sensitive=0;")" = 1 ] \
    && ok "clip from version 3 upgraded" || fail "clip from version 3 lost"
no_crash "version 3"

echo "== Database from a newer build"
sh_ am force-stop $PKG; sql $DB "PRAGMA user_version=99;"; own
adb logcat -c; open_keyboard; sleep 3
kept=$(sh_ "ls -d $KEPT/clipboard_history-v99-*" | head -1)
[ -n "$kept" ] && [ "$(sql "$kept/clipboard_history" "SELECT count(*) FROM clipboard_history WHERE text='from v3';")" = 1 ] \
    && ok "newer database kept aside with its clips" || fail "newer database was not kept ($kept)"
no_crash "newer database"

echo "== Damaged database"
sh_ am force-stop $PKG; sh_ "rm -f $DB-*; echo not-a-database-at-all-0123456789 > $DB"; own
adb logcat -c; open_keyboard; sleep 3
[ -n "$(sh_ "ls -d $KEPT/clipboard_history-damaged-*")" ] && ok "damaged database kept aside" || fail "damaged database was not kept"
no_crash "damaged database"

echo "== $failures failure(s)"
[ "$failures" = 0 ]
