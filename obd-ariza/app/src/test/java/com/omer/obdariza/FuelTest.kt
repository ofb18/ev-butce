package com.omer.obdariza

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FuelTest {
    private fun v(vararg p: Pair<PidDef, Double>) = p.associate { it.first.pid to it.second }

    @Test
    fun mafPetrolIdle() {
        // 3 g/s hava, rölanti: yaklaşık 1 L/sa
        val r = Fuel.compute(v(Pids.MAF to 3.0, Pids.RPM to 800.0), FuelType.PETROL, false, 1.4)!!
        assertEquals(FuelSource.MAF, r.source)
        assertEquals(0.986, r.litersPerHour, 0.01)
        assertNull(r.per100km(0.0))
    }

    @Test
    fun mafCruisePer100() {
        // 90 km/sa, 12 g/s hava → ~3,9 L/sa → ~4,4 L/100 km
        val r = Fuel.compute(v(Pids.MAF to 12.0, Pids.RPM to 2200.0), FuelType.PETROL, false, 1.4)!!
        assertEquals(4.38, r.per100km(90.0)!!, 0.05)
    }

    @Test
    fun lpgUsesMoreLitres() {
        val values = v(Pids.MAF to 12.0, Pids.RPM to 2200.0)
        val petrol = Fuel.compute(values, FuelType.PETROL, false, 1.4)!!.litersPerHour
        val lpg = Fuel.compute(values, FuelType.LPG, false, 1.4)!!.litersPerHour
        assertEquals(1.31, lpg / petrol, 0.02)
    }

    @Test
    fun trimsDoNotChangeFuel() {
        val base = Fuel.compute(v(Pids.MAF to 10.0), FuelType.PETROL, false, 1.4)!!.litersPerHour
        val trimmed = Fuel.compute(v(Pids.MAF to 10.0, Pids.STFT to 5.0, Pids.LTFT to 20.0), FuelType.PETROL, false, 1.4)!!
        assertEquals(base, trimmed.litersPerHour, 0.001)
    }

    @Test
    fun overrunFuelCut() {
        // 2800 rpm, 20 kPa: yokuş aşağı / gaz bırakılmış
        val r = Fuel.compute(
            v(Pids.RPM to 2800.0, Pids.MAP to 20.0, Pids.INTAKE to 18.0, Pids.SPEED to 95.0), FuelType.LPG, false, 1.4,
        )!!
        assertEquals(0.0, r.litersPerHour, 0.0)
        // Rölantide düşük basınç kesme değildir
        val idle = Fuel.compute(v(Pids.RPM to 750.0, Pids.MAP to 22.0, Pids.INTAKE to 18.0), FuelType.LPG, false, 1.4)!!
        assertTrue(idle.litersPerHour > 0.3)
    }

    @Test
    fun mapFallback() {
        val r = Fuel.compute(
            v(Pids.RPM to 800.0, Pids.MAP to 30.0, Pids.INTAKE to 20.0), FuelType.PETROL, false, 1.4,
        )!!
        assertEquals(FuelSource.MAP, r.source)
        assertEquals(2.83 * 3600 / (14.7 * 745), r.litersPerHour, 0.01)
    }

    @Test
    fun vehicleRatePreferredButNotOnLpg() {
        val values = v(Pids.FUEL_RATE to 2.5, Pids.MAF to 12.0, Pids.RPM to 2000.0)
        assertEquals(FuelSource.RATE, Fuel.compute(values, FuelType.PETROL, false, 1.4)!!.source)
        assertEquals(FuelSource.MAF, Fuel.compute(values, FuelType.LPG, false, 1.4)!!.source)
        assertEquals(2.5, Pids.FUEL_RATE.decode(listOf(0x00, 0x32))!!, 0.001)
    }

    @Test
    fun dieselOnlyWithVehicleRate() {
        assertNull(Fuel.compute(v(Pids.MAF to 12.0, Pids.RPM to 2000.0), FuelType.PETROL, true, 1.6))
        assertEquals(emptySet<Int>(), Fuel.fastPids({ it == Pids.MAF.pid }, diesel = true))
        assertEquals(setOf(Pids.MAF.pid), Fuel.fastPids({ it == Pids.MAF.pid || it == Pids.MAP.pid }, false))
    }

    @Test
    fun engineOffIsZero() {
        val r = Fuel.compute(v(Pids.MAF to 1.0, Pids.RPM to 0.0), FuelType.PETROL, false, 1.4)!!
        assertEquals(0.0, r.litersPerHour, 0.0)
    }

    @Test
    fun tripFuelTotal() {
        val t = TripLog()
        t.rows += TripLog.Row(0, mapOf(Pids.FUEL_LPH.pid to 6.0, Pids.SPEED.pid to 60.0))
        t.rows += TripLog.Row(600_000, mapOf(Pids.FUEL_LPH.pid to 6.0, Pids.SPEED.pid to 60.0))
        assertEquals(1.0, t.fuelLiters()!!, 0.001) // 10 dk × 6 L/sa
        assertEquals(10.0, t.distanceKm(), 0.001)
    }
}
