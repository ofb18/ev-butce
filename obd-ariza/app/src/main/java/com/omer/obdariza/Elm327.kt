package com.omer.obdariza

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

/** Adaptörle Bluetooth bağlantısı koptu; yeniden bağlanmak gerekir. */
class ConnectionLostException(message: String) : IOException(message)

/** Adaptör tek bir komuta süresinde yanıt vermedi; bağlantı hâlâ açık olabilir. */
class ElmTimeoutException(message: String) : IOException(message)

/**
 * Klasik Bluetooth (SPP) ELM327 adaptörü ile haberleşme.
 * Tüm metotlar bloklayıcıdır; tek bir arka plan iş parçacığından çağrılmalıdır.
 */
class Elm327 internal constructor(
    private val input: InputStream,
    private val output: OutputStream,
    private val onClose: () -> Unit,
) {

    /** Protokol CAN mi? null: adaptör protokolü bildirmedi. */
    var isCan: Boolean? = null
        private set
    var version: String = ""
        private set

    /** Zaman aşımına uğrayan komutun yanıtı hâlâ yolda olabilir. */
    private var replyPending = false
    private var timeoutsInRow = 0

    companion object {
        private const val LATE_REPLY_MS = 1500L

        /** ELM327 her komuta bir şey yazar ("NO DATA" dahil); üst üste bu kadar sessizlik kopma sayılır. */
        private const val MAX_TIMEOUTS = 3

        private val SPP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

        /** Ucuz klonlar için üç farklı bağlanma yöntemini sırayla dener. */
        @SuppressLint("MissingPermission")
        fun connect(device: BluetoothDevice): Elm327 {
            val attempts = listOf<() -> BluetoothSocket>(
                { device.createRfcommSocketToServiceRecord(SPP_UUID) },
                { device.createInsecureRfcommSocketToServiceRecord(SPP_UUID) },
                {
                    device.javaClass
                        .getMethod("createRfcommSocket", Int::class.javaPrimitiveType)
                        .invoke(device, 1) as BluetoothSocket
                },
            )
            var last: Exception? = null
            for (attempt in attempts) {
                var s: BluetoothSocket? = null
                try {
                    s = attempt()
                    s.connect()
                    return Elm327(s.inputStream, s.outputStream) { s.close() }
                } catch (e: Exception) {
                    last = e
                    try { s?.close() } catch (_: IOException) { }
                }
            }
            throw IOException("Adaptöre bağlanılamadı. Adaptör takılı ve kontak açık mı? (${last?.message})")
        }
    }

    fun close() {
        try { onClose() } catch (_: IOException) { }
    }

    /** Komutu gönderir, '>' istemine kadar yanıtı okur. */
    fun send(cmd: String, timeoutMs: Long = 5000): String {
        val reply = try {
            // Önceki komutun geç yanıtı bu komutun yanıtı sanılmasın
            if (replyPending) readUntilPrompt(LATE_REPLY_MS)
            replyPending = false
            while (input.available() > 0) input.read()
            output.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
            output.flush()
            readUntilPrompt(timeoutMs)
        } catch (e: IOException) {
            throw ConnectionLostException("Adaptörle bağlantı koptu. Yeniden bağlanın.")
        }
        if (reply == null) {
            replyPending = true
            if (++timeoutsInRow >= MAX_TIMEOUTS) {
                throw ConnectionLostException("Adaptör yanıt vermeyi kesti. Yeniden bağlanın.")
            }
            throw ElmTimeoutException("Adaptör yanıt vermedi ($cmd)")
        }
        timeoutsInRow = 0
        return clean(reply, cmd)
    }

    /** '>' istemine kadar okur; süre dolarsa null. */
    private fun readUntilPrompt(timeoutMs: Long): String? {
        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (input.available() > 0) {
                val b = input.read()
                if (b < 0) throw IOException("akış kapandı")
                val c = b.toChar()
                if (c == '>') return sb.toString()
                if (c != '\u0000') sb.append(c)
            } else {
                Thread.sleep(10)
            }
        }
        return null
    }

    private fun clean(raw: String, cmd: String): String =
        raw.split('\r', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(cmd, ignoreCase = true) }
            .joinToString("\r")

    /** Adaptörü sıfırlar, araçla iletişimi başlatır ve protokolü tespit eder. */
    fun initialize() {
        version = try { send("ATZ", 4000) } catch (e: ElmTimeoutException) { "" }
        Thread.sleep(300)
        send("ATE0")   // yankı kapalı
        send("ATL0")   // satır sonu LF kapalı
        send("ATS0")   // boşluk kapalı
        send("ATH0")   // başlıklar kapalı
        send("ATAT1")  // uyarlanabilir zaman aşımı
        send("ATSP0")  // protokolü otomatik bul

        val r = send("0100", 20000).uppercase()
        if (r.contains("UNABLE") || r.contains("ERROR") || r.contains("NO DATA")) {
            throw IOException("Araçla iletişim kurulamadı. Kontağın açık olduğundan emin olun.")
        }
        isCan = ObdParser.detectCan(send("ATDPN")) ?: ObdParser.detectCan(send("ATDP"))
        readSupportedPids()
        diesel = readReadiness()?.diesel
    }

    /** Motor tipi (0101 yanıtından). null: bilinmiyor. */
    var diesel: Boolean? = null
        private set

    /** mode: 0x03 kayıtlı, 0x07 bekleyen, 0x0A kalıcı. Protokol bilinmiyorsa kod çözülmez. */
    fun readDtcs(mode: Int): DtcReply {
        val can = isCan ?: return DtcReply()
        val cmd = String.format("%02X", mode)
        fun read(): DtcReply = try {
            ObdParser.parseDtcReply(send(cmd, 10000), mode, can)
        } catch (e: ElmTimeoutException) {
            if (mode == 0x03) throw e else DtcReply()
        }
        val first = read()
        // Anlık hat hatasında kayıtlı kodlar bir kez daha denenir
        return if (mode == 0x03 && !first.complete && !first.noData) read() else first
    }

    fun readMilStatus(): Pair<Boolean, Int>? =
        try { ObdParser.parseMilStatus(send("0101")) } catch (e: ElmTimeoutException) { null }

    fun readVoltage(): String? =
        try { send("ATRV").trim().takeIf { it.isNotEmpty() && it.any(Char::isDigit) } } catch (e: ElmTimeoutException) { null }

    /** Mod 04: tüm kayıtlı/bekleyen kodları ve donmuş çerçeve verisini siler. */
    fun clearDtcs(): Boolean = ObdParser.isClearAccepted(send("04", 10000))

    /** Aracın desteklediği Mod 01 PID'leri. Boş küme: bilinmiyor (hepsi denenir). */
    var supportedPids: Set<Int> = emptySet()
        private set

    fun readSupportedPids() {
        val all = mutableSetOf<Int>()
        var base = 0x00
        while (base <= 0x40) {
            val r = try { send(String.format("01%02X", base)) } catch (e: ElmTimeoutException) { break }
            val s = Pids.parseSupported(r, base)
            all += s
            if ((base + 0x20) !in s) break
            base += 0x20
        }
        supportedPids = all
    }

    fun isSupported(pid: Int) = supportedPids.isEmpty() || pid in supportedPids

    /** Tek bir canlı değer. Araç yanıt vermezse null. Bağlantı koparsa istisna. */
    fun readPid(def: PidDef): Double? {
        val r = try { send(String.format("01%02X", def.pid), 2500) } catch (e: ElmTimeoutException) {
            return null
        }
        return Pids.parseMode01(r, def.pid)?.let { def.decode(it) }
    }

    fun readReadiness(): Readiness? =
        try { Pids.parseReadiness(send("0101")) } catch (e: ElmTimeoutException) { null }

    /** Donmuş çerçeve: (tetikleyen kod, değerler). Kayıt yoksa null. */
    fun readFreezeFrame(): Pair<String, List<Pair<PidDef, Double>>>? {
        val dtcBytes = try { Pids.parseMode02(send("020200"), 0x02) } catch (e: ElmTimeoutException) { null }
        if (dtcBytes == null || dtcBytes.size < 2 || (dtcBytes[0] == 0 && dtcBytes[1] == 0)) return null
        val code = ObdParser.decodeDtc(dtcBytes[0], dtcBytes[1])
        val values = Pids.FREEZE.mapNotNull { def ->
            val r = try { send(String.format("02%02X00", def.pid), 2500) } catch (e: ElmTimeoutException) { null }
            r?.let { Pids.parseMode02(it, def.pid) }?.let { def.decode(it) }?.let { def to it }
        }
        return code to values
    }

    fun readVin(): String? =
        try { Pids.parseVin(send("0902", 5000), isCan != false) } catch (e: ElmTimeoutException) { null }
}
