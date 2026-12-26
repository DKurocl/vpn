#!/usr/bin/env bash
# Run on the disposable CI emulator only. Exercise the actual shade without a WireGuard profile.
set -euo pipefail
mkdir -p tile-preview
component=com.dku.pixelvpn.debug/com.dku.pixelvpn.TilePreviewService
trap 'adb logcat -b crash -d > tile-preview/crash.log' EXIT
adb shell am wait-for-broadcast-idle
adb shell settings put global animator_duration_scale 1.0
adb install uitests/debug/*.apk
adb shell wm dismiss-keyguard
adb shell am start -W -n com.dku.pixelvpn.debug/com.dku.pixelvpn.MainActivity
adb shell uiautomator dump /sdcard/app.xml
adb shell "cmd statusbar set-tiles 'custom($component),internet,bt,flashlight'"
# Record from the emulator host. Android 17 guest codecs cannot capture this virtual display.
adb emu screenrecord start tile.webm
adb shell cmd statusbar expand-settings
timeout 30 adb shell logcat -s -m 1 VpnTilePreview:I
adb shell uiautomator dump /sdcard/initial.xml
adb exec-out cat /sdcard/initial.xml > tile-preview/initial.xml
for cycle in motion reduced frames; do
    for state in Connecting Checking Protected Off; do
        adb shell cmd statusbar click-tile "$component"
        adb shell uiautomator dump "/sdcard/$state.xml"
        adb exec-out cat "/sdcard/$state.xml" > "tile-preview/$cycle-$state.xml"
    done
done
adb emu screenrecord stop
adb logcat -d -s VpnTilePreview Icon Resources AndroidRuntime SystemUI > tile-preview/icons.log
recording=$(find "$HOME/.android/avd" "$PWD" -name tile.webm -type f -print -quit)
cp "$recording" tile-preview/tile.webm
test -s tile-preview/tile.webm
grep -q 'VPN preview, Off' tile-preview/initial.xml
for cycle in motion reduced frames; do
    for state in Connecting Checking Protected Off; do
        grep -q "VPN preview, $state" "tile-preview/$cycle-$state.xml"
    done
done
