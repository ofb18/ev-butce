package com.omer.obdariza

import java.util.Calendar
import java.util.Locale

/** Bir Mod 01 / Mod 02 parametresi ve dönüşüm formülü. */
data class PidDef(
    val pid: Int,
    val name: String,
    val unit: String,
    val decimals: Int,
    val minBytes: Int,
    val formula: (List<Int>) -> Double,
) {
    fun decode(data: List<Int>): Double? = if (data.size >= minBytes) formula(data) else null

    fun format(v: Double): String =
        String.format(Locale("tr", "TR"), "%.${decimals}f", v)
}

data class Monitor(val name: String, val complete: Boolean)

data class Readiness(
    val milOn: Boolean,
    val dtcCount: Int,
    val diesel: Boolean,
    val monitors: List<Monitor>,
) {
    val incomplete get() = monitors.filter { !it.complete }
}

object Pids {
    val RPM = PidDef(0x0C, "Devir", "rpm", 0, 2) { (it[0] * 256 + it[1]) / 4.0 }
    val SPEED = PidDef(0x0D, "Hız", "km/sa", 0, 1) { it[0].toDouble() }
    val COOLANT = PidDef(0x05, "Motor suyu", "°C", 0, 1) { it[0] - 40.0 }
    val LOAD = PidDef(0x04, "Motor yükü", "%", 0, 1) { it[0] * 100.0 / 255 }
    val THROTTLE = PidDef(0x11, "Gaz kelebeği", "%", 0, 1) { it[0] * 100.0 / 255 }
    val INTAKE = PidDef(0x0F, "Emme havası", "°C", 0, 1) { it[0] - 40.0 }
    val MAP = PidDef(0x0B, "Manifold basıncı", "kPa", 0, 1) { it[0].toDouble() }
    val MAF = PidDef(0x10, "Hava akışı (MAF)", "g/s", 1, 2) { (it[0] * 256 + it[1]) / 100.0 }
    val STFT = PidDef(0x06, "Kısa yakıt düzeltme", "%", 1, 1) { (it[0] - 128) * 100.0 / 128 }
    val LTFT = PidDef(0x07, "Uzun yakıt düzeltme", "%", 1, 1) { (it[0] - 128) * 100.0 / 128 }
    val TIMING = PidDef(0x0E, "Ateşleme avansı", "°", 1, 1) { it[0] / 2.0 - 64 }
    val FUEL = PidDef(0x2F, "Yakıt seviyesi", "%", 0, 1) { it[0] * 100.0 / 255 }
    val VOLTAGE = PidDef(0x42, "Beyin voltajı", "V", 1, 2) { (it[0] * 256 + it[1]) / 1000.0 }
    val FUEL_RATE = PidDef(0x5E, "Yakıt akışı (araç)", "L/sa", 1, 2) { (it[0] * 256 + it[1]) / 20.0 }

    /** Araçtan okunmayan, hesaplanan değerler (anahtarlar gerçek PID'lerle çakışmaz). */
    val FUEL_L100 = PidDef(0x1001, "Anlık tüketim", "L/100 km", 1, 0) { 0.0 }
    val FUEL_LPH = PidDef(0x1002, "Yakıt akışı", "L/sa", 2, 0) { 0.0 }
    val DERIVED = listOf(FUEL_L100, FUEL_LPH)

    /** Canlı veri ekranındaki sıra. */
    val LIVE = listOf(RPM, SPEED, COOLANT, LOAD, THROTTLE, INTAKE, MAP, MAF, STFT, LTFT, TIMING, FUEL, VOLTAGE)

    /** Her turda okunanlar; diğerleri sırayla birer birer okunur. */
    val FAST = setOf(RPM.pid, SPEED.pid)

    /** Donmuş çerçevede gösterilenler. */
    val FREEZE = listOf(RPM, SPEED, COOLANT, LOAD, STFT, LTFT, MAP, INTAKE, THROTTLE)

    fun byPid(pid: Int): PidDef? = (LIVE + DERIVED).firstOrNull { it.pid == pid }

    /** 0100 / 0120 / 0140 yanıtındaki desteklenen PID bit maskesi (birden fazla beyin varsa birleşim). */
    fun parseSupported(raw: String, base: Int): Set<Int> {
        val out = mutableSetOf<Int>()
        for (l in ObdParser.lines(raw)) {
            val b = ObdParser.hexToBytes(l)
            if (b.size < 6 || b[0] != 0x41 || b[1] != base) continue
            for (i in 0 until 32) {
                val byte = b[2 + i / 8]
                if (byte and (0x80 shr (i % 8)) != 0) out += base + i + 1
            }
        }
        return out
    }

