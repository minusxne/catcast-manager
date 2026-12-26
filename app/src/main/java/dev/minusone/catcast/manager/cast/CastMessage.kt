package dev.minusone.catcast.manager.cast

import java.io.ByteArrayOutputStream

/**
 * The one protobuf message the Cast v2 protocol uses (cast_channel.proto), encoded by hand
 * because six fields don't justify a protobuf runtime and code generator.
 */
internal data class CastMessage(val source: String, val destination: String, val namespace: String, val payload: String) {

    fun encode(): ByteArray = ByteArrayOutputStream().apply {
        write(1 shl 3); write(0)                    // protocol_version = CASTV2_1_0
        string(2, source)
        string(3, destination)
        string(4, namespace)
        write(5 shl 3); write(0)                    // payload_type = STRING
        string(6, payload)
    }.toByteArray()

    companion object {
        private const val VARINT = 0
        private const val FIXED64 = 1
        private const val BYTES = 2
        private const val FIXED32 = 5

        private fun ByteArrayOutputStream.string(field: Int, value: String) {
            val bytes = value.toByteArray()
            write((field shl 3) or BYTES)
            var n = bytes.size
            while (n > 0x7f) { write((n and 0x7f) or 0x80); n = n ushr 7 }
            write(n)
            write(bytes)
        }

        fun decode(data: ByteArray): CastMessage {
            val strings = HashMap<Int, String>()
            var pos = 0
            fun varint(): Long {
                var result = 0L
                var shift = 0
                while (true) {
                    require(pos < data.size && shift < 64) { "Truncated cast message" }
                    val b = data[pos++].toInt()
                    result = result or ((b and 0x7f).toLong() shl shift)
                    if (b and 0x80 == 0) return result
                    shift += 7
                }
            }
            while (pos < data.size) {
                val key = varint().toInt()
                when (key and 7) {
                    VARINT -> varint()
                    FIXED64 -> pos += 8
                    FIXED32 -> pos += 4
                    BYTES -> {
                        val len = varint()
                        require(len in 0..(data.size - pos).toLong()) { "Truncated cast message" }
                        strings[key ushr 3] = String(data, pos, len.toInt())
                        pos += len.toInt()
                    }
                    else -> error("Unknown protobuf wire type ${key and 7}")
                }
            }
            return CastMessage(strings[2].orEmpty(), strings[3].orEmpty(), strings[4].orEmpty(), strings[6].orEmpty())
        }
    }
}
