#!/usr/bin/env bash
# Run on the disposable CI emulator only. Exercise the actual shade without a WireGuard profile.
set -euo pipefail
mkdir -p tile-preview
component=com.dku.pixelvpn.debug/com.dku.pixelvpn.TilePreviewService
trap 'adb logcat -b crash -d > tile-preview/crash.log' EXIT
adb shell am wait-for-broadcast-idle
adb shell settings put global animator_duration_scale 1.0
adb install uitests/debug/*.apk
adb install uitests/androidTest/debug/*.apk
adb shell wm dismiss-keyguard
adb shell am start -W -n com.dku.pixelvpn.debug/com.dku.pixelvpn.MainActivity
adb shell uiautomator dump /sdcard/app.xml
adb shell "cmd statusbar set-tiles 'custom($component),internet,bt,flashlight'"
# Record from the emulator host. Android 17 guest codecs cannot capture this virtual display.
adb emu screenrecord start tile.webm
adb shell am instrument -w -e class com.dku.pixelvpn.TileRecording \
    com.dku.pixelvpn.debug.test/androidx.test.runner.AndroidJUnitRunner | tee tile-preview/states.log
adb emu screenrecord stop
adb logcat -d -s VpnTilePreview Icon Resources AndroidRuntime SystemUI > tile-preview/icons.log
recording=$(find "$HOME/.android/avd" "$PWD" -name tile.webm -type f -print -quit)
cp "$recording" tile-preview/tile.webm
test -s tile-preview/tile.webm
grep -q 'OK (1 test)' tile-preview/states.log
if grep -q 'Unable to load resource.*pkg=com.dku.pixelvpn' tile-preview/icons.log; then
    echo 'SystemUI could not load the VPN tile'
    exit 1
fi
