package com.omer.obdariza

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Sürüş kaydı: her ölçüm turunda o anki son değerler saklanır. */
class TripLog {
    data class Row(val tMs: Long, val values: Map<Int, Double>)

    val startedAt: Long = System.currentTimeMillis()
    val rows = mutableListOf<Row>()

    /** Sürücünün "LPG'ye geçti"ye bastığı an (kayıt başından ms). */
    var lpgSwitchMs: Long? = null
        private set

    fun markLpgSwitch() {
        lpgSwitchMs = rows.lastOrNull()?.tMs ?: (System.currentTimeMillis() - startedAt)
    }

    /** Motorun çalıştığı an: devrin 400 altından üstüne çıktığı ilk ölçüm. Kayıt motor çalışırken başladıysa null. */
    fun engineStartMs(): Long? {
        var wasOff = false
        for (r in rows) {
            val rpm = r.values[Pids.RPM.pid] ?: continue
            if (rpm < 400) wasOff = true
            else if (wasOff) return r.tMs
        }
        return null
    }

    /** Motor çalıştıktan kaç saniye sonra LPG'ye geçildi. */
    fun lpgDelaySec(): Long? {
        val start = engineStartMs() ?: return null
        val sw = lpgSwitchMs ?: return null
        return if (sw >= start) (sw - start) / 1000 else null
    }

    private fun valueAt(tMs: Long, pid: Int): Double? =
        rows.lastOrNull { it.tMs <= tMs && pid in it.values }?.values?.get(pid)

    fun add(values: Map<Int, Double>) {
        rows += Row(System.currentTimeMillis() - startedAt, values.toMap())
    }

    val durationSec: Long get() = (rows.lastOrNull()?.tMs ?: 0) / 1000

    fun series(pid: Int): List<Pair<Long, Double>> =
        rows.mapNotNull { r -> r.values[pid]?.let { r.tMs to it } }

    fun max(pid: Int): Double? = rows.mapNotNull { it.values[pid] }.maxOrNull()

    /** Hızın zamana göre integrali: yaklaşık mesafe (km). */
    fun distanceKm(): Double {
        val s = series(Pids.SPEED.pid)
        var km = 0.0
        for (i in 1 until s.size) {
            val dtH = (s[i].first - s[i - 1].first) / 3_600_000.0
            km += (s[i].second + s[i - 1].second) / 2 * dtH
        }
        return km
    }

    fun avgSpeed(): Double? {
        val h = durationSec / 3600.0
        return if (h > 0) distanceKm() / h else null
    }

    /** Yakıt akışının zamana göre integrali: harcanan litre. */
    fun fuelLiters(): Double? {
        val s = series(Pids.FUEL_LPH.pid)
        if (s.size < 2) return null
        var l = 0.0
        for (i in 1 until s.size) {
            val dtH = (s[i].first - s[i - 1].first) / 3_600_000.0
            l += (s[i].second + s[i - 1].second) / 2 * dtH
        }
        return l
    }

    fun summary(fuelLabel: String = "Benzin"): String {
        val tr = Locale("tr", "TR")
        val lines = mutableListOf<String>()
        lines += "Süre: ${durationSec / 60} dk ${durationSec % 60} sn"
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        val start = engineStartMs()
        if (start != null) {
            val c = valueAt(start, Pids.COOLANT.pid)
            lines += "Motor çalıştı: ${clock.format(Date(startedAt + start))}" +
                (c?.let { String.format(tr, " (motor suyu %.0f °C)", it) } ?: "")
        }
        lpgSwitchMs?.let { sw ->
            val c = valueAt(sw, Pids.COOLANT.pid)
            val delay = lpgDelaySec()
            lines += "LPG'ye geçti: ${clock.format(Date(startedAt + sw))}" +
                (delay?.let { ", çalıştıktan ${it / 60} dk ${it % 60} sn sonra" } ?: "") +
                (c?.let { String.format(tr, " (motor suyu %.0f °C)", it) } ?: "")
        }
        lines += String.format(tr, "Mesafe (yaklaşık): %.1f km", distanceKm())
        avgSpeed()?.let { lines += String.format(tr, "Ortalama hız: %.0f km/sa", it) }
        max(Pids.SPEED.pid)?.let { lines += String.format(tr, "En yüksek hız: %.0f km/sa", it) }
        max(Pids.RPM.pid)?.let { lines += String.format(tr, "En yüksek devir: %.0f rpm", it) }
        max(Pids.COOLANT.pid)?.let { lines += String.format(tr, "En yüksek motor suyu: %.0f °C", it) }
        fuelLiters()?.let { l ->
            lines += String.format(tr, "Harcanan yakıt (%s, yaklaşık): %.2f L", fuelLabel, l)
            val km = distanceKm()
            if (km >= 0.5) lines += String.format(tr, "Ortalama tüketim: %.1f L/100 km", l / km * 100)
        }
        lines += "Ölçüm sayısı: ${rows.size}"
        return lines.joinToString("\n")
    }

    /** Türkçe Excel ile uyumlu: ';' ayraç, ',' ondalık. */
    fun toCsv(): String {
        val pids = (Pids.DERIVED + Pids.LIVE).filter { d -> rows.any { d.pid in it.values } }
        val sb = StringBuilder("﻿")
        sb.append("Saat;Geçen süre (sn);Olay;")
        sb.append(pids.joinToString(";") { "${it.name} (${it.unit})" })
        sb.append("\r\n")
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        val start = engineStartMs()
        val lpgRow = lpgSwitchMs?.let { sw -> rows.lastOrNull { it.tMs <= sw } ?: rows.firstOrNull() }
        for (r in rows) {
            sb.append(clock.format(Date(startedAt + r.tMs))).append(';')
            sb.append(String.format(Locale("tr", "TR"), "%.1f", r.tMs / 1000.0)).append(';')
            sb.append(
                listOfNotNull(
                    "Motor çalıştı".takeIf { r.tMs == start },
                    "LPG'ye geçti".takeIf { r === lpgRow },
                ).joinToString(", ")
            ).append(';')
            sb.append(pids.joinToString(";") { d -> r.values[d.pid]?.let { d.format(it) } ?: "" })
            sb.append("\r\n")
        }
        return sb.toString()
    }

    fun fileName(): String =
        "surus_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(startedAt)) + ".csv"
}
