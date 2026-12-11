#!/usr/bin/env bash
# adb/uiautomator helpers for driving the CarCareHelper emulator.
# Source me: source .zcode/skills/carcare-emulator/scripts/ui-helpers.sh

EMU_ADB="${EMU_ADB:-/opt/homebrew/bin/adb}"

# Fresh uiautomator dump; prints nothing. Retries: `uiautomator dump` fails
# intermittently (idle-state timeouts during animations) and a silent failure
# leaves a STALE file that then poisons every coordinate decision.
emu_dump() {
  local out i
  for i in 1 2 3 4 5; do
    out=$("$EMU_ADB" shell uiautomator dump /sdcard/ui.xml 2>&1)
    case "$out" in *"dumped to"*) return 0 ;; esac
    sleep 0.6
  done
  echo "DUMP_FAILED (last output: $out)" >&2
  return 1
}

# List all non-empty texts on screen (one per line).
emu_texts() {
  emu_dump
  "$EMU_ADB" shell cat /sdcard/ui.xml | tr -d '\r' | sed 's/></>\n</g' |
    grep -oE 'text="[^"]+"' | grep -v '=""' | sort -u
}

# Grep the current dump for a pattern (values OR labels).
emu_grep() {
  emu_dump
  "$EMU_ADB" shell cat /sdcard/ui.xml | tr -d '\r' | grep -cE "$1"
}

# Print "cx cy" for the first node whose text= or content-desc= matches $1.
emu_center() {
  "$EMU_ADB" shell cat /sdcard/ui.xml | tr -d '\r' | sed 's/></>\n</g' |
    grep -E "$1" | head -1 |
    grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | grep -oE '[0-9]+,[0-9]+' |
    { read -r a; read -r b
      x1=${a%,*}; y1=${a#*,}; x2=${b%,*}; y2=${b#*,}
      echo $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 )); }
}

# Tap the first node matching a text=/content-desc= grep pattern.
emu_tap_text() {
  emu_dump
  local c
  c=$(emu_center "text=\"$1\"|content-desc=\"$1\"")
  [ -z "$c" ] && { echo "TAP_FAIL: $1"; return 1; }
  "$EMU_ADB" shell input tap $c && sleep 1.2
}

# Type text into the FOCUSED field, auto-escaping spaces as %s.
emu_type() {
  "$EMU_ADB" shell input text "$(printf '%s' "$1" | sed 's/ /%s/g')" && sleep 0.5
}

# Tap the Nth (0-based) EditText on screen.
emu_tap_edit_idx() {
  emu_dump
  local line
  line=$("$EMU_ADB" shell cat /sdcard/ui.xml | tr -d '\r' | sed 's/></>\n</g' |
    grep 'class="android.widget.EditText"' | sed -n "$(( $1 + 1 ))p")
  [ -z "$line" ] && { echo "EDIT_$1_NOT_FOUND"; return 1; }
  set -- $(echo "$line" | grep -oE '[0-9]+,[0-9]+' | tail -2 | tr '\n' ' ')
  local x1=${1%,*} y1=${1#*,} x2=${2%,*} y2=${2#,*}
  "$EMU_ADB" shell input tap $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 )) && sleep 1.2
}

# Tap the EditText whose current value equals $1 (robust against index shifts).
emu_tap_edit_value() {
  emu_dump
  local line
  line=$("$EMU_ADB" shell cat /sdcard/ui.xml | tr -d '\r' | sed 's/></>\n</g' |
    grep 'class="android.widget.EditText"' | grep "text=\"$1\"" | head -1)
  [ -z "$line" ] && { echo "EDIT($1)_NOT_FOUND"; return 1; }
  set -- $(echo "$line" | grep -oE '[0-9]+,[0-9]+' | tail -2 | tr '\n' ' ')
  local x1=${1%,*} y1=${1#*,} x2=${2%,*} y2=${2#,*}
  "$EMU_ADB" shell input tap $(( (x1 + x2) / 2 )) $(( (y1 + y2) / 2 )) && sleep 1.2
}

# Clear N characters from the focused field (cursor to end first).
emu_clear() {
  "$EMU_ADB" shell input keyevent KEYCODE_MOVE_END
  local i
  for (( i = 0; i < $1; i++ )); do "$EMU_ADB" shell input keyevent KEYCODE_DEL; done
  sleep 0.3
}

# Hide the keyboard (ONE back — safe: closes IME, not the dialog).
emu_hide_keyboard() { "$EMU_ADB" shell input keyevent KEYCODE_BACK; sleep 1; }

# Scroll a dialog/form content UP so lower fields clear the keyboard.
emu_scroll_up() { "$EMU_ADB" shell input swipe 540 1600 540 700 400; sleep 1; }

emu_shot() { "$EMU_ADB" exec-out screencap -p > "$1" && echo "shot: $1"; }

emu_wait_boot() {
  "$EMU_ADB" wait-for-device
  local i boot
  for (( i = 0; i < 90; i++ )); do
    boot=$("$EMU_ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')
    [ "$boot" = "1" ] && { echo "BOOTED (~$((i * 3))s)"; return 0; }
    sleep 3
  done
  echo "BOOT_TIMEOUT"; return 1
}

# Permanent suppression of the emulator's "Try out your stylus" overlay.
emu_kill_stylus_tutorial() {
  "$EMU_ADB" shell am broadcast -a com.android.server.InputMethodService.SHOW_STYLUS_EVENTS_ACK >/dev/null 2>&1
}
