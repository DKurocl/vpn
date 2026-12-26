#!/usr/bin/env bash
# Run on the disposable CI emulator only. Exercise the actual shade without a WireGuard profile.
set -euo pipefail
mkdir -p tile-preview
component=com.dku.pixelvpn.debug/com.dku.pixelvpn.TilePreviewService
adb shell df -h /data
adb shell settings get global animator_duration_scale
adb install uitests/debug/*.apk
adb shell pm enable "$component"
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell am start -W -n com.dku.pixelvpn.debug/com.dku.pixelvpn.MainActivity
adb shell "cmd statusbar set-tiles 'custom($component),internet,bt,flashlight'"
adb shell cmd statusbar expand-settings
adb shell uiautomator dump /sdcard/tile.xml
adb exec-out screencap -p > tile-preview/start.png
adb shell screenrecord --time-limit 20 --size 720x1600 /sdcard/tile.mp4 &
recorder=$!
adb shell uiautomator dump /sdcard/tile.xml
adb exec-out cat /sdcard/tile.xml > tile-preview/initial.xml
for state in Connecting Checking Protected Off; do
    adb shell cmd statusbar click-tile "$component"
    adb shell uiautomator dump /sdcard/tile.xml
    adb exec-out cat /sdcard/tile.xml > "tile-preview/$state.xml"
done
wait "$recorder"
adb pull /sdcard/tile.mp4 tile-preview/
adb exec-out screencap -p > tile-preview/end.png
grep -q 'VPN preview' tile-preview/initial.xml
grep -q 'Protected' tile-preview/Protected.xml
grep -q 'Off' tile-preview/Off.xml
