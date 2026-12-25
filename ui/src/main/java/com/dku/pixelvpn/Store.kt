package com.dku.pixelvpn

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.wireguard.config.Config
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Routing(val allowLan: Boolean = false, val bypass: Set<String> = emptySet())

/** Small settings, in one private preferences file. */
object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("vpn", Context.MODE_PRIVATE)

    /** The owner wants the tunnel up (restored after a reboot when Always-on is off). */
    fun wantUp(ctx: Context) = p(ctx).getBoolean("want_up", false)
    fun setWantUp(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("want_up", v).apply()

    fun tileAdded(ctx: Context) = p(ctx).getBoolean("tile_added", false)
    fun setTileAdded(ctx: Context, added: Boolean) = p(ctx).edit().putBoolean("tile_added", added).apply()

    /** Keep old name-only rules visible for review, but never use them for a disconnect. */
    fun legacyWifi(ctx: Context) = p(ctx).getStringSet("trusted_wifi", emptySet()).orEmpty().toSet()
    fun trustedWifi(ctx: Context) = p(ctx).getStringSet("trusted_points", emptySet()).orEmpty()
        .mapNotNull(WifiPoint::decode).toSet()
    fun setTrustedWifi(ctx: Context, points: Set<WifiPoint>, legacy: Set<String>) {
        p(ctx).edit().putStringSet("trusted_points", points.map { it.key }.toSet())
            .putStringSet("trusted_wifi", legacy).apply()
    }
    fun protectElsewhere(ctx: Context) = p(ctx).getBoolean("protect_elsewhere", false)
    fun setProtectElsewhere(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("protect_elsewhere", v).apply()
    /** The VPN is off because a trusted Wi-Fi turned it off: leaving it brings the VPN back. */
    fun offByRule(ctx: Context) = p(ctx).getBoolean("off_by_rule", false)
    fun setOffByRule(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("off_by_rule", v).apply()

    fun routing(ctx: Context) = Routing(
        p(ctx).getBoolean("allow_lan", false),
        p(ctx).getStringSet("bypass", emptySet()).orEmpty().toSet(),
    )

    fun setRouting(ctx: Context, value: Routing) {
        p(ctx).edit().putBoolean("allow_lan", value.allowLan).putStringSet("bypass", value.bypass).apply()
    }

    fun askedNotifications(ctx: Context) = p(ctx).getBoolean("asked_notifications", false)
    fun setAskedNotifications(ctx: Context) = p(ctx).edit().putBoolean("asked_notifications", true).apply()

    fun haptics(ctx: Context) = p(ctx).getBoolean("haptics", true)
    fun setHaptics(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("haptics", v).apply()
    /** Which take of a haptic cue the owner chose (Haptics.Cue name), 0 by default. */
    fun hapticTake(ctx: Context, cue: String) = p(ctx).getInt("haptic_$cue", 0)
    fun setHapticTake(ctx: Context, cue: String, take: Int) = p(ctx).edit().putInt("haptic_$cue", take).apply()

    fun usage(ctx: Context, month: String) = p(ctx).getLong("usage_$month", 0L)
    fun usageDay(ctx: Context, day: String) = p(ctx).getLong("day_$day", 0L)
    /** Adds traffic to this month's and today's totals. */
    @Synchronized
    fun addUsage(ctx: Context, now: Long, bytes: Long) {
        if (bytes <= 0) return
        val month = Usage.monthKey(now)
        val day = Usage.dayKey(now)
        p(ctx).edit().putLong("usage_$month", usage(ctx, month) + bytes).putLong("day_$day", usageDay(ctx, day) + bytes).apply()
    }

    /** Until when the VPN is paused (wall clock), 0 when it is not. */
    fun pauseUntil(ctx: Context) = p(ctx).getLong("pause_until", 0L)
    fun networkPause(ctx: Context) = p(ctx).getBoolean("pause_on_network", false)
    fun setPause(ctx: Context, until: Long, wantUp: Boolean, networkOnly: Boolean = false) {
        p(ctx).edit().putLong("pause_until", until).putBoolean("want_up", wantUp)
            .putBoolean("pause_on_network", networkOnly).apply()
    }

    /** The fallback port that last worked, or null for the profile's own. */
    fun port(ctx: Context) = p(ctx).getInt("port", 0).takeIf { it > 0 }
    fun setPort(ctx: Context, port: Int?) = p(ctx).edit().putInt("port", port ?: 0).apply()

    fun lastRestart(ctx: Context) = p(ctx).getLong("last_restart", 0L).takeIf { it > 0 }
    fun setLastRestart(ctx: Context, at: Long) = p(ctx).edit().putLong("last_restart", at).apply()
}

/**
 * The one WireGuard profile, encrypted with a key that never leaves Android's keystore, in the
 * no-backup directory. 0.1/0.2 kept it as plain text in the app's files; that copy is moved in
 * and deleted on first start.
 */
object ProfileStore {
    private const val FILE = "profile.bin"
    private const val ALIAS = "vpn-profile"

    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, FILE)

    fun exists(ctx: Context) = file(ctx).exists() || legacy(ctx).isNotEmpty()

    fun load(ctx: Context): Config? {
        migrate(ctx)
        val f = file(ctx)
        if (!f.exists()) return null
        return runCatching {
            val bytes = f.readBytes()
            val iv = bytes.copyOfRange(1, 1 + bytes[0])
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            val text = cipher.doFinal(bytes, 1 + iv.size, bytes.size - 1 - iv.size)
            Config.parse(text.inputStream())
        }.onFailure { Vpn.note("Profile unavailable: ${it.javaClass.simpleName}") }.getOrNull()
    }

    fun save(ctx: Context, config: Config) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.doFinal(config.toWgQuickString().toByteArray())
        val iv = cipher.iv
        val tmp = File(ctx.noBackupFilesDir, "$FILE.tmp")
        tmp.writeBytes(byteArrayOf(iv.size.toByte()) + iv + sealed)
        check(tmp.renameTo(file(ctx))) { "Could not save the profile" }
    }

    /** wg-quick text for "Export profile". */
    fun export(ctx: Context): String? = load(ctx)?.toWgQuickString()

    private fun legacy(ctx: Context) = ctx.filesDir.listFiles { f -> f.name.endsWith(".conf") }.orEmpty().toList()

    private fun migrate(ctx: Context) {
        val old = legacy(ctx)
        if (old.isEmpty()) return
        if (!file(ctx).exists()) {
            try {
                save(ctx, old.first().inputStream().use { Config.parse(it) })
            } catch (e: Exception) {
                Vpn.note("Profile migration failed: ${e.javaClass.simpleName}")
                return
            }
        }
        old.forEach { if (!it.delete()) Vpn.note("Couldn't remove old profile") }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }
}
