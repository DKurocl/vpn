# VPN

A personal Android VPN for one Pixel 10 Pro XL (Android 17) and one WireGuard server on Oracle Cloud.
Built on WireGuard's official tunnel library (`com.wireguard.android:tunnel`, Apache-2.0, see COPYING);
everything else is this app's own: Compose with Material 3 Expressive, no camera, no root, no updater.

## What it does

- **Connection.** The route from phone to server runs through the central shield. A dotted line
  becomes solid and the shield gains a check when the exit IP is verified. Tap the central button
  to connect or turn off VPN. While connected, the shield always disconnects.
  Use Check again below the status to retry a failed check without dropping the tunnel. Pull down to check again. App exclusions and network
  rules open from Home. The ring and route appear on launch and return from the background.
  Battery Saver and the system animation setting can disable this motion.
- **Proof, not hope.** After connecting and on every network change the app checks that traffic leaves
  through the server: exit IP (Cloudflare trace, ipify fallback), IP country when available, DNS, IPv6 and latency to Cloudflare.
  A verified result expires after ten minutes. In the background the badge returns to
  VPN on until the next check. A different exit IP gets a separate warning.
  A green result requires the expected IPv4 exit, a successful DNS lookup, the profile's
  DNS server set on the VPN link and an IPv6 default route on that link. Connection
  shows the observed IPv6 exit separately when available. These checks cannot identify
  the upstream resolver or verify traffic from excluded apps. Add DNS to the profile
  to enable the server comparison.
- **Live numbers.** Download and upload speed, time connected, this session and this month
  on this phone, a timestamped one-minute traffic graph and 30 days of usage.
- **Apps that skip the VPN.** Choose exceptions by app name or package. While connected,
  select apps and tap Apply to rebuild the tunnel once. Failed changes stay selected
  for retry. Outside VPN also lets you
  remove saved exclusions for apps that no longer appear in the launcher.
- **Allow local network.** Router, printer and TV stay reachable while connected.
- **Trusted Wi-Fi.** Each rule matches a validated Wi-Fi connection by name, access
  point address (BSSID) and authentication type. Add each access point you use.
  Previous name-only rules stay inactive until you confirm the access point. Android
  can hide Wi-Fi details in the background. Unknown connections cannot turn off the VPN.
  Network identifiers can be imitated. Keep the trusted list empty for continuous use.
- **Pause.** 5, 15 or 60 minutes, counting down in the status bar (Live Update), back on by itself.
  This network pauses until the default network changes, for up to an hour. No Wi-Fi
  identifier is saved. If Android restarts the process, the app resumes protection
  because it can no longer confirm the original network.
  Resume is the main button while paused. Stay off beside the timer cancels automatic
  resume. On hotel and station Wi-Fi the app
  detects the sign-in page and offers "Pause to sign in". Android's Block connections
  without VPN setting disables pause and blocks internet access for excluded apps.
- **Blocked ports.** When a network blocks WireGuard's port, the app tries UDP 443, then 53, and
  remembers the last port that completed a handshake. If that port fails, the app
  still tries the other ports, including the original one.
  One-time server setup: `server/alt-ports.sh` (see the script header).
- **Heads-up.** A notification when the VPN goes off without being asked to, with Reconnect.
- **Watchdog.** If packets go out for a minute with no answer and an old handshake on a working
  network, the tunnel is rebuilt (at most every ten minutes).
- **Everywhere.** Quick Settings tile with the current protection state, launcher shortcuts, Gemini ("turn on my VPN", "am I protected?" via App Functions), Always-on VPN.
- **Safe profile.** The WireGuard profile is encrypted with an Android Keystore key, kept out of
  every backup, and replaced or exported only after the fingerprint.

Android Private DNS can affect which resolver handles queries. Connection reports
whether the VPN link has Private DNS active. The app has no ad switch.

## Build

`./gradlew :ui:assembleDebug` (Gradle 9.9.1, SDK 37.1). CI (`.github/workflows/build.yml`) runs unit tests,
lint, JVM renders against goldens (`-Pscreenshots=true`, `-PrecordGoldens=true` to update) and a cold
start on an emulator; with the owner key in the secrets (`HUSH_KEYSTORE_B64`, `HUSH_KEYSTORE_PASSWORD`,
`HUSH_KEY_ALIAS`, `HUSH_KEY_PASSWORD`) every `main` build is a signed GitHub release for Obtainium.

For an ARM64-only Pixel APK, run `./gradlew :ui:assembleRelease -PpixelOnly=true`.
CI tests the default build on the x86_64 emulator and publishes the ARM64 APK after
verifying every shared file matches the tested build. Both build commands write to
`ui/build/outputs/apk/release/` and require the owner signing key for updates.

## UI checks

Use `./gradlew lint test assembleDebug :ui:lintRelease` and
`./gradlew :ui:testDebugUnitTest -Pscreenshots=true`. The second command exercises the controls
and compares Robolectric captures with reviewed images, including 360 dp at 100% and 200% in both themes.
Use `gradlew.bat` on Windows. Device accessibility checks run with `:ui:connectedDebugAndroidTest`.
The shared `:family` module supplies the theme, page stack, controls, and motion tests.
`OpeningTest` records launch and return in `ui/build/screenshots/vpn-opening/`.
With fixed data, each return frame must match the settled screen before leaving.
The test also checks that the dots stay clear of the ring at full resolution.
