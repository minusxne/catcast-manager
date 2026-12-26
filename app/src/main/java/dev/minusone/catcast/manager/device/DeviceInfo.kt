package dev.minusone.catcast.manager.device

import org.json.JSONArray
import org.json.JSONObject

/**
 * What a Chromecast says about itself in `eureka_info`. The same facts sit in different places depending on
 * whether they were asked for by section (`params=`) or not, so every getter looks in both.
 */
class DeviceInfo(val json: JSONObject) {
    val name get() = text("name") ?: "Chromecast"
    val mac get() = text("device_info.mac_address", "mac_address")
    val firmware get() = text("build_info.cast_build_revision", "cast_build_revision", "build_info.system_build_number", "build_version")
    val model get() = text("device_info.model_name")
    val publicKey get() = text("public_key", "device_info.public_key")
    val ip get() = text("net.ip_address", "ip_address")
    val ssid get() = text("wifi.ssid", "ssid")
    val signal get() = (at("wifi.signal_level") ?: at("signal_level")) as? Number
    val wifiId get() = ((at("wifi.wpa_id") ?: at("wpa_id")) as? Number)?.toInt()
    val connected get() = (at("net.online") ?: at("connected")) == true
    val uptimeSeconds get() = ((at("device_info.uptime") ?: at("uptime")) as? Number)?.toLong()
    val locale get() = text("settings.locale", "locale")
    val timezone get() = text("settings.timezone", "timezone")
    val use24Hour get() = ((at("settings.time_format") ?: at("time_format")) as? Number)?.toInt() == 2

    /** null when this model doesn't have the switch. */
    fun optIn(key: String): Boolean? = at("opt_in.$key") as? Boolean

    fun can(capability: String) = at("device_info.capabilities.$capability") != false

    fun at(path: String): Any? = path.split('.').fold(json as Any?) { o, key -> (o as? JSONObject)?.opt(key) }

    private fun text(vararg paths: String) = paths.firstNotNullOfOrNull { (at(it) as? String)?.takeIf(String::isNotBlank) }
}

/** A Wi-Fi network as the Chromecast sees it. [auth] and [cipher] go back to it exactly as they came. */
data class WifiNetwork(val ssid: String, val auth: Int, val cipher: Int, val signal: Int? = null, val id: Int? = null) {
    val open get() = auth == OPEN
    val minPassword get() = when (auth) { OPEN -> 0; WPA2 -> 8; else -> 1 }

    companion object {
        const val OPEN = 0
        const val WPA2 = 7
        const val AES = 4

        /** Strongest first, one entry per name. */
        fun parse(list: JSONArray): List<WifiNetwork> = (0 until list.length()).mapNotNull { list.optJSONObject(it) }
            .map { n ->
                WifiNetwork(
                    ssid = n.optString("ssid"), auth = n.optInt("wpa_auth", WPA2), cipher = n.optInt("wpa_cipher", AES),
                    signal = n.optInt("signal_level", 0).takeIf { it != 0 }, id = n.optInt("wpa_id", -1).takeIf { it >= 0 },
                )
            }
            .filter { it.ssid.isNotEmpty() }
            .sortedByDescending { it.signal ?: -999 }
            .distinctBy { it.ssid }
    }
}

/** One row of a list the device offers: a language or a time zone. */
data class Choice(val value: String, val label: String)
