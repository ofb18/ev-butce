package com.omer.obdariza

import java.util.Locale

/**
 * ELM327 yanıtlarını ayrıştırır. Android'e bağımlı değildir, birim testi yazılabilir.
 * Adaptör ATS0 (boşluksuz) ve ATH0 (başlıksız) modunda çalıştırılır.
 */
object ObdParser {

    private val multiFrameLine = Regex("^([0-9A-F]):([0-9A-F]*)$")
    private val byteCountLine = Regex("^[0-9A-F]{3}$")
    private val hexOnly = Regex("^[0-9A-F]+$")

    fun lines(raw: String): List<String> = raw
        .split('\r', '\n')
        .map { it.replace(" ", "").trim().uppercase(Locale.US) }
        .filter { it.isNotEmpty() }
        .filterNot { it.startsWith("SEARCHING") || it.startsWith("BUSINIT") }

    fun hexToBytes(s: String): List<Int> {
        if (s.isEmpty() || s.length % 2 != 0 || !hexOnly.matches(s)) return emptyList()
        return s.chunked(2).map { it.toInt(16) }
    }

    /** CAN çok çerçeveli yanıtları ("00A", "0:...", "1:...") tek mesajda birleştirir. */
    fun canMessages(lines: List<String>): List<List<Int>> {
        val out = mutableListOf<List<Int>>()
        var buf: StringBuilder? = null
        fun flush() {
            buf?.let { out += hexToBytes(it.toString()) }
            buf = null
        }
        for (l in lines) {
            val m = multiFrameLine.find(l)
            when {
                m != null -> {
                    if (buf == null) buf = StringBuilder()
                    buf!!.append(m.groupValues[2])
                }
                byteCountLine.matches(l) -> {
                    flush()
                    buf = StringBuilder()
                }
                else -> {
                    flush()
                    out += hexToBytes(l)
                }
            }
        }
        flush()
        return out
    }

    /**
     * Mod 03 (kayıtlı), 07 (bekleyen), 0A (kalıcı) yanıtlarından hata kodlarını çıkarır.
     * @param mode istek modu (0x03, 0x07, 0x0A)
     */
    fun parseDtcs(raw: String, mode: Int, isCan: Boolean): List<String> {
        val respByte = mode + 0x40
        val ls = lines(raw)
        val messages = if (isCan) canMessages(ls) else ls.map { hexToBytes(it) }
        val result = linkedSetOf<String>()
        for (bytes in messages) {
            if (bytes.isEmpty() || bytes[0] != respByte) continue
            var data = bytes.drop(1)
            if (isCan) {
                if (data.isEmpty()) continue
                val count = data[0]
                data = data.drop(1).take(count * 2)
            }
            data.chunked(2).forEach { pair ->
                if (pair.size == 2 && (pair[0] != 0 || pair[1] != 0)) {
                    result += decodeDtc(pair[0], pair[1])
                }
            }
        }
        return result.toList()
    }

    fun decodeDtc(a: Int, b: Int): String {
        val type = "PCBU"[a shr 6]
        val d2 = (a shr 4) and 0x3
        val d3 = a and 0xF
        return String.format(Locale.US, "%c%d%X%02X", type, d2, d3, b)
    }

    /** Mod 01 PID 01: arıza lambası durumu ve kayıtlı kod sayısı. */
    fun parseMilStatus(raw: String): Pair<Boolean, Int>? {
        for (l in lines(raw)) {
            val bytes = hexToBytes(l)
            if (bytes.size >= 3 && bytes[0] == 0x41 && bytes[1] == 0x01) {
                val a = bytes[2]
                return Pair(a and 0x80 != 0, a and 0x7F)
            }
        }
        return null
    }

    /** ATDPN yanıtı ("A6", "6", "A" ...) CAN protokolü mü? */
    fun isCanProtocol(dpn: String): Boolean {
        val s = lines(dpn).firstOrNull() ?: return false
        val c = if (s.length >= 2 && s[0] == 'A') s[1] else s[0]
        return c in "6789ABC"
    }
}
