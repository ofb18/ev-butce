package com.omer.obdariza

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdParserTest {

    @Test
    fun decode() {
        assertEquals("P0133", ObdParser.decodeDtc(0x01, 0x33))
        assertEquals("P0300", ObdParser.decodeDtc(0x03, 0x00))
        assertEquals("C0035", ObdParser.decodeDtc(0x40, 0x35))
        assertEquals("U0100", ObdParser.decodeDtc(0xC1, 0x00))
        assertEquals("P242F", ObdParser.decodeDtc(0x24, 0x2F))
    }

    @Test
    fun canSingleFrame() {
        assertEquals(listOf("P0133", "P0420"), ObdParser.parseDtcs("43020133 0420\r\r", 0x03, true))
    }

    @Test
    fun canNoCodes() {
        assertEquals(emptyList<String>(), ObdParser.parseDtcs("4300\r", 0x03, true))
    }

    @Test
    fun canMultiFrame() {
        val raw = "00A\r0:43040133010C\r1:03000420AAAAAA\r"
        assertEquals(listOf("P0133", "P010C", "P0300", "P0420"), ObdParser.parseDtcs(raw, 0x03, true))
    }

    @Test
    fun canTwoEcus() {
        val raw = "SEARCHING...\r4301 0300\r470101 33\r4301 0171\r"
        assertEquals(listOf("P0300", "P0171"), ObdParser.parseDtcs(raw, 0x03, true))
    }

    @Test
    fun nonCanPadded() {
        val raw = "43 01 33 03 00 00 00\r43 04 20 00 00 00 00\r"
        assertEquals(listOf("P0133", "P0300", "P0420"), ObdParser.parseDtcs(raw, 0x03, false))
    }

    @Test
    fun pendingMode() {
        assertEquals(listOf("P0171"), ObdParser.parseDtcs("47010171", 0x07, true))
    }

    @Test
    fun noData() {
        assertEquals(emptyList<String>(), ObdParser.parseDtcs("NO DATA", 0x0A, true))
    }

    @Test
    fun mil() {
        assertEquals(Pair(true, 2), ObdParser.parseMilStatus("41 01 82 07 E5 00"))
        assertEquals(Pair(false, 0), ObdParser.parseMilStatus("410100076500"))
    }

    @Test
    fun protocol() {
        assertTrue(ObdParser.isCanProtocol("A6"))
        assertTrue(ObdParser.isCanProtocol("8"))
        assertFalse(ObdParser.isCanProtocol("A3"))
        assertFalse(ObdParser.isCanProtocol("5"))
    }
}
