#!/usr/bin/env bash
# Copyright (C) 2026 The Avatartype authors. All rights reserved.
#
# Checks a new APK on a running emulator (root allowed, 1080x2400), the way the owner gets it:
#   1. installs over the previous dev build and keeps a pinned clip
#   2. the keyboard opens, types and suggests words without crashing
#   3. a clip saved by an older database version survives the upgrade
#   4. next words are suggested; a new word is learned, saved and can be removed again
#   5. clear mistakes are corrected on space, short forms and names are not, backspace takes a correction back
#   6. a database from a newer build is kept aside instead of deleted
#   7. words can be swiped, one after the other and after typed ones
#   8. a keyboard photo can be picked, adjusted, cancelled, adjusted again and removed without leaving copies
#   9. a clip of 500,000 characters is pasted complete into a field of another process
#   (after 7) Hindi script: words change on space, backspace takes it back, the switch turns it off again
#   (after Hindi script) voice typing: a voice pack can be measured, a recording becomes text (needs voice/, see android.yml)
#  10. clips can be searched with the letter keys and pasted from the suggestion bar
#  11. a clip can be named; typing the name or the snippets button inserts it
#   (after autocorrect) browser: words are suggested in Chrome's address bar and in a search box, addresses stay as typed
# Usage: run.sh OLD_APK NEW_APK OUT_DIR (ONLY=browser: only the browser part, with the old build as well; ONLY=bar: only long suggestions)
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
own()  { sh_ "chown \$(stat -c %u:%g /data/data/$PKG) $DB*; restorecon $DB*" > /dev/null 2>&1; }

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

# Waits up to 60 seconds for a command to print a match.
wait_for() {
    local pattern=$1; shift
    # No "grep -q": it stops reading at the match, and with pipefail the cut-off command would count as a failure.
    for _ in $(seq 30); do sh_ "$@" 2>&1 | grep "$pattern" > /dev/null && return 0; sleep 2; done
    fail "timed out waiting for: $*"; shot "timeout-$SECONDS"
    adb logcat -d -t 4000 | grep -i "$PKG\|DatabaseKeeper\|InputMethodManagerService\|SQLite\|AndroidRuntime" | tail -40
    return 1
}

# Android goes back to Gboard whenever our app is stopped.
use_our_keyboard() {
    sh_ ime enable $IME > /dev/null; sh_ ime set $IME > /dev/null
}

open_keyboard() {
    sh_ am force-stop com.google.android.settings.intelligence > /dev/null
    wait_for "$IME" ime list -a -s
    use_our_keyboard
    sh_ am start -a android.settings.APP_SEARCH_SETTINGS > /dev/null
    wait_for "mInputShown=true" dumpsys input_method
    sleep 8
}

ui() { sh_ uiautomator dump /sdcard/ui.xml > /dev/null; sh_ cat /sdcard/ui.xml; }
# Taps the middle of the first thing on the screen with this text.
tap_text() {
    local b; b=$(ui | grep -o "<node[^>]*text=\"$1\"[^>]*>" | head -1 | sed 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/')
    [ -n "$b" ] || { fail "no '$1' on the screen"; return 1; }
    set -- $b; sh_ input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)) > /dev/null
}

type_keys() { python3 "$HERE/keys.py" "$1" | adb shell > /dev/null; sleep 3; }

field_text() {
    sh_ uiautomator dump /sdcard/ui.xml > /dev/null
    sh_ cat /sdcard/ui.xml | grep -o '<node[^>]*class="android.widget.EditText"[^>]*>' | head -1 | sed 's/.* text="\([^"]*\)".*/\1/'
}

# Opens the clipboard panel in the paste check, whose enter key is green. Late in this long test the slow phone sometimes
# misses the first tap; taps.sh shows that the button itself reacts every time (32 of 32). A missed tap is reported.
open_clips() {
    local try
    for try in 1 2 3; do
        sh_ input tap 764 1620; sleep 4
        adb exec-out screencap -p > /tmp/clips.png
        python3 -c "
from PIL import Image
r, g, b = Image.open('/tmp/clips.png').convert('RGB').getpixel((1040, 2150))
raise SystemExit(1 if g > r + 40 and g > b + 40 else 0)" && return 0
        echo "NOTE tap $try on the clipboard button was missed"
    done
    fail "the clipboard panel doesn't open"
}

long_suggestion() {
    echo "== Long suggestion"
    # Has to be shown whole, in smaller letters; look at the picture.
    open_keyboard; type_keys "congratulation"; shot suggestion-long; type_keys "%1"
    text=$(field_text); [[ "${text,,}" =~ ^congratulations?\ ?$ ]] && ok "long suggestion: $text" || fail "long suggestion, field has '$text'"
    open_keyboard; type_keys "recommendatio"; shot suggestion-long-2
    open_keyboard; type_keys "wor"; shot suggestion-short
}

