package com.omer.obdariza

import java.util.Locale

enum class FuelType(val label: String, val afr: Double, val densityGperL: Double) {
    // Stokiyometrik hava/yakıt oranı ve sıvı yoğunluğu (g/L)
    PETROL("Benzin", 14.7, 745.0),
    LPG("LPG", 15.5, 540.0),
}

enum class FuelSource(val label: String) {
    RATE("aracın yakıt akışı"),
    MAF("hava akışı sensörü"),
    MAP("manifold basıncı (tahmini)"),
}

data class FuelReading(val litersPerHour: Double, val source: FuelSource) {
    /** Araç duruyorsa (5 km/sa altı) L/100 km anlamsız: null. */
    fun per100km(speedKmh: Double?): Double? =
        if (speedKmh != null && speedKmh >= 5) litersPerHour / speedKmh * 100 else null
}

/**
 * Anlık yakıt tüketimi. Öncelik: aracın verdiği yakıt akışı (PID 5E), yoksa MAF,
 * yoksa devir + manifold basıncı + emme havası ile hesaplanan hava akışı.
 * LPG'de araç beyni benzin yaktığını sanır; hava miktarı aynı kaldığından LPG litresi
 * havadan hesaplanır.
 */
object Fuel {
    /** Manifold basıncı yönteminde motorun hacimsel verimi (tipik benzinli). */
    const val VOLUMETRIC_EFFICIENCY = 0.85
    private const val AIR_MOLAR_MASS = 28.97 // g/mol
    private const val GAS_CONSTANT = 8.314   // J/(mol·K)

    /** Hangi PID'ler hızlı okunmalı ki tüketim her turda tazelensin. */
    fun fastPids(isSupported: (Int) -> Boolean, diesel: Boolean): Set<Int> = when {
        isSupported(Pids.FUEL_RATE.pid) -> setOf(Pids.FUEL_RATE.pid)
        diesel -> emptySet()
        isSupported(Pids.MAF.pid) -> setOf(Pids.MAF.pid)
        isSupported(Pids.MAP.pid) -> setOf(Pids.MAP.pid)
        else -> emptySet()
    }

    /** Hava akışından tüketim yalnız benzinli/LPG'de geçerli; dizelde karışım sabit değil. */
    fun compute(
        v: Map<Int, Double>,
        fuel: FuelType,
        diesel: Boolean,
        displacementL: Double,
    ): FuelReading? {
        // Aracın kendi yakıt akışı benzine göredir; LPG'deyken hava yöntemine düşülür
        if (fuel == FuelType.PETROL || diesel) {
            v[Pids.FUEL_RATE.pid]?.let { return FuelReading(it, FuelSource.RATE) }
        }
        if (diesel) return null

        val rpm = v[Pids.RPM.pid]
        val airGs: Double
        val source: FuelSource
        val maf = v[Pids.MAF.pid]
        if (maf != null) {
            airGs = maf
            source = FuelSource.MAF
        } else {
            val map = v[Pids.MAP.pid] ?: return null
            val iat = v[Pids.INTAKE.pid] ?: return null
            if (rpm == null) return null
            airGs = mapAirflow(rpm, map, iat, displacementL)
            source = FuelSource.MAP
        }
        if (rpm != null && rpm < 300) return FuelReading(0.0, source) // motor durmuş
        if (isFuelCut(v)) return FuelReading(0.0, source)

        // Kapalı döngüde karışım stokiyometrik tutulur: yakıt = hava / oran.
        // Yakıt düzeltmeleri beynin enjektör hesabındaki sapmayı gösterir, gerçek karışımı değil.
        val lph = airGs / fuel.afr * 3600 / fuel.densityGperL
        return FuelReading(lph.coerceAtLeast(0.0), source)
    }

    /** Motor freni: yüksek devirde manifold basıncı çok düşükse beyin yakıtı keser. */
    fun isFuelCut(v: Map<Int, Double>): Boolean {
        val rpm = v[Pids.RPM.pid] ?: return false
        val map = v[Pids.MAP.pid] ?: return false
        return rpm > 1300 && map < 24
    }

    /** Hız-yoğunluk yöntemi: dört zamanlı motor her iki turda bir silindir hacmi hava alır. */
    fun mapAirflow(rpm: Double, mapKpa: Double, iatC: Double, displacementL: Double): Double {
        val imap = rpm * mapKpa / (iatC + 273.15) / 2
        return imap / 60 * VOLUMETRIC_EFFICIENCY * displacementL * AIR_MOLAR_MASS / GAS_CONSTANT
    }

    fun format(v: Double, decimals: Int = 1): String =
        String.format(Locale("tr", "TR"), "%.${decimals}f", v)
}
