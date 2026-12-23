#!/bin/bash
# Lets the test turn the virtual phone: the test writes an angle to a file, this applies it.
last=""
while adb get-state >/dev/null 2>&1; do
  turn=$(adb shell cat /sdcard/Android/data/com.kalprix.perfectshot/files/turn 2>/dev/null | tr -d '\r')
  if [[ "$turn" =~ ^[-0-9.]+:[-0-9.]+:[-0-9.]+$ && "$turn" != "$last" ]]; then
    IFS=: read -r x y z <<< "$turn"
    echo "turn $turn: $(adb emu physics set rotation "$turn" 2>&1 | tr '\n' ' ') $(adb emu sensor status 2>&1 | head -3 | tr '\n' ' ')"
    last="$turn"
  fi
  sleep 1
done