# Chrome's address bar and search boxes of web pages ask for no suggestions, see SearchFields.
CHROME=com.android.chrome
open_page() {
    sh_ am force-stop $CHROME; sleep 1; use_our_keyboard
    sh_ am start -a android.intent.action.VIEW -d http://localhost:8123/ -p $CHROME > /dev/null; sleep 12
}
# The text of the address bar, or of the search box in the page (the last field on the screen).
bar_text()  { ui | grep -o '<node[^>]*resource-id="com.android.chrome:id/url_bar"[^>]*>' | head -1 | sed 's/.* text="\([^"]*\)".*/\1/'; }
# Right after a page was opened the phone doesn't know its fields yet, so this asks again while there is nothing.
page_text() { local t; for _ in 1 2 3 4 5; do t=$(page_field); [ -n "$t" ] && break; sleep 2; done; echo "$t"; }
page_field() { ui | grep -o '<node[^>]*class="android.widget.EditText"[^>]*>' | grep -v url_bar | tail -1 | sed 's/.* text="\([^"]*\)".*/\1/'; }
tap_bar() {
    local b; for _ in 1 2 3 4 5 6; do ui | grep url_bar > /dev/null && break; sleep 5; done
    b=$(ui | grep -o '<node[^>]*resource-id="com.android.chrome:id/url_bar"[^>]*>' | head -1 | sed 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/')
    [ -n "$b" ] || { fail "no address bar on the screen"; return 1; }
    set -- $b; sh_ input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)) > /dev/null
    wait_for "mInputShown=true" dumpsys input_method; sleep 6
}
tap_box() { sh_ input tap 400 400; wait_for "mInputShown=true" dumpsys input_method; sleep 6; }
start_browser() {
    sh_ pm path $CHROME | grep package > /dev/null || { fail "no Chrome on this phone"; return 1; }
    sh_ am set-debug-app --persistent $CHROME
    # Or Chrome asks about notifications, on top of the page.
    sh_ pm grant $CHROME android.permission.POST_NOTIFICATIONS
    sh_ "echo 'chrome --disable-fre --no-default-browser-check --no-first-run' > /data/local/tmp/chrome-command-line; chmod 644 /data/local/tmp/chrome-command-line"
    (cd "$HERE/web" && exec python3 -m http.server 8123 --bind 127.0.0.1 > /dev/null 2>&1) & web_server=$!
    adb reverse tcp:8123 tcp:8123 > /dev/null
}
stop_browser() { kill "$web_server"; sh_ am force-stop $CHROME; sh_ am clear-debug-app; }
browser_test() {
    echo "== Browser"
    start_browser || return
    # Not "recieve": the autocorrect test has taught the keyboard to leave that alone.
    in_bar()  { local t; t=$(bar_text);  [ "$t" = "$1" ] && ok "address bar: $2" || fail "address bar: $2, it has '$t' instead of '$1'"; }
    # Chrome may have added a completion of its own behind what was typed.
    bar_starts() { local t; t=$(bar_text); [[ "$t" == "$1"* ]] && ok "address bar: $2 ('$t')" || fail "address bar: $2, it has '$t' instead of '$1...'"; }
    in_page() { local t; t=$(page_text); [ "$t" = "$1" ] && ok "search box: $2" || fail "search box: $2, it has '$t' instead of '$1'"; }
    open_page; tap_bar; shot browser-bar; type_keys "goverment"; shot browser-bar-typed
    type_keys "%1"; in_bar "government" "a suggestion can be picked"; shot browser-bar-picked
    type_keys "letter"; bar_starts "government letter" "the next word gets its space"
    open_page; tap_bar; type_keys "kya_kar_"; shot browser-bar-next; type_keys "%1"
    [[ "$(bar_text)" =~ ^kya\ kar\ (raha|rahe|rahi)(\ .*)?$ ]] && ok "address bar: next word" || fail "address bar: no next word, it has '$(bar_text)'"
    open_page; tap_bar; type_keys "goverment_"; in_bar "goverment " "nothing is corrected"
    open_page; tap_bar; type_keys "flipkart.co"; shot browser-bar-address; in_bar "flipkart.co" "an address stays as typed"
    # Chrome completes "localhost" by itself, because it was opened before. Typing and deleting must not mix that up.
    open_page; tap_bar; type_keys "local"; shot browser-bar-completed; echo "NOTE Chrome completes: '$(bar_text)'"
    type_keys "ity"; in_bar "locality" "typing over the completion of Chrome"
    # The first backspace only takes the completion away, as with every keyboard.
    open_page; tap_bar; type_keys "local<<"; in_bar "loca" "deleting after a completion"
    open_page; tap_bar; type_keys "loca"; type_keys "%1"; shot browser-bar-completed-picked
    type_keys "zq"; in_bar "local zq" "picking over a completion and typing on"
    open_page; tap_bar; type_keys "thequickbrownfoxjumpsoverthelazydog"; in_bar "thequickbrownfoxjumpsoverthelazydog" "no letter lost"
    open_page; tap_box; shot browser-box; type_keys "goverment"; shot browser-box-typed
    type_keys "%1"; in_page "government" "a suggestion can be picked"; shot browser-box-picked
    type_keys "letter_"; in_page "government letter " "the next word gets its space"
    open_page; tap_box; type_keys "lekin_goverment_flipkart.com"; shot browser-box-address; in_page "lekin goverment flipkart.com" "nothing is corrected"
    stop_browser; no_crash "browser"
}

