# VPN 1.1 handoff

Rewritten from the 0.2 fork of the WireGuard app (November 2026). Read README.md first.

## Layout (`ui/src/main/java/com/dku/pixelvpn`)

| File | What |
|---|---|
| `Vpn.kt` | The tunnel: GoBackend, phase, live counters, monthly usage, watchdog, effective config (local network, bypassed apps) |
| `Health.kt` | The connection check and `Status` (one state for app and tile) |
| `Store.kt` | Settings and the Keystore-encrypted profile (migrates 0.2's plain `.conf`) |
| `Logic.kt` | Pure decisions, unit-tested: profile rules, routes, rates, usage, watchdog, formatting |
| `HomeScreen.kt`, `RouteButton.kt`, `Pages.kt` | Compose pages and status illustration using the shared `:family` kit |
| `Tile.kt`, `VpnFunctions.kt`, `App.kt` | Quick Settings, Gemini, boot restore |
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

- Timed pause keeps "want up" so a reboot during a pause still resumes; Always-on waits while paused.
- After a successful handshake, try that port first next time. Fall back to the
  profile port, 443 and 53 in order, skipping duplicates. Only advance on a validated network.
- A verified exit expires after ten minutes. In the background, clear the check
  without scheduling another probe. Recheck on return or when the network changes.
  Keep the line during a recheck and remove the previous check mark immediately.
  Check the VPN link's DNS configuration and IPv6 route before showing Protected.
  An observed IPv6 address has no expected IPv6 endpoint to compare against.
- Ignore legacy SSID-only rules until the owner trusts an authenticated access point.
  Match SSID, BSSID and security type on a validated Wi-Fi route. Deny automatic
  disconnect when monitoring is unavailable, Always-on is enabled or Android hides the identity.
- Not done on purpose: Ukrainian sites around the VPN by country (about 10 600 routes: slow connects),
  a speed test or other tools (owner: keep the VPN simple). Next: AmneziaWG obfuscation as the last
  automatic step, for networks that recognise WireGuard itself (needs the native library built from source).

## System surfaces and motion

- The launcher, themed layer, splash and tile share the shield and route in `paths.xml`.
  The 420 ms system splash reveals the route from the phone end to the server end.
  `SplashHandoff` handles that window when available. `rememberLaunchProgress` runs the
  560 ms entrance after profile loading. The first stop clears both effects, even if
  loading is still in progress. Restored windows skip them too. The route and control
  stay interactive throughout. Battery Saver and disabled animations skip the entrance.
- `PageHost` handles forward navigation, Back and the predictive gesture. There are no tabs.
  The header icons respond to a press. On Home the line fills in and the shield gains its
  check only when the route is verified. Pause is in the connection summary.
  The network pause watches the default non-VPN route and has a one-hour deadline.
  Process restart ends it early. Never turn a one-time pause into a trusted Wi-Fi rule.
  The central control and tile resume in one tap. Stay off beside the timer
  and the notification action both check the current pause deadline.
- Android 17 SystemUI (`CommonTile.kt`) stops the first animated drawable it sees.
  Bind one resting frame. Use static icons for reduced motion. SystemUI resolves animator IDs
  against its own resources, so the build generates one-shot vector frame lists from tile.xml.
  Checking draws the route. Stopping clears the fill and Off retracts the route.
  Avoid duplicate updates when diagnostics finish. Long press opens VPN settings. Disconnecting
  from a secure, locked shade requests unlock. The switch represents the requested state
  during connection. Only a verified route gets a filled shield. Settings uses the
  last confirmed tile lifecycle event.
- The 30-day chart accepts taps, horizontal drags and accessibility progress changes.
  Totals reflect phone downloads and uploads. Server billing data is unavailable.
- App exclusions keep their list position while toggling. Outside VPN shows only excluded apps.
  With an active tunnel, Apply batches edits into one rebuild. Back confirms discarding the draft.
- Haptics use the central button and status changes. Protected is felt once per connection.

## Still to try on the phone

Test Wi-Fi → mobile data → Wi-Fi with the screen locked, a reboot with Always-on and
Gemini picking up the functions. Check a cancelled unlock from the tile and the splash handoff on cold and warm launches.
