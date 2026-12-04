package com.cytv.remote.ui

import android.content.Context
import com.cytv.remote.shared.driver.AppShortcut
import com.cytv.remote.shared.driver.DefaultAppShortcuts
import com.cytv.remote.shared.protocol.CytvProtocolCodec
import com.cytv.remote.shared.protocol.TvPlatform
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

    fun getPairingSecret(host: String): String? = prefs.getString("pair_$host", null)

    fun savePairingSecret(host: String, secret: String) {
        prefs.edit().putString("pair_$host", secret).apply()
    }

    fun getShortcuts(): List<AppShortcut> {
        val raw = prefs.getString("shortcuts_json", null) ?: return DefaultAppShortcuts.defaults
        return runCatching {
            CytvProtocolCodec.json.decodeFromString<List<AppShortcut>>(raw)
        }.getOrDefault(DefaultAppShortcuts.defaults)
    }

    fun saveShortcuts(shortcuts: List<AppShortcut>) {
        val encoded = CytvProtocolCodec.json.encodeToString(shortcuts)
        prefs.edit().putString("shortcuts_json", encoded).apply()
    }
}