# Pictures of the keyboard in different states, to compare builds. Ends with an empty field and lower case letters.
SHIFT="85 2050"; SYMBOLS="88 2198"; KEY_P="1026 1755"; BACKSPACE="990 2050"
looks() {
    shot "look-$1-letters"
    sh_ input tap $SHIFT; sleep 3; shot "look-$1-shift"; sh_ input tap $SHIFT; sleep 2
    sh_ input tap $SYMBOLS; sleep 3; shot "look-$1-symbols"
    # These keys have no long-press popup, so the bubble stays for as long as they are held.
    sh_ input motionevent DOWN 646 2050; sleep 2; shot "look-$1-bubble1"; sh_ input motionevent UP 646 2050; sleep 1
    sh_ input motionevent DOWN 54 1905; sleep 2; shot "look-$1-bubble2"; sh_ input motionevent UP 54 1905; sleep 1
    # The top corners on the second symbol page: the bubble must not be cut off at the edges or by the toolbar.
    sh_ input tap $SHIFT; sleep 3
    sh_ input motionevent DOWN 54 1755; sleep 2; shot "look-$1-bubble-topleft"; sh_ input motionevent UP 54 1755; sleep 1
    sh_ input motionevent DOWN 1026 1755; sleep 2; shot "look-$1-bubble-topright"; sh_ input motionevent UP 1026 1755; sleep 1
    sh_ input tap $SYMBOLS; sleep 3
    sh_ input motionevent DOWN $KEY_P; sleep 3; shot "look-$1-longpress"; sh_ input motionevent UP $KEY_P; sleep 2
    for _ in 1 2 3 4 5 6; do sh_ input tap $BACKSPACE; done; sleep 2
}

# Processor time in milliseconds (10 ms steps) used so far by the app's main thread and by the whole app.
cpu() {
    local pid; pid=$(sh_ pidof $PKG)
    sh_ "cat /proc/$pid/task/$pid/stat /proc/$pid/stat" | sed 's/.*) //' | awk '{ printf "%d ", ($12 + $13) * 10 }'
}

# Typing cost of 40 letters. The emulator draws without a graphics chip, so frame times say nothing
# here; processor time on the main thread is what the build type changes. Only compare builds.
measure() {
    local before after; before=$(cpu)
    type_keys "thequickbrownfoxjumpsoverthelazydogagain"
    after=$(cpu)
    echo "$before $after" | awk -v name="$1" '{ printf "TIMING %s: main thread %.1f ms per key, whole app %.1f ms per key\n", name, ($3-$1)/40, ($4-$2)/40 }'
}

python3 -c "import PIL" 2>/dev/null || python3 -m pip install --quiet --break-system-packages pillow
adb root > /dev/null; adb wait-for-device; sleep 3
sh_ wm size; sh_ wm density
# The emulator is slow, so its own apps freeze now and then. Their dialogs would cover the keyboard;
# crashes of our app are found in the log instead.
sh_ settings put global hide_error_dialogs 1 > /dev/null
sh_ settings put global window_animation_scale 0 > /dev/null
for app in googlequicksearchbox youtube apps.photos apps.maps gm apps.messaging apps.wellbeing; do
    sh_ pm disable-user --user 0 com.google.android.$app > /dev/null 2>&1
done
sleep 45

echo "== Previous build"
adb install "$OLD" | tail -1
if [ "${ONLY:-}" = bar ]; then
    adb install -r "$NEW" | tail -1; open_keyboard; long_suggestion; no_crash "suggestion bar"
    echo "== $failures failure(s)"; [ "$failures" = 0 ]; exit
fi
if [ "${ONLY:-}" = browser ]; then
    open_keyboard; start_browser; open_page; tap_bar; type_keys "recieve"; shot old-browser-bar; type_keys "%1"
    echo "NOTE previous build, suggestion tapped in the address bar: '$(bar_text)'"; stop_browser
    adb logcat -c; adb install -r "$NEW" | tail -1; open_keyboard
    browser_test
    echo "== $failures failure(s)"; [ "$failures" = 0 ]; exit
fi
open_keyboard; shot old-keyboard; looks old
type_keys "teh"; echo "previous build typed: $(field_text)"
for _ in 1 2 3; do measure "previous build"; done; shot old-typed
sh_ am force-stop $PKG
sql $DB "PRAGMA user_version;"
sql $DB "INSERT INTO clipboard_history(type,text,creationTimestampMs,isPinned,mimeTypes) VALUES(1,'keep me',1766000000000,1,'text/plain');"
own

echo "== New build over it"
adb logcat -c
result=$(adb install -r "$NEW" | tail -1)
[ "$result" = Success ] && ok "installs over the previous build" || fail "install over the previous build: $result"
open_keyboard; shot new-keyboard; looks new
text=$(field_text); echo "after pictures the field has: '$text'"
type_keys "recieve"; shot new-typed
text=$(field_text); [ "${text,,}" = recieve ] && ok "typing works" || fail "typed recieve, field has '$text'"
type_keys "%1"; shot new-suggestion
text=$(field_text); [[ "${text,,}" =~ ^receive\ ?$ ]] && ok "suggestion receive works" || fail "tapped suggestion, field has '$text'"
open_keyboard; type_keys "lekin"; shot new-hinglish; type_keys "%1"
text=$(field_text); [[ "${text,,}" =~ ^lekin\ ?$ ]] && ok "Hinglish word lekin stays lekin" || fail "tapped the first suggestion for lekin, field has '$text'"
open_keyboard
for _ in 1 2 3; do measure "new build"; done
typed=$(field_text); expected=$(printf 'thequickbrownfoxjumpsoverthelazydogagain%.0s' 1 2 3)
[[ "${typed,,}" == *"$expected" ]] && ok "no letter lost in 120" || fail "letters lost, field has '$typed'"
sh_ cmd package compile -m speed-profile -f $PKG
sh_ dumpsys package dexopt | grep -A4 "\[$PKG\]" | head -6
open_keyboard
for _ in 1 2 3; do measure "new build, profile compiled"; done
[ "$(sql $DB "SELECT count(*) FROM clipboard_history WHERE text='keep me' AND isPinned=1;")" = 1 ] \
    && ok "pinned clip survived the update" || fail "pinned clip lost in the update"
no_crash "update"

