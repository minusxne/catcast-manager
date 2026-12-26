package dev.minusone.catcast.manager

import com.sun.net.httpserver.HttpServer
import dev.minusone.catcast.manager.cast.CastRemote
import dev.minusone.catcast.manager.device.DeviceInfo
import dev.minusone.catcast.manager.device.Eureka
import dev.minusone.catcast.manager.device.EurekaException
import dev.minusone.catcast.manager.device.WifiNetwork
import dev.minusone.catcast.manager.device.asSpki
import dev.minusone.catcast.manager.device.encryptPassword
import dev.minusone.catcast.manager.device.reflects
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.Cipher

class ProtocolTest {
    private val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val x509 = pair.public.encoded
    private val bare = x509.copyOfRange(24, x509.size) // a 2048-bit key's envelope is always 24 bytes
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val requests = mutableListOf<Pair<String, String>>()
    private val answers = mutableMapOf<String, Pair<Int, String>>()

    private fun api(): Eureka {
        server.createContext("/") { x ->
            val path = x.requestURI.path.removePrefix("/setup/")
            requests += "${x.requestMethod} $path" to x.requestBody.readBytes().decodeToString()
            val (status, body) = answers[path] ?: (200 to "")
            x.sendResponseHeaders(status, body.length.toLong().takeIf { it > 0 } ?: -1)
            if (body.isNotEmpty()) x.responseBody.write(body.toByteArray())
            x.close()
        }
        server.start()
        return Eureka("127.0.0.1", server.address.port)
    }

    @After fun stop() = server.stop(0)

    private fun decrypt(text: String) = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
        init(Cipher.DECRYPT_MODE, pair.private)
        doFinal(Base64.getDecoder().decode(text)).decodeToString()
    }

    @Test fun `encrypts with a bare key, which is what Chromecasts send, and with a wrapped one`() {
        assertEquals(0x02, bare[4].toInt())
        assertArrayEquals(x509, asSpki(bare))
        assertArrayEquals(x509, asSpki(x509))
        for (key in listOf(bare, x509)) assertEquals("pässword 123", decrypt(encryptPassword("pässword 123", Base64.getEncoder().encodeToString(key))))
    }

    @Test fun `joins a protected network with the exact fields the device expects`() = runBlocking {
        val api = api()
        api.connectWifi(WifiNetwork("home", 7, 4), "hunter22", Base64.getEncoder().encodeToString(bare))
        api.saveWifi()
        assertEquals(listOf("POST connect_wifi", "POST save_wifi"), requests.map { it.first })
        val join = JSONObject(requests[0].second)
        assertEquals(setOf("ssid", "wpa_auth", "wpa_cipher", "enc_passwd"), join.keys().asSequence().toSet())
        assertEquals("home", join.getString("ssid"))
        assertEquals(7, join.getInt("wpa_auth"))
        assertEquals(4, join.getInt("wpa_cipher"))
        assertEquals("hunter22", decrypt(join.getString("enc_passwd")))
        assertTrue(JSONObject(requests[1].second).getBoolean("keep_hotspot_until_connected"))
    }

    @Test fun `sends no password for an open network`() = runBlocking {
        api().connectWifi(WifiNetwork("cafe", 0, 0), "ignored", "")
        assertEquals("", JSONObject(requests.single().second).getString("enc_passwd"))
    }

    @Test fun `reports a refusal instead of trying another address`() = runBlocking {
        answers["scan_wifi"] = 404 to "nope"
        val error = runCatching { api().startScan() }.exceptionOrNull() as EurekaException
        assertEquals(404, error.status)
        assertEquals(1, requests.size)
    }

    @Test fun `lists each network once, strongest first`() {
        val list = WifiNetwork.parse(JSONArray("""[
            {"ssid":"b","signal_level":-70,"wpa_auth":7,"wpa_cipher":4},{"ssid":"a","signal_level":-80,"wpa_auth":0,"wpa_cipher":0},
            {"ssid":"b","signal_level":-50,"wpa_auth":7,"wpa_cipher":4},{"ssid":"","signal_level":-10}]"""))
        assertEquals(listOf("b" to -50, "a" to -80), list.map { it.ssid to it.signal })
        assertTrue(list[1].open)
    }

    @Test fun `reads both shapes of device info`() {
        val flat = DeviceInfo(JSONObject("""{"name":"TV","mac_address":"AA","ssid":"home","signal_level":-60,"connected":true,"public_key":"K","time_format":2,"wpa_id":0}"""))
        val sections = DeviceInfo(JSONObject("""{"name":"TV","device_info":{"mac_address":"AA","public_key":"K"},"wifi":{"ssid":"home","signal_level":-60,"wpa_id":0},"net":{"online":true},"settings":{"time_format":2}}"""))
        for (i in listOf(flat, sections)) {
            assertEquals(listOf("TV", "AA", "home", "K"), listOf(i.name, i.mac, i.ssid, i.publicKey))
            assertEquals(-60, i.signal?.toInt())
            assertTrue(i.connected && i.use24Hour && i.wifiId == 0)
        }
    }

    @Test fun `notices when a change was ignored`() {
        val info = DeviceInfo(JSONObject("""{"name":"TV","settings":{"time_format":1},"opt_in":{"stats":false}}"""))
        assertTrue(info.reflects(JSONObject("""{"name":"TV","opt_in":{"stats":false}}""")))
        assertFalse(info.reflects(JSONObject("""{"settings":{"time_format":2}}""")))
        assertFalse(info.reflects(JSONObject("""{"settings":{"timezone":"Europe/London"}}""")))
    }

    @Test fun `treats the screensaver as nothing playing`() {
        val idle = CastRemote.parse(JSONObject("""{"applications":[{"appId":"E8C28D3C","isIdleScreen":true}],"volume":{"level":0.5,"muted":false}}"""))
        assertNull(idle.app)
        assertEquals(0.5f, idle.volume)
        val playing = CastRemote.parse(JSONObject("""{"applications":[{"appId":"X","displayName":"YouTube","sessionId":"s"}],"volume":{"controlType":"fixed","level":1}}"""))
        assertEquals("YouTube" to "s", playing.app to playing.session)
        assertNull(playing.volume)
    }
}
