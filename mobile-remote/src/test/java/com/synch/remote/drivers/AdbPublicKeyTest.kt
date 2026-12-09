package com.synch.remote.drivers

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import javax.crypto.Cipher

class AdbPublicKeyTest {

    @Test
    fun encodeAdbPublicKey_produces524ByteLittleEndianStruct() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val pub = kp.public as RSAPublicKey

        val encoded = AdbTcpSession.encodeAdbPublicKey(pub)
        assertEquals(524, encoded.size)

        val buf = ByteBuffer.wrap(encoded).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, buf.int) // modulus_size_words

        val n0inv = buf.int
        val nBytesLe = ByteArray(256).also { buf.get(it) }
        val rrBytesLe = ByteArray(256).also { buf.get(it) }
        val exponent = buf.int

        assertEquals(pub.publicExponent.toInt(), exponent)

        val decodedN = BigInteger(1, nBytesLe.reversedArray())
        assertEquals(pub.modulus, decodedN)

        val expectedRr = BigInteger.ONE.shiftLeft(4096).mod(pub.modulus)
        val decodedRr = BigInteger(1, rrBytesLe.reversedArray())
        assertEquals(expectedRr, decodedRr)

        val r32 = BigInteger.ONE.shiftLeft(32)
        val expectedN0Inv = r32.subtract(pub.modulus.modInverse(r32)).toInt()
        assertEquals(expectedN0Inv, n0inv)
    }

    @Test
    fun rawSha1DigestInfoSignature_roundTripsWithPublicKey() {
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val token = ByteArray(20) { (it + 1).toByte() }
        val prefix = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )
        val digestInfo = prefix + token

        val sig = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
            init(Cipher.ENCRYPT_MODE, kp.private)
            doFinal(digestInfo)
        }
        val decrypted = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
            init(Cipher.DECRYPT_MODE, kp.public)
            doFinal(sig)
        }
        assertArrayEquals(digestInfo, decrypted)
    }
}
