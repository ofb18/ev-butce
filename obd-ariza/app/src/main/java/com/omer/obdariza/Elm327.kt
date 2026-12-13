package com.omer.obdariza

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import java.io.IOException
import java.util.UUID

/**
 * Klasik Bluetooth (SPP) ELM327 adaptörü ile haberleşme.
 * Tüm metotlar bloklayıcıdır; tek bir arka plan iş parçacığından çağrılmalıdır.
 */
class Elm327 private constructor(private val socket: BluetoothSocket) {

    private val input = socket.inputStream
    private val output = socket.outputStream

    var isCan: Boolean = true
        private set
    var version: String = ""
        private set

    companion object {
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
                    return Elm327(s)
                } catch (e: Exception) {
                    last = e
                    try { s?.close() } catch (_: IOException) { }
                }
            }
            throw IOException("Adaptöre bağlanılamadı. Adaptör takılı ve kontak açık mı? (${last?.message})")
        }
    }

    fun close() {
        try { socket.close() } catch (_: IOException) { }
    }

    /** Komutu gönderir, '>' istemine kadar yanıtı okur. */
    fun send(cmd: String, timeoutMs: Long = 5000): String {
        while (input.available() > 0) input.read()
        output.write((cmd + "\r").toByteArray(Charsets.US_ASCII))
        output.flush()

        val sb = StringBuilder()
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (input.available() > 0) {
                val b = input.read()
                if (b < 0) throw IOException("Bağlantı koptu")
                val c = b.toChar()
                if (c == '>') return clean(sb.toString(), cmd)
                if (c != '\u0000') sb.append(c)
            } else {
                Thread.sleep(10)
            }
        }
        throw IOException("Adaptör yanıt vermedi ($cmd)")
    }

    private fun clean(raw: String, cmd: String): String =
        raw.split('\r', '\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.equals(cmd, ignoreCase = true) }
            .joinToString("\r")

    /** Adaptörü sıfırlar, araçla iletişimi başlatır ve protokolü tespit eder. */
    fun initialize() {
        version = try { send("ATZ", 4000) } catch (e: IOException) { "" }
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
        isCan = ObdParser.isCanProtocol(send("ATDPN"))
        readSupportedPids()
    }

    /** mode: 0x03 kayıtlı, 0x07 bekleyen, 0x0A kalıcı. Desteklenmiyorsa boş liste. */
    fun readDtcs(mode: Int): List<String> {
        val cmd = String.format("%02X", mode)
        val r = try { send(cmd, 10000) } catch (e: IOException) {
            if (mode == 0x03) throw e else return emptyList()
        }
        return ObdParser.parseDtcs(r, mode, isCan)
    }

    fun readMilStatus(): Pair<Boolean, Int>? =
        try { ObdParser.parseMilStatus(send("0101")) } catch (e: IOException) { null }

    fun readVoltage(): String? =
        try { send("ATRV").trim().takeIf { it.isNotEmpty() && it.any(Char::isDigit) } } catch (e: IOException) { null }

    /** Mod 04: tüm kayıtlı/bekleyen kodları ve donmuş çerçeve verisini siler. */
    fun clearDtcs(): Boolean = send("04", 10000).replace(" ", "").contains("44")

    /** Aracın desteklediği Mod 01 PID'leri. Boş küme: bilinmiyor (hepsi denenir). */
    var supportedPids: Set<Int> = emptySet()
        private set

    fun readSupportedPids() {
        val all = mutableSetOf<Int>()
        var base = 0x00
        while (base <= 0x40) {
            val r = try { send(String.format("01%02X", base)) } catch (e: IOException) { break }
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
        val r = try { send(String.format("01%02X", def.pid), 2500) } catch (e: IOException) {
            if (e.message?.contains("koptu") == true) throw e
            return null
        }
        return Pids.parseMode01(r, def.pid)?.let { def.decode(it) }
    }

    fun readReadiness(): Readiness? =
        try { Pids.parseReadiness(send("0101")) } catch (e: IOException) { null }

    /** Donmuş çerçeve: (tetikleyen kod, değerler). Kayıt yoksa null. */
    fun readFreezeFrame(): Pair<String, List<Pair<PidDef, Double>>>? {
        val dtcBytes = try { Pids.parseMode02(send("020200"), 0x02) } catch (e: IOException) { null }
        if (dtcBytes == null || dtcBytes.size < 2 || (dtcBytes[0] == 0 && dtcBytes[1] == 0)) return null
        val code = ObdParser.decodeDtc(dtcBytes[0], dtcBytes[1])
        val values = Pids.FREEZE.mapNotNull { def ->
            val r = try { send(String.format("02%02X00", def.pid), 2500) } catch (e: IOException) { null }
            r?.let { Pids.parseMode02(it, def.pid) }?.let { def.decode(it) }?.let { def to it }
        }
        return code to values
    }

    fun readVin(): String? =
        try { Pids.parseVin(send("0902", 5000), isCan) } catch (e: IOException) { null }
}
