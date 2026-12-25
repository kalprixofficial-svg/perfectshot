#!/bin/bash
# Runs on the build server once the virtual phone is up.
A=-Pandroid.testInstrumentationRunnerArguments
M=com.kalprix.perfectshot.MotionVideoTest
adb shell settings put global hide_error_dialogs 1
adb logcat -G 16M
keep() {
  mkdir -p kept/$1
  cp -r app/build/outputs/androidTest-results/connected kept/$1/results
  cp -r app/build/outputs/connected_android_test_additional_output kept/$1/pictures
  adb logcat -d > kept/$1/log.txt
  adb logcat -c
}
code=0
if [ -z "$ONLY_MOTION" ]; then
  ./gradlew connectedDebugAndroidTest -Pemulator $A.notClass=$M --stacktrace || code=1
  keep main
fi
python3 -m pip -q install grpcio grpcio-tools
python3 .github/phone/sway.py > sway.txt 2>&1 &
sleep 5
./gradlew connectedDebugAndroidTest -Pemulator $A.class=$M --stacktrace || code=1
keep motion
echo "--- moving the phone:"; head -30 sway.txt
cat kept/*/log.txt | grep -vE "UiDevice|UiAutomation" > logcat.txt
grep -E "PerfectShot|AndroidRuntime|FATAL" logcat.txt | tail -200
exit $code