    /** Mod 01 yanıtından ilgili PID'in veri baytları. */
    fun parseMode01(raw: String, pid: Int): List<Int>? {
        for (l in ObdParser.lines(raw)) {
            val b = ObdParser.hexToBytes(l)
            if (b.size >= 3 && b[0] == 0x41 && b[1] == pid) return b.drop(2)
        }
        return null
    }

    /** Mod 02 (donmuş çerçeve) yanıtından veri baytları; çerçeve numarası atlanır. */
    fun parseMode02(raw: String, pid: Int): List<Int>? {
        for (l in ObdParser.lines(raw)) {
            val b = ObdParser.hexToBytes(l)
            if (b.size >= 4 && b[0] == 0x42 && b[1] == pid) return b.drop(3)
        }
        return null
    }

    /** Mod 01 PID 01: muayene hazırlık testleri. */
    fun parseReadiness(raw: String): Readiness? {
        val d = parseMode01(raw, 0x01) ?: return null
        if (d.size < 4) return null
        val (a, b, c, dd) = d
        val diesel = b and 0x08 != 0
        val monitors = mutableListOf<Monitor>()
        val continuous = listOf("Tekleme izleme", "Yakıt sistemi", "Diğer bileşenler")
        for (i in 0..2) {
            if (b and (1 shl i) != 0) monitors += Monitor(continuous[i], b and (1 shl (i + 4)) == 0)
        }
        val names: List<String?> = if (diesel) listOf(
            "NMHC katalizör", "NOx / SCR", null, "Turbo basıncı",
            null, "Egzoz gazı sensörü", "Partikül filtresi (DPF)", "EGR / VVT",
        ) else listOf(
            "Katalizör", "Isıtmalı katalizör", "Yakıt buharı (EVAP)", "İkincil hava",
            "Klima gazı", "Oksijen sensörü", "Oksijen sensörü ısıtıcı", "EGR / VVT",
        )
        for (i in 0..7) {
            val n = names[i] ?: continue
            if (c and (1 shl i) != 0) monitors += Monitor(n, dd and (1 shl i) == 0)
        }
        return Readiness(a and 0x80 != 0, a and 0x7F, diesel, monitors)
    }

    /** Mod 09 PID 02: şasi numarası (VIN). */
    fun parseVin(raw: String, isCan: Boolean): String? {
        val ls = ObdParser.lines(raw)
        val bytes = mutableListOf<Int>()
        if (isCan) {
            val msg = ObdParser.canMessages(ls)
                .firstOrNull { it.size > 3 && it[0] == 0x49 && it[1] == 0x02 } ?: return null
            bytes += msg.drop(3)
        } else {
            ls.map { ObdParser.hexToBytes(it) }
                .filter { it.size > 3 && it[0] == 0x49 && it[1] == 0x02 }
                .sortedBy { it[2] }
                .forEach { bytes += it.drop(3) }
        }
        val s = bytes.filter { it in 0x30..0x5A }.map { it.toChar() }
            .filter { it.isLetterOrDigit() }.joinToString("")
        return if (s.length >= 17) s.takeLast(17) else null
    }

    private const val YEAR_CODES = "ABCDEFGHJKLMNPRSTVWXY123456789"

    fun vinYear(vin: String, currentYear: Int = Calendar.getInstance().get(Calendar.YEAR)): Int? {
        val i = YEAR_CODES.indexOf(vin.getOrNull(9) ?: return null)
        if (i < 0) return null
        var y = 1980 + i
        while (y + 30 <= currentYear) y += 30
        return y
    }

    private val WMI = mapOf(
        "TMB" to "Škoda", "WVW" to "Volkswagen", "WV2" to "Volkswagen (ticari)",
        "WAU" to "Audi", "VSS" to "SEAT", "W0L" to "Opel", "W0V" to "Opel",
        "JHM" to "Honda (Japonya)", "SHH" to "Honda (İngiltere)",
        "VF1" to "Renault", "VF3" to "Peugeot", "VF7" to "Citroën",
        "ZFA" to "Fiat", "NM4" to "Tofaş/Fiat (Türkiye)", "WF0" to "Ford (Almanya)",
        "NMT" to "Toyota (Türkiye)", "KMH" to "Hyundai", "WBA" to "BMW", "WDD" to "Mercedes-Benz",
    )

    fun vinMaker(vin: String): String? = WMI[vin.take(3)]
}
