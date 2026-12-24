# VPN 1.1 handoff

Rewritten from the 0.2 fork of the WireGuard app (November 2026). Read README.md first.

## Layout (`ui/src/main/java/com/dku/pixelvpn`)

| File | What |
|---|---|
| `Vpn.kt` | The tunnel: GoBackend, phase, live counters, monthly usage, watchdog, effective config (local network, bypassed apps) |
| `Health.kt` | The connection check and `Status` (one state for app, tile, widget) |
| `Store.kt` | Settings and the Keystore-encrypted profile (migrates 0.2's plain `.conf`) |
| `Logic.kt` | Pure decisions, unit-tested: profile rules, routes, rates, usage, watchdog, formatting |
| `HomeScreen.kt`, `RouteButton.kt`, `Pages.kt` | Compose pages and status illustration using the shared `:family` kit |
| `Tile.kt`, `Widgets.kt`, `VpnFunctions.kt`, `App.kt` | Quick Settings, widget, Gemini, boot restore |
| `Notices.kt` | Pause countdown (Live Update) and its alarm, "VPN is off" heads-up |
| `server/alt-ports.sh` | Server side of the port fallback (UDP 443 and 53 to WireGuard) |

## Decisions

- Application ID `com.dku.pixelvpn` kept. 1.0 is signed with the owner key also used by Earbuds, so it
  installs once over a removed 0.2 (re-import the profile), then updates in place.
- Profile rules: one peer, IPv4 literal endpoint (the check compares the exit IP with it), 0.0.0.0/0 and
  ::/0, no per-app lines (per-app choices live in the app).
- No ad switch: Private DNS / router DNS does it for every app with and without the VPN.
- Nothing animates or polls at rest: counters every second only while the app is open, every 30 s otherwise
  while the tunnel is up; the shape turns only while connecting.

- Pause keeps "want up" so a reboot during a pause still resumes; Always-on waits while paused.
- Port fallback: no handshake in 10 s on a validated network → 443 → 53; the port that worked is kept.
- Not done on purpose: Ukrainian sites around the VPN by country (about 10 600 routes: slow connects),
  a speed test or other tools (owner: keep the VPN simple). Next: AmneziaWG obfuscation as the last
  automatic step, for networks that recognise WireGuard itself (needs the native library built from source).

## System surfaces and motion

- The adaptive launcher, themed layer and splash share the keyhole silhouette in
  `ic_launcher_foreground.xml`. The 420 ms gesture plays on the system splash window.
  `SplashHandoff` handles that window when available. `rememberLaunchProgress` runs the
  560 ms entrance in the app on initial launch and after a stop. The route and control
  stay interactive throughout. Battery Saver and disabled animations skip the entrance.
- `PageHost` handles forward navigation, Back and the predictive gesture. There are no tabs.
  The header icons respond to a press. On Home the line fills in and the shield gains its
  check only when the route is verified. The central control turns VPN off even during
  a timed pause. Pause and Resume stay together in the summary. The tile and widget resume in one tap.
  A delayed notification action must match the current pause deadline.
- `Tile.kt` supplies resting icons for first display and reduced motion. The shade host
  controls playback of the animated vectors. Long press opens VPN settings. Disconnecting
  from a secure, locked shade requests unlock. The switch represents the requested state
  during connection. Only a verified route gets a check mark.
- Widget actions request a specific direction. A delayed disconnect leaves a timed pause
  intact. Widget picker previews use synthetic data.
- The 30-day chart accepts taps, horizontal drags and accessibility progress changes.
  Totals reflect phone downloads and uploads. Server billing data is unavailable.
- App exclusions keep their list position while toggling. Outside VPN shows only excluded apps.
- Haptics use the central button and status changes. Protected is felt once per connection.

## Still to try on the phone

Test Wi-Fi → mobile data → Wi-Fi with the screen locked, a reboot with Always-on and
Gemini picking up the functions. Check a cancelled unlock from the tile, the widget on
the lock screen and the splash handoff on cold and warm launches.