echo "== Next word and learning"
LEARNED=/data/data/$PKG/no_backup/learned/words.txt
open_keyboard; type_keys "kya_kar_"; shot next-word; type_keys "%1"; shot next-word-picked
text=$(field_text); [[ "${text,,}" =~ ^kya\ kar\ (raha|rahe|rahi)\ ?$ ]] && ok "next word: $text" || fail "no next word after kya kar, field has '$text'"
type_keys "%1"; text=$(field_text)
[[ "${text,,}" =~ ^kya\ kar\ rah[a-z]\ [a-z]+\ ?$ ]] && ok "second next word gets its space: $text" || fail "second next word, field has '$text'"
open_keyboard; type_keys "zorvex_zorvex_"; open_keyboard; sleep 6
[ -n "$(sh_ "grep zorvex $LEARNED")" ] && ok "new word learned and saved" || { fail "zorvex was not saved"; sh_ "ls -l ${LEARNED%/*}"; }
sh_ am force-stop $PKG; open_keyboard; type_keys "zorve"; shot learned-word; type_keys "%1"
text=$(field_text); [[ "${text,,}" =~ ^zorvex\ ?$ ]] && ok "new word is suggested after a restart" || fail "typed zorve, field has '$text'"
open_keyboard; type_keys "zorve"; sh_ input swipe 540 1630 540 1630 1500; sleep 1; shot learned-removed; sleep 6
[ -z "$(sh_ "grep -P '^[wp]\t.*zorvex' $LEARNED")" ] && ok "held suggestion is forgotten" || fail "zorvex is still in the file"
open_keyboard; type_keys "vrantiko"; shot typed-word; type_keys "%2"; shot typed-word-kept
text=$(field_text); [[ "${text,,}" =~ ^vrantiko\ ?$ ]] && ok "typed word can be picked" || fail "picked the typed word, field has '$text'"
sleep 4; [ -n "$(sh_ "grep -i vrantiko $LEARNED")" ] && ok "picked word is known at once" || fail "vrantiko was not saved"
# New suggestions while the finger is down: the word that was touched counts.
open_keyboard; type_keys "leki"; shot touch-before
adb shell "input motionevent DOWN 540 1630; input keyevent 67; input motionevent UP 540 1630"; sleep 3; shot touch-after
text=$(field_text); echo "after a tap while the words change: '$text'"
sh_ am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d ui://florisboard/settings/typing -p $PKG > /dev/null; sleep 8; shot settings-typing
no_crash "learning"

echo "== Autocorrect"
# The field at the bottom of the typing settings asks for corrections, the search field used above doesn't.
sh_ am force-stop $PKG; sleep 2
sh_ am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d ui://florisboard/settings/typing -p $PKG > /dev/null; sleep 10
use_our_keyboard
tap_text "Try out your setup"; wait_for "mInputShown=true" dumpsys input_method; sleep 8
expect() {
    local text; text=$(field_text)
    [[ "${text,,}" == *"$1" ]] && ok "autocorrect: $2" || fail "autocorrect: $2, field has '$text', not '...$1'"
}
type_keys "recieve"; shot autocorrect-before; type_keys "_"; shot autocorrect-after
expect "receive " "recieve is corrected on space"
type_keys "<"; expect "recieve " "backspace takes it back"
type_keys "<_"; expect "recieve " "a word that was taken back is left alone"
type_keys "documemt."; expect "document." "corrected before a full stop"
type_keys "_kya_kr_rha_h_"; expect "kya kr rha h " "short forms are left alone"
type_keys "vrantiko_"; expect "vrantiko " "unknown name is left alone"
type_keys "tomorow"; shot autocorrect-tomorow; type_keys "_"; text_after=$(field_text)
type_keys "ok"; type_keys "<<<"; expect "tomorrow" "backspace later only deletes"
if [[ "${text_after,,}" != *"tomorrow " ]]; then
    echo "field right after space: '$text_after'"
    adb logcat -d | grep -i "suggestion\|engine\|learned\|dictionar\|next.word\|exception" | grep -v "chatty" | tail -30
fi
# All keys at once, far quicker than suggestions arrive on this slow phone.
type_keys "_please_send_the_documemt_"; expect "please send the document " "fast typing"
type_keys "kal^raha_"; expect "kal raha " "a tap just above the space bar is a space"
[ "$(sh_ settings get secure default_input_method)" = "$IME" ] || fail "autocorrect was tested with another keyboard"
no_crash "autocorrect"

browser_test

long_suggestion

