package dev.minusone.catcast.manager.device

import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher

/** Encrypts a Wi-Fi password the way `connect_wifi` wants it: RSA PKCS#1 v1.5 with the device's own key, in base64. */
internal fun encryptPassword(password: String, publicKey: String): String {
    val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(asSpki(Base64.getMimeDecoder().decode(publicKey))))
    val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.ENCRYPT_MODE, key) }
    return Base64.getEncoder().encodeToString(cipher.doFinal(password.toByteArray()))
}

/**
 * Chromecasts hand out the bare PKCS#1 key (`SEQUENCE { modulus, exponent }`), which Java can't load.
 * This puts it in the X.509 envelope Java does know. A key that already has one is returned as it is.
 */
internal fun asSpki(der: ByteArray): ByteArray {
    require(der.size > 4 && der[0].toInt() == 0x30) { "Not an RSA public key" }
    val lengthBytes = if (der[1] < 0) der[1].toInt() and 0x7f else 0
    val firstElement = der[2 + lengthBytes].toInt()
    if (firstElement != 0x02) return der // starts with an algorithm name instead of the modulus: already X.509
    val rsaEncryption = byteArrayOf(0x30, 0x0d, 0x06, 0x09, 0x2a, 0x86.toByte(), 0x48, 0x86.toByte(), 0xf7.toByte(), 0x0d, 0x01, 0x01, 0x01, 0x05, 0x00)
    return tlv(0x30, rsaEncryption + tlv(0x03, byteArrayOf(0) + der))
}

private fun tlv(tag: Int, body: ByteArray): ByteArray {
    val n = body.size
    val length = when {
        n < 0x80 -> byteArrayOf(n.toByte())
        n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
        else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
    }
    return byteArrayOf(tag.toByte()) + length + body
}
