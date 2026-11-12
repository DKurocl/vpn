# VPN

Personal Android 17 (API 37) WireGuard client for a Pixel 10 Pro XL and a single Oracle Cloud endpoint.
The dashboard uses Jetpack Compose Material 3 Expressive with the system color scheme.
The launcher icon has a white adaptive background and a blue-to-teal shield.

## Install and connect

1. Install the signed APK on the Pixel.
2. Open **VPN** and choose **Import profile**. Select the existing WireGuard configuration from Files.
3. Tap **Connect** and approve Android's VPN dialog. Open **Connection details** to verify the tunnel.
4. Open **Settings → Add Quick Settings tile** for everyday access.

Profiles must have one peer, a literal IPv4 endpoint and IPv4/IPv6 default routes, with no per-app exceptions.
The app stores the profile in its private application directory with Android backup disabled.
The signed package and source tree contain no VPN profile or private keys.

The connection check uses the Android VPN network for DNS and HTTPS requests to Cloudflare,
with ipify as a fallback when the primary check does not verify the expected IP.
The result compares the observed exit IPv4 with the profile's endpoint and checks WireGuard handshake statistics.
The dashboard and Quick Settings tile share that result. While the tunnel is up,
Android network callbacks trigger a fresh check when the default network or its transport changes.
Open **Connection details** for DNS, public IP and the last handshake time.
System Always-on VPN and Block connections without VPN are available through Android VPN settings.

## Build

Use Gradle 9.3.1, Android SDK Platform 37 and build tools 36.0.0. Set `ANDROID_HOME` or configure the SDK in Android Studio.
Run `gradle :ui:assembleDebug` for development and `gradle :ui:assembleRelease` for an unsigned release.
Sign the release with the same private signing key for future updates to `com.dku.pixelvpn`.
The local 0.1.0 release key and its Windows-protected password are kept in the workspace's
`work` directory, outside the source repository. Preserve both on the signing computer for updates.
Material 3 Expressive uses the public APIs in `androidx.compose.material3:material3:1.5.0-alpha28`.

Upstream source baseline: WireGuard Android commit `e7b3a3c118836e112620b1302a8ba1873ad4daac`.
The app uses the published WireGuard Android tunnel library and preserves upstream notices.

## References

- [Android VPN service and Always-on VPN](https://developer.android.com/develop/connectivity/vpn)
- [Compose Material 3](https://developer.android.com/jetpack/androidx/releases/compose-material3)
- [Material 3 Expressive motion system](https://m3.material.io/styles/motion/overview/how-it-works)
- [Adaptive launcher icons](https://developer.android.com/develop/ui/views/launch/icon_design_adaptive)
- [WireGuard Android upstream](https://github.com/WireGuard/wireguard-android)
