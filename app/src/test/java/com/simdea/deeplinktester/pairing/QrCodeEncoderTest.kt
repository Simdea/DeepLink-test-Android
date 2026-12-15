package com.simdea.deeplinktester.pairing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QrCodeEncoderTest {

    @Test
    fun `encode generates valid QR matrix with finder patterns and timing patterns`() {
        val matrix = QrCodeEncoder.encode("ws://192.168.1.42:8765?pin=123456")

        // 33 bytes fits in Version 3 (29x29) at ECC Level M
        assertEquals(29, matrix.size)

        // Top-left 7x7 finder outer ring and 3x3 center must be dark
        for (i in 0 until 7) {
            assertTrue(matrix.isDark(0, i))
            assertTrue(matrix.isDark(6, i))
            assertTrue(matrix.isDark(i, 0))
            assertTrue(matrix.isDark(i, 6))
        }
        assertTrue(matrix.isDark(3, 3))
        assertFalse(matrix.isDark(1, 1))

        // Top-right and bottom-left finder corners
        assertTrue(matrix.isDark(0, matrix.size - 1))
        assertTrue(matrix.isDark(matrix.size - 1, 0))

        // Dark module at (size - 8, 8)
        assertTrue(matrix.isDark(matrix.size - 8, 8))

        // Timing pattern along row 6
        assertTrue(matrix.isDark(6, 8))
        assertFalse(matrix.isDark(6, 9))
        assertTrue(matrix.isDark(6, 10))
    }

    @Test
    fun `encode scales up version for longer payloads`() {
        val longUrl = "ws://192.168.100.200:54321?pin=998877&device=pixel-test-bench-01"
        val matrix = QrCodeEncoder.encode(longUrl)
        assertTrue(matrix.size >= 33)
    }
}
