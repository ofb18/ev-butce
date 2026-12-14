package com.omer.obdariza

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun milSumsEcus() {
        assertEquals(Pair(true, 3), ObdParser.parseMilStatus("410101000000\r410182000000"))
    }

    @Test
    fun protocol() {
        assertEquals(true, ObdParser.detectCan("A6"))
        assertEquals(true, ObdParser.detectCan("8"))
        assertEquals(false, ObdParser.detectCan("A3"))
        assertEquals(false, ObdParser.detectCan("5"))
        assertEquals(true, ObdParser.detectCan("AUTO, ISO 15765-4 (CAN 11/500)"))
        assertEquals(false, ObdParser.detectCan("AUTO, ISO 14230-4 (KWP FAST)"))
        assertNull(ObdParser.detectCan("?"))
        assertNull(ObdParser.detectCan("A0"))
        assertNull(ObdParser.detectCan(""))
    }

    private fun status(raw: String, mil: Pair<Boolean, Int>?, can: Boolean = true) =
        ObdParser.readStatus(ObdParser.parseDtcReply(raw, 0x03, can), mil)

    @Test
    fun cleanReplyIsTrusted() {
        assertEquals(ReadStatus.OK, status("4300", Pair(false, 0)))
        assertEquals(ReadStatus.OK, status("4300", null))
        assertEquals(ReadStatus.OK, status("43000000000000", Pair(false, 0), can = false))
        assertEquals(ReadStatus.OK, status("43010133", Pair(true, 1)))
    }

    @Test
    fun failedReadIsNotClean() {
        for (raw in listOf("NO DATA", "CAN ERROR", "STOPPED", "UNABLE TO CONNECT", "?", "", "7F0322")) {
            assertEquals(raw, ReadStatus.FAILED, status(raw, null))
            assertEquals(raw, ReadStatus.FAILED, status(raw, Pair(true, 2)))
        }
        assertEquals(ReadStatus.FAILED, status("CAN ERROR", Pair(false, 0)))
        // Eski araç: kod yokken yanıt vermez ama lamba/sayı bilgisi temiz
        assertEquals(ReadStatus.OK, status("NO DATA", Pair(false, 0), can = false))
    }

    @Test
    fun partialRead() {
        assertEquals(ReadStatus.PARTIAL, status("4300", Pair(true, 2)))
        assertEquals(ReadStatus.PARTIAL, status("43010133", Pair(true, 2)))
        assertEquals(ReadStatus.PARTIAL, status("43020133", null)) // iki kod bildirip bir kod gelmiş
        assertEquals(ReadStatus.PARTIAL, status("43010133\r<RX ERROR", null))
    }

    @Test
    fun replyOnSearchingLine() {
        assertEquals(listOf("P0133"), ObdParser.parseDtcs("SEARCHING...43010133", 0x03, true))
        assertEquals(listOf("P0133"), ObdParser.parseDtcs("BUS INIT: ...OK\r43013300000000", 0x03, false))
    }

    @Test
    fun clearAccepted() {
        assertTrue(ObdParser.isClearAccepted("44"))
        assertFalse(ObdParser.isClearAccepted("7F0422"))
        assertFalse(ObdParser.isClearAccepted("410C1440"))
        assertFalse(ObdParser.isClearAccepted("NO DATA"))
    }
}