echo "== Swipe typing"
swipe() { python3 "$HERE/swipe.py" "$@" | adb shell > /dev/null; sleep 3; }
swiped() { local text; text=$(field_text); [ "$text" = "$1" ] && ok "$2" || fail "$2: the field has '$text' instead of '$1'"; }
# Not "morning": from o to r the finger passes u, so only the timing tells it from "mourning", and a test machine can stumble.
open_keyboard; swipe water; shot swipe-word
swiped "water" "a swiped word is typed"
sh_ input tap $SHIFT; sleep 1; swipe thanks
swiped "water Thanks" "the next one gets a space, and a capital after shift"
swipe friend hold; shot swipe-trail; sh_ input motionevent UP 324 1905; sleep 3
swiped "water Thanks friend" "a third one"
sh_ input tap $BACKSPACE; sleep 3
swiped "water Thanks " "backspace takes the whole swiped word back"
# From the keys alone "hello" and "help" are nearly the same, so the other one has to be in the bar.
swipe hello; first=$(field_text); type_keys "%2"; second=$(field_text); shot swipe-other-word
[[ "$first $second" =~ (hello.*help|help.*hello) ]] && ok "another word can be picked" || fail "picking another word: first '$first', then '$second'"
open_keyboard; swipe kaise; swipe hain; shot swipe-hinglish
swiped "kaise hain" "Hinglish words"
sh_ am force-stop $PKG; sleep 2
sh_ am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d ui://florisboard/settings/typing -p $PKG > /dev/null; sleep 10
use_our_keyboard; tap_text "Try out your setup"; wait_for "mInputShown=true" dumpsys input_method; sleep 8
# Not "recieve": the test above has taught the keyboard to leave that alone.
type_keys "tomorow"; swipe phone; shot swipe-after-typing; expect "tomorrow phone" "the typed word is corrected when the next one is swiped"
sh_ am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d ui://florisboard/settings/gestures -p $PKG > /dev/null; sleep 10; shot swipe-settings
ui | grep "Powered by FUTO Swipe" > /dev/null && ok "the credit is in the settings" || fail "no FUTO Swipe credit in the settings"
tap_text "Powered by FUTO Swipe"; sleep 5; shot swipe-license
ui | grep "FUTO Model Weights License" > /dev/null && ok "its license can be read" || fail "the license of the swipe model isn't shown"
adb logcat -d | grep -iE "swipe model|prepare swipe" | tail -3
no_crash "swipe typing"

echo "== Hindi script (stage 7B)"
open_typing() {
    sh_ am force-stop $PKG; sleep 2
    sh_ am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d ui://florisboard/settings/typing -p $PKG > /dev/null; sleep 10
}
hindi() { local text; text=$(field_text); [[ "$text" == *"$1" ]] && ok "Hindi script: $2" || fail "Hindi script: $2, field has '$text', not '...$1'"; }
open_typing; tap_text "Hindi script"; sleep 3; shot hindi-setting
use_our_keyboard; tap_text "Try out your setup"; wait_for "mInputShown=true" dumpsys input_method; sleep 8; shot hindi-keyboard
type_keys "namaste"; shot hindi-typed; hindi "namaste" "nothing changes while a word is typed"
type_keys "_"; hindi "नमस्ते " "namaste changes on space"
type_keys "<"; hindi "namaste " "backspace brings the letters back"
type_keys "mujhe_nahi_pata_"; shot hindi-sentence; hindi "मुझे नहीं पता " "a sentence"
type_keys "kal"; type_keys "%1"; hindi "कल" "a word can be picked"
type_keys "_kya_kar_rahe_ho."; hindi "क्या कर रहे हो." "changed before a full stop, also when typed fast"
type_keys "_abhi_ghar_ja_raha_hu_aur_kal_milte_hai_"; hindi "अभी घर जा रहा हूं और कल मिलते हैं " "ten words without a break"
swipe kaise; type_keys "_"; hindi "कैसे " "a swiped word changes too"
open_keyboard; type_keys "mausam_"; hindi "मौसम " "works in a search field"
[ -z "$(sh_ "grep -P '[\x{900}-\x{97F}]' $LEARNED")" ] && ok "Hindi words don't get into the English memory" || fail "Hindi words were learned as English ones"
open_typing; tap_text "Hindi script"; sleep 3
use_our_keyboard; tap_text "Try out your setup"; wait_for "mInputShown=true" dumpsys input_method; sleep 8
type_keys "kaise_"; [[ "$(field_text)" =~ [Kk]"aise " ]] && ok "Hindi script can be switched off" || fail "still Hindi after switching off: '$(field_text)'"
no_crash "Hindi script"

