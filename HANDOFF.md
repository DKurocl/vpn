# VPN 1.1 handoff

Rewritten from the 0.2 fork of the WireGuard app (November 2026). Read README.md first.

## Layout (`ui/src/main/java/com/dku/pixelvpn`)

| File | What |
|---|---|
| `Vpn.kt` | The tunnel: GoBackend, phase, live counters, monthly usage, watchdog, effective config (local network, bypassed apps) |
| `Health.kt` | The connection check and `Status` (one state for app, tile, widget) |
| `Store.kt` | Settings and the Keystore-encrypted profile (migrates 0.2's plain `.conf`) |
| `Logic.kt` | Pure decisions, unit-tested: profile rules, routes, rates, usage, watchdog, formatting |
| `HomeScreen.kt`, `ShieldButton.kt`, `Pages.kt` | UI; `Navigation.kt`, `Components.kt`, `Theme.kt` shared with Earbuds |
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

## 1.2: same craft as Earbuds

- Icons: Material Symbols Rounded from the variable font (`res/font/material_symbols.ttf`, subset);
  `AppIcon` animates fill and weight (the shield's check fills in when protected, thickens under
  the finger). `material-icons-extended` is gone.
- Type: Google Sans Flex bundled (`res/font/google_sans_flex.ttf`, OFL) with opsz and ROND axes.
- Numbers on Home roll digit by digit with tabular figures; page motion uses Android's emphasized
  curve (`EmphasizedEasing`, pure Kotlin so renders work).
- Haptics (`Haptics.kt`): one vocabulary. Protected is a seal (deep press, then a click), off lets
  go, a pause breathes out, a failure knocks twice, a tap on the shield ticks. Shaped with Android
  16 envelope effects on the Pixel; three takes per cue in Settings › Vibrations. Protected is
  felt once per connection, not on later route re-checks.
- Opening (`Intro.kt`, `docs/icon/splash.py`), as Google's apps do it, played off the launcher
  icon itself: Android shows the icon in its white circle and plays its gesture (650 ms: the check
  is taken back and drawn again, the shield breathes, one teal ring goes out). Then that circle
  comes down onto Home's button on the emphasized curve while the splash dissolves; the button
  springs in as it lands and the page fades up. Fresh starts only; nothing is drawn over the app.

## Still to try on the phone

Wi-Fi → mobile data → Wi-Fi with the screen locked; a reboot with Always-on; Gemini picking up the functions.
