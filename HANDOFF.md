# VPN 0.2.0 handoff

Continue the local Android VPN app in this repository. The user wants a simple, polished companion app in the spirit of their xm5 headphones app. Its visible name is **VPN**. The target device is Pixel 10 Pro XL on Android 17.

## Current implementation

- The app uses Compose Material 3 Expressive and the official WireGuard Android tunnel library. The dashboard and Quick Settings tile share one connection status.
- The dashboard shows the connection state and current transport. Expand **Connection details** for public IP, DNS and last handshake. The app rechecks after Android reports a network change, with Cloudflare and an ipify fallback for public IPv4 verification.
- Key files are `PixelActivity.kt`, `VpnHealth.kt`, `QuickTileService.kt`, and `Application.kt` in the `ui` module. See `PIXEL-VPN.md` for build instructions.
- Start from the latest commit in the `DKurocl/vpn` repository. It contains the custom VPN app and this handoff.
- Android application ID is `com.dku.pixelvpn`, with min and target SDK 37. Preserve that ID and reuse the existing release signing certificate for in-place APK updates.

## Verified

The signed 0.2.0 APK upgraded 0.1.0 without losing its imported profile on an Android 17 emulator. The app connected to the actual Oracle WireGuard server, verified DNS and the expected public IP, then stayed connected after the emulator switched from Wi-Fi to mobile data with the app in the background.

## Remaining checks

1. On the physical Pixel, verify the tile and dashboard agree during Wi-Fi → Kyivstar → Wi-Fi with the screen locked.
2. Verify recovery after extended idle and after a reboot when Android Always-on VPN is enabled.
3. Review how the dashboard and app drawer icon look on the physical phone. Fix concrete issues found in those checks and keep the main screen simple.

Use the existing local worktree for the handoff. The real WireGuard profile, SSH credentials, and APK signing material are stored outside this source directory. Keep them outside the repo and out of chat. An actual device test can import the existing profile through Android Files.
