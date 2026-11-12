# WireGuard's Go library is reached through JNI by these exact names.
-keep class com.wireguard.android.backend.GoBackend { native <methods>; }
-keep class com.wireguard.android.backend.GoBackend$VpnService { *; }
# WindowManager discovers these optional interfaces from the device at runtime.
-dontwarn androidx.window.extensions.**
-dontwarn androidx.window.sidecar.**
