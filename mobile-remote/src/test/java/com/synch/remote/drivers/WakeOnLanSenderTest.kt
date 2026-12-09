package com.synch.remote.drivers

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class WakeOnLanSenderTest {

    @Test
    fun buildMagicPacket_produces102BytesWithHeaderAnd16MacRepetitions() {
        val macBytes = WakeOnLanSender.parseMacAddress("AA:BB:CC:11:22:33")
        val packet = WakeOnLanSender.buildMagicPacket(macBytes)

        assertEquals(102, packet.size)
        for (i in 0 until 6) {
            assertEquals(0xFF.toByte(), packet[i])
        }
        val expectedMac = byteArrayOf(
            0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(),
            0x11.toByte(), 0x22.toByte(), 0x33.toByte()
        )
        for (rep in 0 until 16) {
            val slice = packet.copyOfRange(6 + rep * 6, 6 + (rep + 1) * 6)
            assertArrayEquals("Mismatch at repetition $rep", expectedMac, slice)
        }
    }

    @Test
    fun parseMacAddress_acceptsHyphenFormat() {
        val macBytes = WakeOnLanSender.parseMacAddress("00-11-22-33-44-55")
        assertArrayEquals(
            byteArrayOf(0x00, 0x11, 0x22, 0x33, 0x44, 0x55),
            macBytes
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseMacAddress_rejectsInvalidFormat() {
        WakeOnLanSender.parseMacAddress("invalid-mac")
    }
}
