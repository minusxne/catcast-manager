package dev.minusone.catcast.manager.cast

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** TLS connection carrying length-prefixed [CastMessage]s. Blocking: call from an IO thread. */
internal class CastChannel(
    host: String,
    port: Int,
    private val onMessage: (CastMessage) -> Unit,
    private val onClosed: (Throwable?) -> Unit,
) : Closeable {
    private val socket: Socket
    private val out: DataOutputStream
    private val closed = AtomicBoolean()

    /** This machine's address as the Chromecast sees it. */
    val localAddress: InetAddress get() = socket.localAddress

    init {
        val plain = Socket()
        try {
            plain.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT)
            socket = tls.socketFactory.createSocket(plain, host, port, true)
            // The heartbeat makes the device talk every few seconds, so silence means it is gone.
            socket.soTimeout = SILENCE_TIMEOUT
            out = DataOutputStream(socket.getOutputStream().buffered())
            val input = DataInputStream(socket.getInputStream().buffered())
            thread(name = "cast-$host", isDaemon = true) { readLoop(input) }
        } catch (e: Exception) {
            plain.close()
            throw e
        }
    }

    fun send(message: CastMessage) {
        val bytes = message.encode()
        synchronized(out) {
            out.writeInt(bytes.size)
            out.write(bytes)
            out.flush()
        }
    }

    private fun readLoop(input: DataInputStream) {
        val failure = runCatching {
            while (true) {
                val size = input.readInt()
                if (size !in 0..MAX_MESSAGE) throw IOException("Bad cast message size $size")
                onMessage(CastMessage.decode(ByteArray(size).also(input::readFully)))
            }
        }.exceptionOrNull()
        val byUs = closed.getAndSet(true)
        runCatching { socket.close() }
        onClosed(if (byUs) null else failure)
    }

    override fun close() {
        closed.set(true)
        runCatching { socket.close() }
    }

    private companion object {
        const val CONNECT_TIMEOUT = 6_000
        const val SILENCE_TIMEOUT = 20_000
        const val MAX_MESSAGE = 1 shl 20

        // Chromecasts present a self-signed certificate that they regenerate every couple of days;
        // there is nothing to pin or verify without Google's device certificates.
        val tls: SSLContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
            }), SecureRandom())
        }
    }
}
