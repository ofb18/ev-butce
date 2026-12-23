package com.omer.obdariza

import java.util.Locale

/** Arıza kodu sorgusunun çözülmüş yanıtı. */
data class DtcReply(
    val codes: List<String> = emptyList(),
    /** Yanıttaki kod sayısı (iki beyin aynı kodu verdiyse iki sayılır). */
    val count: Int = 0,
    /** Araç bu sorguya geçerli bir yanıt verdi. */
    val answered: Boolean = false,
    /** Yanıt eksiksiz ve bozulmadan geldi. */
    val complete: Boolean = false,
    val noData: Boolean = false,
)

enum class ReadStatus { OK, PARTIAL, FAILED }

/**
 * ELM327 yanıtlarını ayrıştırır. Android'e bağımlı değildir, birim testi yazılabilir.
 * Adaptör ATS0 (boşluksuz) ve ATH0 (başlıksız) modunda çalıştırılır.
 */
object ObdParser {

    private val multiFrameLine = Regex("^([0-9A-F]):([0-9A-F]*)$")
    private val byteCountLine = Regex("^[0-9A-F]{3}$")
    private val progressText = Regex("^(SEARCHING\\.*|BUSINIT:?\\.*(OK)?)")
    private val protocolNumber = Regex("^A?([1-9A-C])$")
    private val hexOnly = Regex("^[0-9A-F]+$")

    fun lines(raw: String): List<String> = raw
        .split('\r', '\n')
        .map { it.replace(" ", "").trim().uppercase(Locale.US) }
        .map { it.replace(progressText, "") } // bazı klonlar yanıtı aynı satıra yazar
        .filter { it.isNotEmpty() }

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
     * Mod 03 (kayıtlı), 07 (bekleyen), 0A (kalıcı) yanıtını çözer.
     * @param mode istek modu (0x03, 0x07, 0x0A)
     */
    fun parseDtcReply(raw: String, mode: Int, isCan: Boolean): DtcReply {
        val respByte = mode + 0x40
        val ls = lines(raw)
        val messages = if (isCan) canMessages(ls) else ls.map { hexToBytes(it) }
        val codes = linkedSetOf<String>()
        var count = 0
        var answered = false
        // Çözülemeyen satır (hata metni, bozuk hex) boş mesaj olarak gelir
        var intact = messages.none { it.isEmpty() }
        for (bytes in messages) {
            if (bytes.isEmpty() || bytes[0] != respByte) continue
            var data = bytes.drop(1)
            if (isCan) {
                if (data.isEmpty()) {
                    intact = false
                    continue
                }
                val expected = data[0] * 2
                data = data.drop(1).take(expected)
                if (data.size < expected) intact = false
            } else if (data.isEmpty() || data.size % 2 != 0) {
                intact = false
            }
            answered = true
            data.chunked(2).forEach { pair ->
                if (pair.size == 2 && (pair[0] != 0 || pair[1] != 0)) {
                    codes += decodeDtc(pair[0], pair[1])
                    count++
                }
            }
        }
        return DtcReply(codes.toList(), count, answered, answered && intact, ls.any { it == "NODATA" })
    }

    fun parseDtcs(raw: String, mode: Int, isCan: Boolean): List<String> =
        parseDtcReply(raw, mode, isCan).codes

    /** Kayıtlı kod yanıtına, aracın bildirdiği lamba ve kod sayısıyla karşılaştırarak ne kadar güvenilir? */
    fun readStatus(stored: DtcReply, mil: Pair<Boolean, Int>?): ReadStatus = when {
        stored.complete ->
            if (mil != null && (mil.second > stored.count || (mil.first && stored.count == 0))) ReadStatus.PARTIAL
            else ReadStatus.OK
        stored.answered -> ReadStatus.PARTIAL
        // Bazı eski araçlar kod yokken mod 03'e hiç yanıt vermez
        stored.noData && mil == Pair(false, 0) -> ReadStatus.OK
        else -> ReadStatus.FAILED
    }

    /** Mod 04 yanıtı: en az bir beyin silmeyi onayladı mı? */
    fun isClearAccepted(raw: String): Boolean =
        lines(raw).any { hexToBytes(it).firstOrNull() == 0x44 }

    fun decodeDtc(a: Int, b: Int): String {
        val type = "PCBU"[a shr 6]
        val d2 = (a shr 4) and 0x3
        val d3 = a and 0xF
        return String.format(Locale.US, "%c%d%X%02X", type, d2, d3, b)
    }

    /** Mod 01 PID 01: arıza lambası durumu ve kayıtlı kod sayısı (birden fazla beyin varsa toplam). */
    fun parseMilStatus(raw: String): Pair<Boolean, Int>? {
        val a = lines(raw).map { hexToBytes(it) }
            .filter { it.size >= 3 && it[0] == 0x41 && it[1] == 0x01 }
            .map { it[2] }
        if (a.isEmpty()) return null
        return Pair(a.any { it and 0x80 != 0 }, a.sumOf { it and 0x7F })
    }

    /** ATDPN ("A6", "3") ya da ATDP ("AUTO, ISO 15765-4 (CAN 11/500)") yanıtı. null: anlaşılamadı. */
    fun detectCan(reply: String): Boolean? {
        val s = lines(reply).firstOrNull() ?: return null
        protocolNumber.find(s)?.let { return it.groupValues[1] in "6789ABC" }
        return when {
            "15765" in s || "(CAN" in s -> true
            "9141" in s || "14230" in s || "J1850" in s -> false
            else -> null
        }
    }
}