echo "== Voice typing (stage 7A)"
VOICE=/data/data/$PKG/no_backup/voice; MIC="1026 1620"
open_voice() {
    sh_ am force-stop $PKG; sleep 2
    sh_ am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d ui://florisboard/settings/voice -p $PKG > /dev/null; sleep 10
}
if aapt=$(ls "$ANDROID_HOME"/build-tools/*/aapt2 2>/dev/null | tail -1); [ -n "$aapt" ]; then
    permissions=$("$aapt" dump permissions "$NEW")
    [[ "$permissions" == *RECORD_AUDIO* && "$permissions" != *INTERNET* && "$permissions" != *NETWORK* ]] \
        && ok "the app may use the microphone but not the internet" || fail "permissions: $permissions"
fi
open_keyboard; sh_ input tap $MIC; sleep 8; shot voice-no-pack
ui | grep "Choose the file" > /dev/null && ok "without a voice pack the mic opens the setup" || fail "the mic without a voice pack doesn't open the setup"
if ls voice/*.gguf voice/*.raw > /dev/null 2>&1; then
    adb push voice/*.gguf /sdcard/Download/avatartype-voice.gguf > /dev/null
    sh_ "mkdir -p $VOICE; cp /sdcard/Download/avatartype-voice.gguf $VOICE/hindi.gguf; chown -R \$(stat -c %u:%g /data/data/$PKG) $VOICE; restorecon -R $VOICE"
    sh_ pm grant $PKG android.permission.RECORD_AUDIO
    open_voice; shot voice-setup; tap_text "Measure the speed"
    for _ in $(seq 20); do sleep 5; speed=$(ui | grep -o 'text="5 seconds of speech[^"]*"'); [ -n "$speed" ] && break; done
    shot voice-speed
    [ -n "$speed" ] && ok "the voice pack works: $speed" || fail "the voice pack can't be measured"
    echo "MEMORY with the voice pack: $(sh_ dumpsys meminfo $PKG | grep -m1 "TOTAL PSS")"
    adb push voice/*.raw $VOICE/test.raw > /dev/null
    sh_ "chown -R \$(stat -c %u:%g /data/data/$PKG) $VOICE; restorecon -R $VOICE"
    open_keyboard; sh_ input tap $MIC; sleep 4; shot voice-listening; sleep 4; shot voice-hearing
    # The recording is followed by silence, so the phrase ends by itself, and after 15 seconds the listening.
    for _ in $(seq 12); do sleep 5; heard=$(field_text); [[ "$heard" == *"$(cat voice/expected.txt)"* ]] && break; done
    shot voice-typed
    [[ "$heard" == *"$(cat voice/expected.txt)"* ]] && ok "speech becomes text: '$heard'" || fail "speech: the field has '$heard'"
    sleep 25; shot voice-ended
    type_keys "ok"; [[ "$(field_text)" == "$heard "*ok ]] && ok "typing goes on after the voice" || fail "after the voice the field has '$(field_text)'"
    sh_ input tap $MIC; sleep 9; type_keys "a"; shot voice-stopped
    echo "NOTE typed while listening: '$(field_text)'"
    sh_ "rm -rf $VOICE"; sh_ rm /sdcard/Download/avatartype-voice.gguf
else
    echo "NOTE no voice pack here, recognition isn't tested"
fi
no_crash "voice typing"

echo "== Settings screen"
sh_ am start -n $PKG/dev.patrickgold.florisboard.SettingsLauncherAlias > /dev/null; sleep 6; shot new-settings
no_crash "settings"

sh_ am force-stop $PKG; sleep 2
sh_ am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d ui://florisboard/settings/about/credits -p $PKG > /dev/null; sleep 8; shot credits
ui | grep "IndicConformer" > /dev/null && ok "the credits are shown" || fail "the credits aren't shown"

echo "== Backup to the Google account"
# Android's own test transport writes the backup into a file on the phone.
sh_ bmgr enable true > /dev/null
sh_ bmgr transport com.android.localtransport/.LocalTransport > /dev/null
sh_ settings put secure backup_local_transport_parameters is_encrypted=true,fake_encryption_flag=true > /dev/null
sh_ bmgr backupnow $PKG | tail -3
archive=$(sh_ "find /data /cache -path '*_full*' -name $PKG 2>/dev/null" | head -1)
if [ -n "$archive" ]; then
    names=$(sh_ "tar tf $archive")
    echo "$names" | head -20
    [[ "$names" == *jetpref_datastore* ]] && ok "settings are in the backup" || fail "settings are missing in the backup"
    echo "$names" | grep -iE "clip|learned|voice|photo|no_backup" > /dev/null && fail "private data is in the backup" || ok "no clips, learned words or photos in the backup"
else
    echo "NOTE the emulator made no backup, its contents aren't checked"
fi
# A backup stops the app, and Android then goes back to Gboard.
sleep 5; wait_for "$IME" ime list -a -s; use_our_keyboard

echo "== Typing Lab"
sh_ am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d ui://florisboard/devtools/typing-lab -p $PKG > /dev/null; sleep 8
tap_text "Start"; sleep 8; shot lab-recording
type_keys "helloworld"; shot lab-typed
tap_text "Stop and show results"; sleep 5; shot lab-results
lab=$(ui | grep -o ' text="[^"]*"' | sed 's/^ text="//; s/"$//' | grep -v '^$')
echo "$lab" | sed 's/^/LAB /'
after() { echo "$lab" | grep -A1 -x "$1" | tail -1; }
[ "$(after "Key presses")" = 10 ] && ok "Typing Lab counted 10 keys" || fail "Typing Lab counted '$(after "Key presses")' keys, not 10"
for row in "Touch to key shown" "Finger lifted to letter sent" "Finger lifted to suggestions" "Suggestion engine alone" "Time per frame"; do
    [[ "$(after "$row")" == *"ms typical"* ]] && ok "Typing Lab: $row" || fail "Typing Lab has no time for: $row"
done
no_crash "Typing Lab"

echo "== Typing check"
sh_ am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d ui://florisboard/devtools/typing-check -p $PKG > /dev/null; sleep 8; shot check-start
tap_text "Start check"; wait_for "mInputShown=true" dumpsys input_method; sleep 8
for i in $(seq 16); do type_keys "sorry_yaar_kal_"; [ "$i" = 1 ] && shot check-typing; tap_text "$([ "$i" = 16 ] && echo Finish || echo Next)"; sleep 2; done
sleep 4; shot check-result
ui | grep "words wrong" > /dev/null && ok "typing check shows a result" || fail "typing check has no result"
[ -n "$(sh_ "ls /data/data/$PKG/no_backup/learned/taps.txt")" ] && ok "tap habit saved" || fail "tap habit was not saved"
no_crash "typing check"

echo "== Swipe check"
sh_ am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d ui://florisboard/devtools/swipe-check -p $PKG > /dev/null; sleep 8
use_our_keyboard; tap_text "Start check"; wait_for "mInputShown=true" dumpsys input_method; sleep 8
for w in kal subah jaldi; do swipe $w; done; shot swipe-check
ui | grep 'text="4 of' > /dev/null && ok "each swipe brings the next word" || fail "swipe check didn't move on after three swipes"
tap_text "Again"; sleep 2; ui | grep 'text="3 of' > /dev/null && ok "a word can be swiped again" || fail "Again didn't go back"
swipe jaldi; tap_text "Stop"; sleep 4; shot swipe-check-result
ui | grep "3 words: right word first" > /dev/null && ok "swipe check shows a result" || fail "swipe check has no result"
no_crash "swipe check"

echo "== Keyboard photo"
PHOTOS=/data/data/$PKG/files/avatartype
photo_sum() { sh_ "md5sum $PHOTOS/keyboard_photo.jpg 2>/dev/null" | cut -d' ' -f1; }
open_theme() {
    sh_ am force-stop $PKG; sleep 2
    sh_ am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d ui://florisboard/settings/theme -p $PKG > /dev/null; sleep 10
}
# Taps a slider at a percentage of its length. The sliders are named after their label.
slide() {
    local b; b=$(ui | grep -o "<node[^>]*content-desc=\"$1\"[^>]*>" | head -1 | sed 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/')
    [ -n "$b" ] || { fail "no slider '$1'"; return 1; }
    local at=$2; set -- $b; sh_ input tap $(($1 + ($3 - $1) * at / 100)) $((($2 + $4) / 2)) > /dev/null; sleep 2
}
try_keyboard() { use_our_keyboard; tap_text "Try out your setup"; wait_for "mInputShown=true" dumpsys input_method; sleep 6; shot "$1"; }
pick_photo() {
    tap_text "$1"; sleep 10; shot photo-picker
    local b; b=$(ui | grep -o '<node[^>]*content-desc="Photo taken[^>]*>' | head -1 | sed 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/')
    [ -n "$b" ] || { fail "no photo in the picker"; return 1; }
    set -- $b; sh_ input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)) > /dev/null; sleep 8
}
python3 "$HERE/photo.py" "$OUT/test-photo.png"
adb push "$OUT/test-photo.png" /sdcard/Pictures/test-photo.png > /dev/null; rm "$OUT/test-photo.png"
sh_ content call --uri content://media --method scan_volume --arg external_primary > /dev/null; sleep 5
open_theme; pick_photo "Keyboard photo"; shot photo-adjust-new
ui | grep 'text="Adjust photo"' > /dev/null && ok "the adjust screen opens after picking" || fail "no adjust screen after picking"
[ -z "$(photo_sum)" ] && ok "nothing changes before Apply" || fail "the photo was used before Apply"
sh_ input swipe 540 500 540 750 600; sleep 2; shot photo-adjust-dragged
ui | grep 'content-desc="Blur"' > /dev/null && fail "Blur shows without Advanced" || ok "only brightness at first"
slide Brightness 90; tap_text "Advanced"; sleep 2; slide Blur 40; slide Keys 70; shot photo-adjust-sliders
tap_text "Apply"; sleep 6; first=$(photo_sum)
[ -n "$first" ] && ok "Apply saves the photo" || fail "Apply saved nothing"
try_keyboard photo-keyboard-1; type_keys "wor"; shot photo-suggestions
sh_ input tap $SYMBOLS; sleep 3
sh_ input motionevent DOWN 646 2050; sleep 2; shot photo-bubble; sh_ input motionevent UP 646 2050; sleep 1
open_theme; tap_text "Adjust keyboard photo"; sleep 6; shot photo-adjust-again
slide Brightness 10; tap_text "Cancel"; sleep 3
[ "$(photo_sum)" = "$first" ] && ok "Cancel changes nothing" || fail "Cancel changed the photo"
tap_text "Adjust keyboard photo"; sleep 6; tap_text "Reset"; sleep 2; tap_text "Apply"; sleep 6
[ -n "$(photo_sum)" ] && [ "$(photo_sum)" != "$first" ] && ok "the photo can be adjusted again" || fail "the second Apply changed nothing"
try_keyboard photo-keyboard-2
[ "$(sh_ "ls /data/data/$PKG/cache/loaded/*/avatartype-photo/* | sed 's/.*background-//' | sort -u | wc -l")" = 1 ] \
    && ok "only the photo in use is kept" || fail "old copies of the photo are left"
open_theme; pick_photo "Keyboard photo"; sh_ input keyevent 4; sleep 3
[ -z "$(sh_ "ls $PHOTOS | grep picked")" ] && ok "going back forgets the picked photo" || fail "the picked photo was kept"
tap_text "Remove keyboard photo"; sleep 4
[ -z "$(sh_ "ls $PHOTOS /data/data/$PKG/cache/loaded/*/avatartype-photo | grep 'jpg\|json'")" ] \
    && ok "removing leaves no copy" || fail "copies of the photo are left after removing"
