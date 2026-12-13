package com.omer.obdariza

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Sürüş kaydı: her ölçüm turunda o anki son değerler saklanır. */
class TripLog {
    data class Row(val tMs: Long, val values: Map<Int, Double>)

    val startedAt: Long = System.currentTimeMillis()
    val rows = mutableListOf<Row>()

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

    fun summary(): String {
        val tr = Locale("tr", "TR")
        val lines = mutableListOf<String>()
        lines += "Süre: ${durationSec / 60} dk ${durationSec % 60} sn"
        lines += String.format(tr, "Mesafe (yaklaşık): %.1f km", distanceKm())
        avgSpeed()?.let { lines += String.format(tr, "Ortalama hız: %.0f km/sa", it) }
        max(Pids.SPEED.pid)?.let { lines += String.format(tr, "En yüksek hız: %.0f km/sa", it) }
        max(Pids.RPM.pid)?.let { lines += String.format(tr, "En yüksek devir: %.0f rpm", it) }
        max(Pids.COOLANT.pid)?.let { lines += String.format(tr, "En yüksek motor suyu: %.0f °C", it) }
        lines += "Ölçüm sayısı: ${rows.size}"
        return lines.joinToString("\n")
    }

    /** Türkçe Excel ile uyumlu: ';' ayraç, ',' ondalık. */
    fun toCsv(): String {
        val pids = Pids.LIVE.filter { d -> rows.any { d.pid in it.values } }
        val sb = StringBuilder("﻿")
        sb.append("Saat;Geçen süre (sn);")
        sb.append(pids.joinToString(";") { "${it.name} (${it.unit})" })
        sb.append("\r\n")
        val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
        for (r in rows) {
            sb.append(clock.format(Date(startedAt + r.tMs))).append(';')
            sb.append(String.format(Locale("tr", "TR"), "%.1f", r.tMs / 1000.0)).append(';')
            sb.append(pids.joinToString(";") { d -> r.values[d.pid]?.let { d.format(it) } ?: "" })
            sb.append("\r\n")
        }
        return sb.toString()
    }

    fun fileName(): String =
        "surus_" + SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date(startedAt)) + ".csv"
}
