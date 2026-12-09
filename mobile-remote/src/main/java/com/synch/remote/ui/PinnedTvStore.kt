package com.synch.remote.ui

import android.content.Context
import com.synch.remote.shared.driver.AppShortcut
import com.synch.remote.shared.driver.DefaultAppShortcuts
import com.synch.remote.shared.driver.DiscoveredTv
import com.synch.remote.shared.protocol.CytvProtocolCodec
import com.synch.remote.shared.protocol.TvPlatform
import kotlinx.serialization.encodeToString

class PinnedTvStore(context: Context) {
    private val prefs = context.getSharedPreferences("cytv_remote_prefs", Context.MODE_PRIVATE)

    var pinnedIp: String
        get() = prefs.getString("pinned_ip", "") ?: ""
        set(value) = prefs.edit().putString("pinned_ip", value.trim()).apply()

    var pinnedPlatform: TvPlatform
        get() = runCatching {
            TvPlatform.valueOf(prefs.getString("pinned_platform", TvPlatform.ANDROID_TV.name)!!)
        }.getOrDefault(TvPlatform.ANDROID_TV)
        set(value) = prefs.edit().putString("pinned_platform", value.name).apply()

    var pinnedName: String
        get() = prefs.getString("pinned_name", "Pinned Smart TV") ?: "Pinned Smart TV"
        set(value) = prefs.edit().putString("pinned_name", value).apply()

    var pinnedMac: String?
        get() = prefs.getString("pinned_mac", null)
        set(value) = prefs.edit().putString("pinned_mac", value).apply()

    var pinnedControlPort: Int
        get() = prefs.getInt("pinned_control_port", 8765)
        set(value) = prefs.edit().putInt("pinned_control_port", value).apply()

    var pinnedSupportsReceiver: Boolean
        get() = prefs.getBoolean("pinned_supports_receiver", false)
        set(value) = prefs.edit().putBoolean("pinned_supports_receiver", value).apply()

    fun tvKey(tv: DiscoveredTv): String {
        val mac = tv.macAddress?.trim()?.takeIf { it.isNotBlank() }
        return mac ?: "${tv.platform.name}_${tv.ip.trim()}"
    }

    fun getPairingSecret(host: String): String? = prefs.getString("pair_$host", null)

    fun savePairingSecret(host: String, secret: String) {
        prefs.edit().putString("pair_$host", secret).apply()
    }

    fun getMacAddress(host: String): String? = prefs.getString("mac_$host", null)

    fun saveMacAddress(host: String, mac: String) {
        val clean = mac.trim().lowercase()
        if (clean.isNotBlank()) {
            prefs.edit().putString("mac_$host", clean).apply()
        }
    }

    fun forgetConnection(host: String?) {
        prefs.edit().apply {
            remove("pinned_ip")
            remove("pinned_platform")
            remove("pinned_name")
            remove("pinned_mac")
            remove("pinned_control_port")
            remove("pinned_supports_receiver")
            if (!host.isNullOrBlank()) {
                remove("pair_$host")
                remove("mac_$host")
            }
            apply()
        }
    }

    fun hasCustomShortcuts(tvKey: String): Boolean = prefs.contains("shortcuts_$tvKey")

    fun hasCachedApps(tvKey: String): Boolean = prefs.contains("apps_$tvKey")

    fun getShortcuts(tvKey: String?, platform: TvPlatform): List<AppShortcut> {
        if (tvKey == null) return DefaultAppShortcuts.forPlatform(platform)
        val raw = prefs.getString("shortcuts_$tvKey", null)
        if (raw != null) {
            return runCatching {
                CytvProtocolCodec.json.decodeFromString<List<AppShortcut>>(raw)
            }.getOrDefault(DefaultAppShortcuts.forPlatform(platform))
        }
        val cachedApps = getDiscoveredApps(tvKey)
        if (cachedApps.isNotEmpty()) return cachedApps.take(6)
        return DefaultAppShortcuts.forPlatform(platform)
    }

    fun saveShortcuts(tvKey: String?, shortcuts: List<AppShortcut>) {
        val key = if (tvKey != null) "shortcuts_$tvKey" else "shortcuts_json"
        val encoded = CytvProtocolCodec.json.encodeToString(shortcuts)
        prefs.edit().putString(key, encoded).apply()
    }

    fun getDiscoveredApps(tvKey: String?): List<AppShortcut> {
        if (tvKey == null) return emptyList()
        val raw = prefs.getString("apps_$tvKey", null) ?: return emptyList()
        return runCatching {
            CytvProtocolCodec.json.decodeFromString<List<AppShortcut>>(raw)
        }.getOrDefault(emptyList())
    }

    fun saveDiscoveredApps(tvKey: String?, apps: List<AppShortcut>) {
        if (tvKey == null) return
        val encoded = CytvProtocolCodec.json.encodeToString(apps)
        prefs.edit().putString("apps_$tvKey", encoded).apply()
    }
}
