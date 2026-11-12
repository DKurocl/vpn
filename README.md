# VPN

A personal Android VPN for one Pixel 10 Pro XL (Android 17) and one WireGuard server on Oracle Cloud.
Built on WireGuard's official tunnel library (`com.wireguard.android:tunnel`, Apache-2.0, see COPYING);
everything else is this app's own: Compose with Material 3 Expressive, no camera, no root, no updater.

## What it does

- **One control.** The shape in the middle is the switch and the state: a quiet circle when off; it
  morphs through Material's expressive shapes and turns while connecting; it settles into a scalloped
  seal with a shield-check when protection is confirmed; a warning gem when something is wrong.
- **Proof, not hope.** After connecting and on every network change the app checks that traffic leaves
  through the server: exit IP (Cloudflare trace, ipify fallback), city, DNS, IPv6 and latency.
- **Live numbers.** Download and upload speed, time connected, this session and this month (against
  Oracle's free 10 TB), a one-minute traffic graph and the last 30 days on Connection.
- **Apps that skip the VPN.** For banks and services that refuse a foreign IP; Ukrainian apps are
  suggested. Everything else goes through the server.
- **Allow local network.** Router, printer and TV stay reachable while connected.
- **Pause.** 5, 15 or 60 minutes, counting down in the status bar (Live Update), back on by itself.
  On hotel and station Wi-Fi the app sees the sign-in page and offers "Pause to sign in".
- **Blocked ports.** When a network blocks WireGuard's port, the app tries UDP 443, then 53, and
  remembers what got through. One-time server setup: `server/alt-ports.sh` (see the script header).
- **Heads-up.** A notification when the VPN goes off without being asked to, with Reconnect.
- **Watchdog.** If packets go out for a minute with no answer and an old handshake on a working
  network, the tunnel is rebuilt (at most every ten minutes).
- **Everywhere.** Quick Settings tile ("Frankfurt · 31 ms"), a widget (switch, status, and a dashboard
  in the lock-screen hub), launcher
  shortcuts, Gemini ("turn on my VPN", "am I protected?" via App Functions), Always-on VPN.
- **Safe profile.** The WireGuard profile is encrypted with an Android Keystore key, kept out of
  every backup, and replaced or exported only after the fingerprint.

Ads: set Android's Private DNS to `dns.adguard-dns.com` (or the router's DNS to AdGuard): it works with
and without the VPN, at no cost in battery or memory, so the app has no ad switch of its own.

## Build

`gradle :ui:assembleDebug` (Gradle 9.9.1, SDK 37). CI (`.github/workflows/build.yml`) runs unit tests,
lint, JVM renders against goldens (`-Pscreenshots=true`, `-PrecordGoldens=true` to update) and a cold
start on an emulator; with the owner key in the secrets (`HUSH_KEYSTORE_B64`, `HUSH_KEYSTORE_PASSWORD`,
`HUSH_KEY_ALIAS`, `HUSH_KEY_PASSWORD`) every `main` build is a signed GitHub release for Obtainium.
