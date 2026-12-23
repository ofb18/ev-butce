package com.omer.obdariza

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripLogTest {
    private fun row(t: Long, rpm: Double, coolant: Double) =
        TripLog.Row(t, mapOf(Pids.RPM.pid to rpm, Pids.COOLANT.pid to coolant))

    @Test
    fun engineStartAndLpgDelay() {
        val t = TripLog()
        t.rows += row(0, 0.0, 8.0)
        t.rows += row(2_000, 0.0, 8.0)
        t.rows += row(4_000, 1100.0, 9.0)   // motor çalıştı
        t.rows += row(60_000, 900.0, 25.0)
        t.rows += row(87_000, 850.0, 31.0)
        t.markLpgSwitch()                    // son ölçüm anında
        assertEquals(4_000L, t.engineStartMs())
        assertEquals(83L, t.lpgDelaySec())
        val s = t.summary("LPG")
        assertTrue(s, s.contains("çalıştıktan 1 dk 23 sn sonra (motor suyu 31 °C)"))
        assertTrue(s, s.contains("(motor suyu 9 °C)"))
        val csv = t.toCsv()
        assertTrue(csv.contains(";Motor çalıştı;"))
        assertTrue(csv.contains(";LPG'ye geçti;"))
    }

    @Test
    fun recordingStartedWithEngineRunning() {
        val t = TripLog()
        t.rows += row(0, 900.0, 85.0)
        t.rows += row(1_000, 950.0, 85.0)
        assertNull(t.engineStartMs())
        t.markLpgSwitch()
        assertNull(t.lpgDelaySec())
    }
}
