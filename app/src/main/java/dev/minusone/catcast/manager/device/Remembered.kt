package dev.minusone.catcast.manager.device

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** A Chromecast as it was last seen, so it can be put back the same way after a reset. */
class RememberedDevice(val mac: String, private val json: JSONObject) {
    val name: String get() = json.optString("name", "Chromecast")
    val host: String get() = json.optString("host")
    val ssid: String get() = json.optString("ssid")

    /** The part of `set_eureka_info` worth restoring: name, language, clock, switches. */
    val settings: JSONObject get() = json.optJSONObject("restore") ?: JSONObject()
}

/** Everything the app keeps: devices by MAC address, which survives a factory reset, and Wi-Fi passwords by network name. */
class Remembered(context: Context) {
    private val prefs = context.getSharedPreferences("remembered", Context.MODE_PRIVATE)

    fun devices(): List<RememberedDevice> = prefs.all.keys.filter { it.startsWith(DEVICE) }.mapNotNull { device(it.removePrefix(DEVICE)) }

    fun device(mac: String): RememberedDevice? =
        prefs.getString(DEVICE + mac, null)?.let { runCatching { RememberedDevice(mac, JSONObject(it)) }.getOrNull() }

    fun remember(host: String, info: DeviceInfo) {
        val mac = info.mac ?: return
        val json = JSONObject().put("name", info.name).put("host", host).put("ssid", info.ssid ?: "").put("restore", restorable(info))
        prefs.edit().putString(DEVICE + mac, json.toString()).apply()
    }

    fun forgetDevice(mac: String) = prefs.edit().remove(DEVICE + mac).apply()

    fun password(ssid: String): String? = prefs.getString(WIFI + ssid, null)?.let { runCatching { decrypt(it) }.getOrNull() }

    /** null forgets it. */
    fun rememberPassword(ssid: String, password: String?) = prefs.edit().apply {
        if (password == null) remove(WIFI + ssid) else putString(WIFI + ssid, encrypt(password))
    }.apply()

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()))
    }

    private fun decrypt(text: String): String {
        val bytes = Base64.getDecoder().decode(text)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV)) }
        return cipher.doFinal(bytes, IV, bytes.size - IV).decodeToString()
    }

    /** Lives in the phone's secure hardware; the app can use it but never read it. */
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
    }

    private companion object {
        const val DEVICE = "device:"
        const val WIFI = "wifi:"
        const val KEY = "wifi-passwords"
        const val IV = 12
    }
}

/** The switches shown in the app, by their name in `opt_in`. */
enum class Switch(val key: String, val label: String, val about: String, val capability: String? = null) {
    GUEST("opencast", "Guest mode", "People nearby can cast without joining your Wi-Fi", "opencast_supported"),
    STATS("stats", "Send usage data to Google", "Usage statistics and crash reports", "stats_supported"),
    HZ50("hdmi_prefer_50hz", "Prefer 50 Hz", "Smoother European TV, if your screen supports it", "hdmi_prefer_50hz_supported"),
}

internal fun restorable(info: DeviceInfo): JSONObject {
    val settings = JSONObject()
    info.locale?.let { settings.put("locale", it) }
    info.timezone?.let { settings.put("timezone", it) }
    settings.put("time_format", if (info.use24Hour) 2 else 1)
    val optIn = JSONObject()
    for (s in Switch.entries) info.optIn(s.key)?.let { optIn.put(s.key, it) }
    return JSONObject().put("name", info.name).put("settings", settings).put("opt_in", optIn)
}

/** Whether every value in [wanted] is now what the device reports. It answers 200 even to things it ignores. */
internal fun DeviceInfo.reflects(wanted: JSONObject, path: String = ""): Boolean = wanted.keys().asSequence().all { key ->
    val at = if (path.isEmpty()) key else "$path.$key"
    when (val v = wanted.get(key)) {
        is JSONObject -> reflects(v, at)
        else -> at(at)?.toString() == v.toString()
    }
}