no_crash "keyboard photo"

echo "== Emoji panel"
open_keyboard; sh_ input tap 333 2198; sleep 1; shot emoji-1s; sleep 4; shot emoji-panel
sh_ input swipe 900 1900 150 1900 200; sleep 3; shot emoji-swiped
sh_ input tap 200 1900; sleep 2
text=$(field_text); [[ -n "$text" && "$text" != "Search settings" ]] && ok "emoji typed: $text" || fail "no emoji typed, field has '$text'"
no_crash "emoji panel"

echo "== Long clips (stage 6A)"
# A clip of 500,000 characters, kept in a file, pasted into a field of another process: everything has to arrive.
CLIPS=/data/data/$PKG/no_backup/clip-texts
want=$(python3 "$HERE/big_text.py" 500000 "$OUT/big.txt")
sh_ am force-stop $PKG
adb push "$OUT/big.txt" /data/local/tmp/big.txt > /dev/null
sh_ "mkdir -p $CLIPS && cp /data/local/tmp/big.txt $CLIPS/smoke-big.txt && rm /data/local/tmp/big.txt"
sh_ "chown -R \$(stat -c %u:%g /data/data/$PKG) /data/data/$PKG/no_backup; restorecon -R /data/data/$PKG/no_backup" > /dev/null 2>&1
sql $DB "DELETE FROM clipboard_history;"
sql $DB "INSERT INTO clipboard_history(type,text,creationTimestampMs,isPinned,mimeTypes,text_file,text_length) VALUES(1,'000000 big clip for the paste test',$(date +%s)000,1,'text/plain','smoke-big.txt',500000);"
own
# Stopping the app makes Android fall back to Gboard: switch back before the field opens.
wait_for "$IME" ime list -a -s; use_our_keyboard
sh_ am start -n $PKG/dev.patrickgold.florisboard.app.devtools.PasteCheckActivity > /dev/null
wait_for "mInputShown=true" dumpsys input_method; sleep 8
[ "$(sh_ settings get secure default_input_method)" = "$IME" ] || fail "long clips: the test ran with another keyboard"
[ "$(sh_ "ps -A -o NAME" | grep -c "$PKG:pastecheck")" = 1 ] && ok "paste check runs in a process of its own" \
    || fail "paste check is not in its own process"
