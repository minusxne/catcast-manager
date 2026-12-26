package dev.minusone.catcast.manager.cast

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** What the TV is doing. [volume] is null for devices whose volume can't be changed. */
data class CastState(val volume: Float?, val muted: Boolean, val app: String?, val detail: String?, val session: String?)

/** Volume, mute and "stop that" over Cast v2 (TLS, port 8009). Media controls are catcast's job, not this app's. */
class CastRemote(private val host: String) {
    private val _state = MutableStateFlow<CastState?>(null)

    /** null while not connected. */
    val state: StateFlow<CastState?> = _state
    @Volatile private var channel: CastChannel? = null
    private val requestIds = AtomicInteger()

    /** Stays connected, and reconnects, until cancelled. */
    suspend fun run() = withContext(Dispatchers.IO) {
        while (isActive) {
            runCatching { session() }
            _state.value = null
            delay(3_000)
        }
    }

    private suspend fun session() = coroutineScope {
        val closed = CompletableDeferred<Unit>()
        val c = CastChannel(host, 8009, ::onMessage) { closed.complete(Unit) }
        channel = c
        val heartbeat = launch {
            while (true) {
                delay(5_000)
                runCatching { send(NS_HEARTBEAT, JSONObject().put("type", "PING")) }.onFailure { c.close() }
            }
        }
        try {
            send(NS_CONNECTION, JSONObject().put("type", "CONNECT"))
            request(JSONObject().put("type", "GET_STATUS"))
            closed.await()
        } finally {
            heartbeat.cancel()
            channel = null
            c.close()
        }
    }

    suspend fun setVolume(level: Float) = request(JSONObject().put("type", "SET_VOLUME").put("volume", JSONObject().put("level", level.toDouble())))
    suspend fun setMuted(muted: Boolean) = request(JSONObject().put("type", "SET_VOLUME").put("volume", JSONObject().put("muted", muted)))
    suspend fun stopApp() {
        request(JSONObject().put("type", "STOP").put("sessionId", _state.value?.session ?: return))
    }

    private suspend fun request(body: JSONObject) = withContext(Dispatchers.IO) {
        send(NS_RECEIVER, body.put("requestId", requestIds.incrementAndGet()))
    }

    private fun send(namespace: String, body: JSONObject) {
        val c = channel ?: throw IOException("Not connected to the Chromecast")
        c.send(CastMessage("sender-manager", "receiver-0", namespace, body.toString()))
    }

    private fun onMessage(message: CastMessage) {
        val json = runCatching { JSONObject(message.payload) }.getOrNull() ?: return
        when (json.optString("type")) {
            "PING" -> runCatching { send(NS_HEARTBEAT, JSONObject().put("type", "PONG")) }
            "RECEIVER_STATUS" -> json.optJSONObject("status")?.let { _state.value = parse(it) }
        }
    }

    internal companion object {
        private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"

        /** The screensaver, which is an app like any other to the protocol. */
        private const val IDLE_SCREEN = "E8C28D3C"

        fun parse(status: JSONObject): CastState {
            val volume = status.optJSONObject("volume")
            val app = status.optJSONArray("applications")?.optJSONObject(0)
                ?.takeUnless { it.optBoolean("isIdleScreen") || it.optString("appId") == IDLE_SCREEN }
            return CastState(
                volume = volume?.takeIf { it.optString("controlType") != "fixed" && it.has("level") }?.optDouble("level")?.toFloat(),
                muted = volume?.optBoolean("muted") == true,
                app = app?.optString("displayName"),
                detail = app?.optString("statusText")?.takeIf { it.isNotBlank() && it != app.optString("displayName") },
                session = app?.optString("sessionId"),
            )
        }
    }
}
