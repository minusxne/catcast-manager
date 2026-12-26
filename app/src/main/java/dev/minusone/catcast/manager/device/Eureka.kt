package dev.minusone.catcast.manager.device

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLConnection
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

class EurekaException(message: String, val status: Int = 0, cause: Throwable? = null) : IOException(message, cause) {
    /** Newer firmware only takes changes signed by the Google account that set it up. */
    val locked get() = status == 401 || status == 403
}

/**
 * The HTTP API every Chromecast serves about itself ("Eureka" was the first one's codename).
 * [open] decides which network the calls go through; setup has to pin them to the Chromecast's own Wi-Fi.
 */
class Eureka(
    val host: String,
    private val httpPort: Int = 8008,
    private val open: (URL) -> URLConnection = URL::openConnection,
) {
    /** Old firmware answers on plain HTTP; new firmware only on HTTPS. Found out on the first call. */
    @Volatile private var base = "http://$host:$httpPort"

    suspend fun info() = DeviceInfo(get("eureka_info?params=name,build_info,device_info,net,wifi,setup,settings,opt_in&options=detail").asObject())

    /** The unsectioned form, which is the one that carries the key and the join progress in setup mode. */
    suspend fun setupInfo() = DeviceInfo(get("eureka_info?options=detail").asObject())

    suspend fun change(settings: JSONObject) { call("set_eureka_info", settings) }

    suspend fun startScan() { call("scan_wifi", JSONObject()) }
    suspend fun scanResults() = WifiNetwork.parse(get("scan_results").asArray())
    suspend fun savedNetworks() = WifiNetwork.parse(get("configured_networks").asArray())
    suspend fun forgetNetwork(id: Int) { call("forget_wifi", JSONObject().put("wpa_id", id)) }

    suspend fun connectWifi(network: WifiNetwork, password: String, publicKey: String) {
        call("connect_wifi", JSONObject()
            .put("ssid", network.ssid)
            .put("wpa_auth", network.auth)
            .put("wpa_cipher", network.cipher)
            .put("enc_passwd", if (network.open) "" else encryptPassword(password, publicKey)))
    }

    /** Makes the join permanent. Lives on the HTTP port even on firmware that has moved everything else to HTTPS. */
    suspend fun saveWifi() {
        call("save_wifi", JSONObject().put("keep_hotspot_until_connected", true), "http://$host:$httpPort")
    }

    suspend fun locales() = choices("supported_locales", "locale")
    suspend fun timezones() = choices("supported_timezones", "timezone")

    suspend fun restart() { call("reboot", JSONObject().put("params", "now")) }
    suspend fun factoryReset() { call("reboot", JSONObject().put("params", "fdr")) }

    private suspend fun choices(path: String, key: String): List<Choice> {
        val list = get(path).asArray()
        return (0 until list.length()).map { list.getJSONObject(it) }.map { Choice(it.getString(key), it.optString("display_string", it.getString(key))) }
    }

    private suspend fun get(path: String) = call(path, null)

    private suspend fun call(path: String, body: JSONObject?, at: String = base): String = runInterruptible(Dispatchers.IO) {
        try {
            request(at, path, body)
        } catch (e: IOException) {
            // Refused or forbidden on HTTP: see whether this is a device that wants HTTPS.
            val worthRetrying = e !is EurekaException || e.locked
            if (!worthRetrying || at.startsWith("https") || at != base) throw e.readable()
            val https = "https://$host:8443"
            try {
                request(https, path, body).also { base = https }
            } catch (second: IOException) {
                throw (if (second is EurekaException) second else e).readable()
            }
        }
    }

    private fun IOException.readable() = this as? EurekaException ?: EurekaException("No answer from the Chromecast at $host", cause = this)

    private fun request(at: String, path: String, body: JSONObject?): String {
        val connection = open(URL("$at/setup/$path")) as HttpURLConnection
        if (connection is HttpsURLConnection) {
            connection.sslSocketFactory = trustingTls
            connection.setHostnameVerifier { _, _ -> true }
        }
        try {
            connection.connectTimeout = 4_000
            connection.readTimeout = 8_000
            connection.useCaches = false
            connection.setRequestProperty("Connection", "close")
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json")
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status = connection.responseCode
            if (status !in 200..299) throw EurekaException(
                if (status == 401 || status == 403) "This Chromecast's firmware only lets Google Home do that"
                else "The Chromecast refused ${path.substringBefore('?')} (HTTP $status)",
                status,
            )
            return connection.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            connection.disconnect()
        }
    }

    private fun String.asObject() = parse(this) as? JSONObject ?: throw EurekaException("The Chromecast sent something unreadable")
    private fun String.asArray() = parse(this) as? JSONArray ?: throw EurekaException("The Chromecast sent something unreadable")
    private fun parse(text: String) = runCatching { JSONTokener(text).nextValue() }.getOrNull()

    private companion object {
        /** The certificate is self-signed and regenerated often, so there is nothing to check it against. TLS 1.2 is all it speaks. */
        val trustingTls: SSLSocketFactory = SSLContext.getInstance("TLSv1.2").apply {
            init(null, arrayOf(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            }), SecureRandom())
        }.socketFactory
    }
}
