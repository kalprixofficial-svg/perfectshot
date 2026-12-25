#!/bin/bash
# Runs on the build server once the virtual phone is up.
A=-Pandroid.testInstrumentationRunnerArguments
M=com.kalprix.perfectshot.MotionVideoTest
adb shell settings put global hide_error_dialogs 1
keep() {
  mkdir -p kept/$1
  cp -r app/build/outputs/androidTest-results/connected kept/$1/results
  cp -r app/build/outputs/connected_android_test_additional_output kept/$1/pictures
}
code=0
if [ -z "$ONLY_MOTION" ]; then
  ./gradlew connectedDebugAndroidTest -Pemulator $A.notClass=$M --stacktrace || code=1
  keep main
fi
python3 -m pip -q install grpcio grpcio-tools
python3 .github/phone/sway.py > sway.txt 2>&1 &
sleep 5
./gradlew connectedDebugAndroidTest -Pemulator $A.class=$M,com.kalprix.perfectshot.SoundTest --stacktrace || code=1
keep motion
echo "--- moving the phone:"; head -30 sway.txt
adb logcat -d > logcat.txt
grep -E "PerfectShot|AndroidRuntime|FATAL" logcat.txt | tail -200
exit $code
