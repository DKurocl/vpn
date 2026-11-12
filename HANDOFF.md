# VPN 1.0 handoff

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

## Decisions

- Application ID `com.dku.pixelvpn` kept. 1.0 is signed with the owner key also used by Earbuds, so it
  installs once over a removed 0.2 (re-import the profile), then updates in place.
- Profile rules: one peer, IPv4 literal endpoint (the check compares the exit IP with it), 0.0.0.0/0 and
  ::/0, no per-app lines (per-app choices live in the app).
- No ad switch: Private DNS / router DNS does it for every app with and without the VPN.
- Nothing animates or polls at rest: counters every second only while the app is open, every 30 s otherwise
  while the tunnel is up; the shape turns only while connecting.

## Still to try on the phone

Wi-Fi → mobile data → Wi-Fi with the screen locked; a reboot with Always-on; Gemini picking up the functions.
