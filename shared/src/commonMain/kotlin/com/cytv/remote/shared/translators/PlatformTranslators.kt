package com.cytv.remote.shared.translators

import com.cytv.remote.shared.driver.PointerAction
import com.cytv.remote.shared.driver.RemoteKey
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

sealed class LiveDiffOp {
    data class Backspace(val count: Int) : LiveDiffOp()
    data class Insert(val text: String) : LiveDiffOp()
}

object PlatformTranslators {
    private val BASE64_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun encodeBase64(input: String): String {
        val bytes = input.encodeToByteArray()
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xFF
            val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xFF else 0
            out.append(BASE64_CHARS[b0 ushr 2])
            out.append(BASE64_CHARS[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            out.append(if (i + 1 < bytes.size) BASE64_CHARS[((b1 and 0x0F) shl 2) or (b2 ushr 6)] else '=')
            out.append(if (i + 2 < bytes.size) BASE64_CHARS[b2 and 0x3F] else '=')
            i += 3
        }
        return out.toString()
    }

    fun urlEncode(value: String): String {
        val out = StringBuilder()
        for (byte in value.encodeToByteArray()) {
            val c = byte.toInt() and 0xFF
            val isSafe = (c in 'a'.code..'z'.code) ||
                (c in 'A'.code..'Z'.code) ||
                (c in '0'.code..'9'.code) ||
                c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code
            if (isSafe) {
                out.append(c.toChar())
            } else {
                out.append('%')
                out.append("0123456789ABCDEF"[c ushr 4])
                out.append("0123456789ABCDEF"[c and 0x0F])
            }
        }
        return out.toString()
    }

    /**
     * POSIX-safe single-quote escaping for ADB shell / kdb shell commands.
     */
    fun escapePosixShellArg(raw: String): String {
        if (raw.isEmpty()) return "''"
        return "'" + raw.replace("'", "'\"'\"'") + "'"
    }

    /**
     * Escapes text for `adb shell input text <arg>`, handling spaces (`%s`) and shell metacharacters.
     */
    fun escapeAdbInputText(raw: String): String {
        val sb = StringBuilder()
        for (ch in raw) {
            when (ch) {
                ' ' -> sb.append("%s")
                '\\', '"', '\'', '&', '|', ';', '<', '>', '(', ')', '$', '`', '*', '?', '~', '#' -> {
                    sb.append('\\').append(ch)
                }
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun computeLiveDiff(previous: String, next: String): List<LiveDiffOp> {
        var prefix = 0
        val minLen = minOf(previous.length, next.length)
        while (prefix < minLen && previous[prefix] == next[prefix]) {
            prefix++
        }
        val ops = mutableListOf<LiveDiffOp>()
        val deleteCount = previous.length - prefix
        if (deleteCount > 0) {
            ops += LiveDiffOp.Backspace(deleteCount)
        }
        val inserted = next.substring(prefix)
        if (inserted.isNotEmpty()) {
            ops += LiveDiffOp.Insert(inserted)
        }
        return ops
    }

    // --- Android TV / Fire OS ADB Translators ---

    fun toAndroidKeyCode(key: RemoteKey): Int = when (key) {
        RemoteKey.POWER -> 26
        RemoteKey.UP -> 19
        RemoteKey.DOWN -> 20
        RemoteKey.LEFT -> 21
        RemoteKey.RIGHT -> 22
        RemoteKey.OK -> 23
        RemoteKey.BACK -> 4
        RemoteKey.HOME -> 3
        RemoteKey.MENU -> 82
        RemoteKey.VOL_UP -> 24
        RemoteKey.VOL_DOWN -> 25
        RemoteKey.MUTE -> 164
        RemoteKey.REWIND -> 89
        RemoteKey.PLAY_PAUSE -> 85
        RemoteKey.FAST_FORWARD -> 90
        RemoteKey.CHANNEL_UP -> 166
        RemoteKey.CHANNEL_DOWN -> 167
        RemoteKey.SEARCH -> 84
        RemoteKey.VOICE -> 231
    }

    fun buildSmartTubeSearchCommand(query: String, packageName: String = "com.teamsmart.videomanager.tv"): String {
        val encoded = urlEncode(query.trim())
        val escapedArg = escapePosixShellArg(query.trim())
        return "am start -n $packageName/com.liskovsoft.smartyoutubetv2.tv.ui.main.SplashActivity " +
            "-a android.intent.action.SEARCH --es query $escapedArg || " +
            "am start -a android.intent.action.VIEW -d 'https://www.youtube.com/results?search_query=$encoded' $packageName"
    }

    fun buildYouTubeSearchCommand(query: String, packageName: String = "com.google.android.youtube.tv"): String {
        val encoded = urlEncode(query.trim())
        return "am start -a android.intent.action.VIEW -d 'https://www.youtube.com/results?search_query=$encoded' $packageName"
    }

    fun buildGlobalSearchCommand(query: String): String {
        val escaped = escapePosixShellArg(query.trim())
        return "am start -a android.intent.action.SEARCH --es query $escaped"
    }

    // --- Roku ECP Translators ---

    fun toRokuKeyName(key: RemoteKey): String = when (key) {
        RemoteKey.POWER -> "Power"
        RemoteKey.UP -> "Up"
        RemoteKey.DOWN -> "Down"
        RemoteKey.LEFT -> "Left"
        RemoteKey.RIGHT -> "Right"
        RemoteKey.OK -> "Select"
        RemoteKey.BACK -> "Back"
        RemoteKey.HOME -> "Home"
        RemoteKey.MENU -> "Info"
        RemoteKey.VOL_UP -> "VolumeUp"
        RemoteKey.VOL_DOWN -> "VolumeDown"
        RemoteKey.MUTE -> "VolumeMute"
        RemoteKey.REWIND -> "Rev"
        RemoteKey.PLAY_PAUSE -> "Play"
        RemoteKey.FAST_FORWARD -> "Fwd"
        RemoteKey.CHANNEL_UP -> "ChannelUp"
        RemoteKey.CHANNEL_DOWN -> "ChannelDown"
        RemoteKey.SEARCH -> "Search"
        RemoteKey.VOICE -> "Search"
    }

    fun toRokuKeypressPath(key: RemoteKey, isLongPress: Boolean = false): String {
        val prefix = if (isLongPress) "keydown" else "keypress"
        return "/$prefix/${toRokuKeyName(key)}"
    }

    fun encodeRokuLiteralPaths(text: String): List<String> = text.map { ch ->
        "/keypress/Lit_${urlEncode(ch.toString())}"
    }

    fun buildRokuSearchBrowsePath(query: String): String =
        "/search/browse?keyword=${urlEncode(query.trim())}"

    fun buildRokuLaunchPath(channelId: String): String =
        "/launch/${urlEncode(channelId)}"

    // --- Samsung Tizen Remote Control WS Translators ---

    fun toTizenKeyCode(key: RemoteKey): String = when (key) {
        RemoteKey.POWER -> "KEY_POWER"
        RemoteKey.UP -> "KEY_UP"
        RemoteKey.DOWN -> "KEY_DOWN"
        RemoteKey.LEFT -> "KEY_LEFT"
        RemoteKey.RIGHT -> "KEY_RIGHT"
        RemoteKey.OK -> "KEY_ENTER"
        RemoteKey.BACK -> "KEY_RETURN"
        RemoteKey.HOME -> "KEY_HOME"
        RemoteKey.MENU -> "KEY_MENU"
        RemoteKey.VOL_UP -> "KEY_VOLUP"
        RemoteKey.VOL_DOWN -> "KEY_VOLDOWN"
        RemoteKey.MUTE -> "KEY_MUTE"
        RemoteKey.REWIND -> "KEY_REWIND"
        RemoteKey.PLAY_PAUSE -> "KEY_PLAY_PAUSE"
        RemoteKey.FAST_FORWARD -> "KEY_FF"
        RemoteKey.CHANNEL_UP -> "KEY_CHUP"
        RemoteKey.CHANNEL_DOWN -> "KEY_CHDOWN"
        RemoteKey.SEARCH -> "KEY_SEARCH"
        RemoteKey.VOICE -> "KEY_VOICE"
    }

    fun buildTizenKeyPayload(key: RemoteKey, isLongPress: Boolean = false): String {
        val cmd = if (isLongPress) "Press" else "Click"
        return buildJsonObject {
            put("method", "ms.remote.control")
            put("params", buildJsonObject {
                put("Cmd", cmd)
                put("DataOfCmd", toTizenKeyCode(key))
                put("Option", "false")
                put("TypeOfRemote", "SendRemoteKey")
            })
        }.toString()
    }

    fun buildTizenTextPayload(text: String): String = buildJsonObject {
        put("method", "ms.remote.control")
        put("params", buildJsonObject {
            put("Cmd", encodeBase64(text))
            put("DataOfCmd", "base64")
            put("TypeOfRemote", "SendInputString")
        })
    }.toString()

    fun buildTizenLaunchPayload(appId: String, metaTag: String = ""): String = buildJsonObject {
        put("method", "ms.channel.emit")
        put("params", buildJsonObject {
            put("event", "ed.apps.launch")
            put("to", "host")
            put("data", buildJsonObject {
                put("appId", appId)
                put("action_type", "NATIVE_LAUNCH")
                if (metaTag.isNotEmpty()) put("metaTag", metaTag)
            })
        })
    }.toString()

    // --- LG webOS SSAP Translators ---

    fun toWebOsButtonName(key: RemoteKey): String = when (key) {
        RemoteKey.POWER -> "POWER"
        RemoteKey.UP -> "UP"
        RemoteKey.DOWN -> "DOWN"
        RemoteKey.LEFT -> "LEFT"
        RemoteKey.RIGHT -> "RIGHT"
        RemoteKey.OK -> "ENTER"
        RemoteKey.BACK -> "BACK"
        RemoteKey.HOME -> "HOME"
        RemoteKey.MENU -> "MENU"
        RemoteKey.VOL_UP -> "VOLUMEUP"
        RemoteKey.VOL_DOWN -> "VOLUMEDOWN"
        RemoteKey.MUTE -> "MUTE"
        RemoteKey.REWIND -> "REWIND"
        RemoteKey.PLAY_PAUSE -> "PLAY"
        RemoteKey.FAST_FORWARD -> "FASTFORWARD"
        RemoteKey.CHANNEL_UP -> "CHANNELUP"
        RemoteKey.CHANNEL_DOWN -> "CHANNELDOWN"
        RemoteKey.SEARCH -> "SEARCH"
        RemoteKey.VOICE -> "VOICE"
    }

    fun buildWebOsRequest(id: String, uri: String, payload: JsonObject? = null): String = buildJsonObject {
        put("id", id)
        put("type", "request")
        put("uri", uri)
        if (payload != null) put("payload", payload)
    }.toString()

    fun buildWebOsRegisterPayload(clientKey: String?): String = buildJsonObject {
        put("id", "register_0")
        put("type", "register")
        put("payload", buildJsonObject {
            put("forcePairing", false)
            put("pairingType", "PROMPT")
            if (!clientKey.isNullOrBlank()) {
                put("client-key", clientKey)
            }
            put("manifest", buildJsonObject {
                put("manifestVersion", 1)
                put("appVersion", "1.0.0")
                put("signed", buildJsonObject {
                    put("created", "20260101")
                    put("appId", "com.cytv.remote")
                    put("vendorId", "com.cytv")
                })
                put("permissions", kotlinx.serialization.json.JsonArray(listOf(
                    JsonPrimitive("LAUNCH"),
                    JsonPrimitive("LAUNCH_WEBAPP"),
                    JsonPrimitive("CONTROL_AUDIO"),
                    JsonPrimitive("CONTROL_POWER"),
                    JsonPrimitive("CONTROL_INPUT_TEXT"),
                    JsonPrimitive("CONTROL_MOUSE_AND_KEYBOARD"),
                    JsonPrimitive("CONTROL_INPUT_MEDIA_PLAYBACK")
                )))
            })
        })
    }.toString()

    fun buildWebOsPointerCommand(dx: Float, dy: Float, action: PointerAction): String = when (action) {
        PointerAction.MOVE -> "type:move\ndx:${dx.toInt()}\ndy:${dy.toInt()}\ndown:0\n\n"
        PointerAction.CLICK -> "type:click\n\n"
        PointerAction.RIGHT_CLICK -> "type:button\nname:BACK\n\n"
        PointerAction.SCROLL_UP -> "type:scroll\ndx:0\ndy:1\n\n"
        PointerAction.SCROLL_DOWN -> "type:scroll\ndx:0\ndy:-1\n\n"
    }

    // --- Hisense VIDAA RemoteNow MQTT Translators ---

    fun toVidaaKeyPayload(key: RemoteKey): String = when (key) {
        RemoteKey.POWER -> "KEY_POWER"
        RemoteKey.UP -> "KEY_UP"
        RemoteKey.DOWN -> "KEY_DOWN"
        RemoteKey.LEFT -> "KEY_LEFT"
        RemoteKey.RIGHT -> "KEY_RIGHT"
        RemoteKey.OK -> "KEY_OK"
        RemoteKey.BACK -> "KEY_RETURNS"
        RemoteKey.HOME -> "KEY_HOME"
        RemoteKey.MENU -> "KEY_MENU"
        RemoteKey.VOL_UP -> "KEY_VOLUMEUP"
        RemoteKey.VOL_DOWN -> "KEY_VOLUMEDOWN"
        RemoteKey.MUTE -> "KEY_MUTE"
        RemoteKey.REWIND -> "KEY_REWIND"
        RemoteKey.PLAY_PAUSE -> "KEY_PLAY"
        RemoteKey.FAST_FORWARD -> "KEY_FASTFORWARD"
        RemoteKey.CHANNEL_UP -> "KEY_CHANNELUP"
        RemoteKey.CHANNEL_DOWN -> "KEY_CHANNELDOWN"
        RemoteKey.SEARCH -> "KEY_SEARCH"
        RemoteKey.VOICE -> "KEY_VOICE"
    }

    fun buildVidaaKeyTopic(clientId: String): String =
        "/remoteapp/tv/remote_service/$clientId/actions/sendkey"

    fun buildVidaaTextTopic(clientId: String): String =
        "/remoteapp/tv/remote_service/$clientId/actions/sendstring"

    fun buildVidaaLaunchPayload(appId: String): String = buildJsonObject {
        put("appId", appId)
        put("name", appId)
        put("url", appId)
    }.toString()

    // --- Apple tvOS AirPlay 2 & Companion Translators ---

    fun buildAirPlayPlayBody(mediaUrl: String, startPosition: Double = 0.0): String =
        "Content-Location: $mediaUrl\nStart-Position: $startPosition\n"

    fun toTvOsHidUsage(key: RemoteKey): Pair<Int, Int> = when (key) {
        // HID UsagePage 0x0C (Consumer) or 0x07 (Keyboard), UsageID
        RemoteKey.UP -> 0x0C to 0x008C
        RemoteKey.DOWN -> 0x0C to 0x008D
        RemoteKey.LEFT -> 0x0C to 0x008E
        RemoteKey.RIGHT -> 0x0C to 0x008F
        RemoteKey.OK -> 0x0C to 0x0041
        RemoteKey.BACK -> 0x0C to 0x0086
        RemoteKey.HOME -> 0x0C to 0x0040
        RemoteKey.MENU -> 0x0C to 0x0040
        RemoteKey.PLAY_PAUSE -> 0x0C to 0x00CD
        RemoteKey.REWIND -> 0x0C to 0x00B4
        RemoteKey.FAST_FORWARD -> 0x0C to 0x00B3
        RemoteKey.VOL_UP -> 0x0C to 0x00E9
        RemoteKey.VOL_DOWN -> 0x0C to 0x00EA
        RemoteKey.MUTE -> 0x0C to 0x00E2
        RemoteKey.POWER -> 0x0C to 0x0030
        RemoteKey.SEARCH -> 0x0C to 0x0221
        RemoteKey.VOICE -> 0x0C to 0x00CF
        RemoteKey.CHANNEL_UP -> 0x0C to 0x009C
        RemoteKey.CHANNEL_DOWN -> 0x0C to 0x009D
    }

    // --- Amazon Vega OS (Kepler) Translators ---

    fun buildVegaKdbKeyCommand(key: RemoteKey): String {
        val androidCode = toAndroidKeyCode(key)
        return "kdb shell input keyevent $androidCode"
    }
}