open_clips; shot clip-panel
sh_ input tap 270 1900
status=""
for _ in $(seq 40); do
    sleep 3
    status=$(ui | grep -o 'text="Characters: [^"]*"' | head -1)
    [[ "$status" == *"500000"* ]] && break
done
echo "paste check shows: $status"; shot clip-pasted
[[ "$status" == *"Characters: 500000 · Checksum: $want"* ]] && ok "500,000 characters pasted complete and unchanged" \
    || fail "long paste: expected 500000 characters and checksum $want, $status"
[ "$(sql $DB "SELECT text_file FROM clipboard_history WHERE text_length=500000;")" = smoke-big.txt ] && ok "long clip still kept in its file" \
    || fail "long clip lost its file"
no_crash "long clips"

echo "== Clip search (stage 6B)"
# Letters type into the search, the suggestion bar shows the clips that match, tapping one pastes it.
sh_ am force-stop $PKG
sql $DB "DELETE FROM clipboard_history;"
now=$(date +%s)000
sql $DB "INSERT INTO clipboard_history(type,text,creationTimestampMs,isPinned,mimeTypes) VALUES(1,'pizza order for tonight',$now,0,'text/plain');"
sql $DB "INSERT INTO clipboard_history(type,text,creationTimestampMs,isPinned,mimeTypes) VALUES(1,'meeting kal subah 10 baje',$((now-1000)),0,'text/plain');"
sql $DB "INSERT INTO clipboard_history(type,text,creationTimestampMs,isPinned,mimeTypes) VALUES(1,'bus ticket number 4417',$((now-2000)),0,'text/plain');"
own; wait_for "$IME" ime list -a -s; use_our_keyboard
sh_ am start -n $PKG/dev.patrickgold.florisboard.app.devtools.PasteCheckActivity > /dev/null
wait_for "mInputShown=true" dumpsys input_method; sleep 8
open_clips
sh_ input tap 582 1620; sleep 3; shot search-start
type_keys "subah"; shot search-typed
sh_ input tap 360 1630; sleep 4; shot search-pasted
want=$(python3 -c "import zlib; print('%08x' % zlib.crc32(b'meeting kal subah 10 baje'))")
status=$(ui | grep -o 'text="Characters: [^"]*"' | head -1)
[[ "$status" == *"Characters: 25 · Checksum: $want"* ]] && ok "clip search finds and pastes the clip" \
    || fail "clip search: expected 'meeting kal subah 10 baje' (checksum $want), $status"
no_crash "clip search"

echo "== Snippets (stage 6B)"
sh_ am force-stop $PKG
sql $DB "DELETE FROM clipboard_history;"
now=$(date +%s)000
sql $DB "INSERT INTO clipboard_history(type,text,creationTimestampMs,isPinned,mimeTypes) VALUES(1,'House 12, Lake Road, Pune',$now,0,'text/plain');"
own; wait_for "$IME" ime list -a -s; use_our_keyboard
sh_ am start -n $PKG/dev.patrickgold.florisboard.app.devtools.PasteCheckActivity > /dev/null
wait_for "mInputShown=true" dumpsys input_method; sleep 8
open_clips
sh_ input swipe 270 1850 270 1850 1200; sleep 3; shot snippet-popup
# "Name it" is the second of the four actions on the right.
sh_ input tap ${NAME_IT:-800 1918}; sleep 3; shot snippet-name
type_keys "ghar"; shot snippet-name-typed
sh_ input tap 990 2198; sleep 4
named=$(sql $DB "SELECT lower(snippet_name)||' '||isPinned FROM clipboard_history;")
[ "$named" = "ghar 1" ] && ok "a clip can be named and is pinned" || fail "naming a clip: the database has '$named'"
sh_ input tap 528 1620; sleep 3; shot snippet-bar
type_keys "gh"
sh_ input tap 990 2198; sleep 4; shot snippet-from-bar
status=$(ui | grep -o 'text="Characters: [^"]*"' | head -1)
want=$(python3 -c "import zlib; print('%08x' % zlib.crc32(b'House 12, Lake Road, Pune'))")
[[ "$status" == *"Characters: 25 · Checksum: $want"* ]] && ok "the snippets button inserts a snippet" || fail "snippets button: expected 'House 12, Lake Road, Pune' (checksum $want), $status"
# The field of the paste check asks for no suggestions, so the name is typed in another one.
open_keyboard; type_keys "ghar"; shot snippet-offered
sh_ input tap 830 1630; sleep 4; shot snippet-inserted
text=$(field_text)
[ "$text" = "House 12, Lake Road, Pune" ] && ok "the snippet replaces its typed name" || fail "snippet by name: the field has '$text'"
no_crash "snippets"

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
