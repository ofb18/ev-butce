package com.omer.obdariza

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class Elm327Test {

    /** Sahte adaptör: her komuta [replies] içindeki yanıtı verir; tanımsız komutta sessiz kalır. */
    private class FakeAdapter(val replies: MutableMap<String, String>) {
        val incoming = ArrayDeque<Int>()
        val sent = mutableListOf<String>()
        var broken = false
        private val cmd = StringBuilder()

        fun push(s: String) = s.forEach { incoming.addLast(it.code) }

        // Uzak uç kapandığında Android'deki gibi available() 0 döner, yazma hata verir
        val input = object : InputStream() {
            override fun available() = incoming.size
            override fun read() = incoming.removeFirstOrNull() ?: -1
        }
        val output = object : OutputStream() {
            override fun write(b: Int) {
                if (broken) throw IOException("Broken pipe")
                if (b.toChar() != '\r') {
                    cmd.append(b.toChar())
                    return
                }
                val c = cmd.toString()
                cmd.setLength(0)
                sent += c
                replies[c]?.let { push("$it\r\r>") }
            }
        }
        val elm = Elm327(input, output) {}
    }

    private fun adapter(vararg extra: Pair<String, String>) = FakeAdapter(
        mutableMapOf(
            "ATZ" to "ELM327 v1.5", "ATE0" to "OK", "ATL0" to "OK", "ATS0" to "OK", "ATH0" to "OK",
            "ATAT1" to "OK", "ATSP0" to "OK", "ATDPN" to "A6", "0100" to "4100BE1FA812",
        ).apply { putAll(extra) }
    )

    @Test
    fun initAndRead() {
        val a = adapter("03" to "43010133", "07" to "4700")
        a.elm.initialize()
        assertEquals(true, a.elm.isCan)
        assertEquals(listOf("P0133"), a.elm.readDtcs(0x03).codes)
        assertTrue(a.elm.readDtcs(0x07).complete)
    }

    @Test
    fun protocolFallback() {
        val a = adapter("ATDPN" to "?", "ATDP" to "AUTO, ISO 15765-4 (CAN 11/500)")
        a.elm.initialize()
        assertEquals(true, a.elm.isCan)
    }

    @Test
    fun unknownProtocolShowsNoCodes() {
        val a = adapter("ATDPN" to "?", "ATDP" to "?", "03" to "43010133")
        a.elm.initialize()
        assertNull(a.elm.isCan)
        assertEquals(DtcReply(), a.elm.readDtcs(0x03))
    }

    @Test
    fun brokenPipeIsConnectionLost() {
        val a = adapter()
        a.broken = true
        assertThrows(ConnectionLostException::class.java) { a.elm.readPid(Pids.RPM) }
        assertThrows(ConnectionLostException::class.java) { a.elm.readMilStatus() }
    }

    @Test
    fun lateReplyIsNotMixedUp() {
        val a = adapter("010D" to "410D57")
        assertThrows(ElmTimeoutException::class.java) { a.elm.send("010C", 30) }
        a.push("410C1AF8\r\r>")
        assertEquals("410D57", a.elm.send("010D"))
        assertEquals("410D57", a.elm.send("010D"))
    }

    @Test
    fun repeatedSilenceIsConnectionLost() {
        val a = adapter()
        repeat(2) { assertThrows(ElmTimeoutException::class.java) { a.elm.send("010C", 30) } }
        assertThrows(ConnectionLostException::class.java) { a.elm.send("010C", 30) }
    }

    @Test
    fun storedCodesRetriedOnceOnBusError() {
        val a = adapter("03" to "CAN ERROR")
        a.elm.initialize()
        assertEquals(false, a.elm.readDtcs(0x03).answered)
        assertEquals(2, a.sent.count { it == "03" })
    }
}
