package com.omer.obdariza

import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** GitHub sürümlerinden yeni APK kontrolü. Sürüm numarası = derleme sırası (obd-v1.0.N). */
object Updater {
    private const val REPO = "ofb18/ev-butce"
    private const val API = "https://api.github.com/repos/$REPO/releases?per_page=20"
    private val TAG = Regex("\"tag_name\"\\s*:\\s*\"obd-v1\\.0\\.(\\d+)\"")

    fun apkUrl(n: Int) = "https://github.com/$REPO/releases/download/obd-v1.0.$n/obd-ariza-1.0.$n.apk"

    /** Sürüm listesindeki en yüksek OBD sürüm numarası. */
    fun latestFrom(json: String): Int? = TAG.findAll(json).map { it.groupValues[1].toInt() }.maxOrNull()

    /** Ağ çağrısı: arka planda çalıştırılmalı. Hata olursa null (sessizce geçilir). */
    fun fetchLatest(): Int? = try {
        val c = URL(API).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode == 200) latestFrom(c.inputStream.bufferedReader().readText()) else null
        } finally {
            c.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    /** APK'yı indirir; ilerleme 0..100. */
    fun download(n: Int, target: File, onProgress: (Int) -> Unit) {
        val c = URL(apkUrl(n)).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 30000
        c.instanceFollowRedirects = true
        try {
            if (c.responseCode != 200) throw java.io.IOException("İndirme başarısız (HTTP ${c.responseCode})")
            val total = c.contentLengthLong
            target.parentFile?.mkdirs()
            val tmp = File(target.path + ".part")
            c.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        done += r
                        if (total > 0) {
                            val p = (done * 100 / total).toInt()
                            if (p != last) { last = p; onProgress(p) }
                        }
                    }
                }
            }
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        } finally {
            c.disconnect()
        }
    }
}
