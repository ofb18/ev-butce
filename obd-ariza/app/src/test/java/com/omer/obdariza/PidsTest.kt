package com.omer.obdariza

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PidsTest {

    @Test
    fun rpmAndSpeed() {
        assertEquals(1726.0, Pids.RPM.decode(Pids.parseMode01("410C1AF8", 0x0C)!!)!!, 0.01)
        assertEquals(87.0, Pids.SPEED.decode(Pids.parseMode01("41 0D 57", 0x0D)!!)!!, 0.01)
        assertEquals(90.0, Pids.COOLANT.decode(listOf(130))!!, 0.01)
        assertEquals(-25.0, Pids.STFT.decode(listOf(96))!!, 0.01)
        assertNull(Pids.parseMode01("NO DATA", 0x0C))
    }

    @Test
    fun formatTurkish() {
        assertEquals("14,2", Pids.VOLTAGE.format(14.2))
    }

    @Test
    fun supported() {
        // BE 1F A8 13: 01,03,04,05,06,07,0C,0D,0E,0F,10,11,13,15,1C,1F,20
        val s = Pids.parseSupported("4100BE1FA813", 0x00)
        assertTrue(0x0C in s && 0x0D in s && 0x05 in s && 0x20 in s)
        assertFalse(0x02 in s || 0x0A in s)
        // iki beyin: birleşim
        val s2 = Pids.parseSupported("4100 80000000\r4100 00080000", 0x00)
        assertEquals(setOf(0x01, 0x0D), s2)
    }

    @Test
    fun freezeFrame() {
        assertEquals(listOf(0x01, 0x71), Pids.parseMode02("42020001 71", 0x02))
        assertEquals(1000.0, Pids.RPM.decode(Pids.parseMode02("420C000FA0", 0x0C)!!)!!, 0.01)
    }

    @Test
    fun readinessPetrol() {
        // A=00 (lamba sönük), B=07 tümü destekli+tamam, C=65 (kat, evap, o2, o2 ısıtıcı), D=21 (kat + o2 eksik)
        val r = Pids.parseReadiness("4101000765 21")!!
        assertFalse(r.milOn)
        assertFalse(r.diesel)
        assertEquals(7, r.monitors.size)
        assertEquals(listOf("Katalizör", "Oksijen sensörü"), r.incomplete.map { it.name })
    }

    @Test
    fun readinessDiesel() {
        val r = Pids.parseReadiness("4101 82 4F C8 40")!!
        assertTrue(r.milOn)
        assertEquals(2, r.dtcCount)
        assertTrue(r.diesel)
        assertEquals(listOf("Diğer bileşenler", "Partikül filtresi (DPF)"), r.incomplete.map { it.name })
    }

    @Test
    fun vinCan() {
        val raw = "014\r0:490201544D42\r1:4A4A3735483041\r2:31323334353637\r"
        assertEquals("TMBJJ75H0A1234567", Pids.parseVin(raw, true))
    }

    @Test
    fun vinNonCan() {
        val raw = "49 02 01 00 00 00 57\r49 02 02 30 4C 30 54\r49 02 03 47 46 30 38\r" +
            "49 02 04 58 34 31 32\r49 02 05 33 34 35 36"
        assertEquals("W0L0TGF08X4123456", Pids.parseVin(raw, false))
    }

    @Test
    fun vinDecode() {
        assertEquals(2010, Pids.vinYear("TMBJJ75H0A1234567", 2026))
        assertEquals(1999, Pids.vinYear("W0L0TGF08X4123456", 2026))
        assertEquals("Škoda", Pids.vinMaker("TMBJJ75H0A1234567"))
    }
}
