package com.omer.obdariza

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private data class FoundDtc(val code: String, val kinds: MutableList<String>)

    private lateinit var tvStatus: TextView
    private lateinit var tvVehicle: TextView
    private lateinit var tvSummary: TextView
    private lateinit var btnConnect: MaterialButton
    private lateinit var btnRead: MaterialButton
    private lateinit var btnClear: MaterialButton
    private lateinit var progress: View
    private lateinit var dtcContainer: LinearLayout

    private val elmThread = Executors.newSingleThreadExecutor()
    private val elmDispatcher: CoroutineDispatcher = elmThread.asCoroutineDispatcher()
    private var elm: Elm327? = null
    private var busy = false
    private var lastCodes: List<FoundDtc> = emptyList()

    private val prefs by lazy { getSharedPreferences("obd", MODE_PRIVATE) }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) chooseDevice()
            else toast("Bluetooth izni olmadan adaptöre bağlanılamaz.")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvVehicle = findViewById(R.id.tvVehicle)
        tvSummary = findViewById(R.id.tvSummary)
        btnConnect = findViewById(R.id.btnConnect)
        btnRead = findViewById(R.id.btnRead)
        btnClear = findViewById(R.id.btnClear)
        progress = findViewById(R.id.progress)
        dtcContainer = findViewById(R.id.dtcContainer)

        btnConnect.setOnClickListener { if (elm == null) startConnect() else disconnect() }
        btnRead.setOnClickListener { readCodes() }
        btnClear.setOnClickListener { confirmClear() }
        updateUi()
    }

    override fun onDestroy() {
        super.onDestroy()
        elm?.close()
        elmThread.shutdown()
    }

    // ---------- Bağlantı ----------

    private fun startConnect() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            chooseDevice()
        }
    }

    private fun bluetoothAdapter(): BluetoothAdapter? =
        getSystemService(BluetoothManager::class.java)?.adapter

    @SuppressLint("MissingPermission")
    private fun chooseDevice() {
        val adapter = bluetoothAdapter()
        if (adapter == null) {
            toast("Bu telefonda Bluetooth yok.")
            return
        }
        if (!adapter.isEnabled) {
            AlertDialog.Builder(this)
                .setTitle("Bluetooth kapalı")
                .setMessage("Lütfen Bluetooth'u açın, sonra tekrar Bağlan'a basın.")
                .setPositiveButton("Ayarları aç") { _, _ -> openBluetoothSettings() }
                .setNegativeButton("Vazgeç", null)
                .show()
            return
        }
        val devices = adapter.bondedDevices
            .sortedByDescending { looksLikeObd(it) }
        if (devices.isEmpty()) {
            showPairingHelp()
            return
        }
        val lastAddress = prefs.getString("last_device", null)
        val names = devices.map { d ->
            val name = d.name ?: "Adsız cihaz"
            if (d.address == lastAddress) "$name  (son kullanılan)" else name
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Adaptörü seçin")
            .setItems(names) { _, i -> connectTo(devices[i]) }
            .setNeutralButton("Listede yok") { _, _ -> showPairingHelp() }
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun looksLikeObd(d: BluetoothDevice): Boolean {
        val n = (d.name ?: "").uppercase()
        return n.contains("OBD") || n.contains("ELM") || n.contains("V-LINK") || n.contains("CAR")
    }

    private fun showPairingHelp() {
        AlertDialog.Builder(this)
            .setTitle("Önce eşleştirme gerekli")
            .setMessage(
                "1) Adaptörü aracın OBD soketine takın (genelde direksiyonun altında).\n" +
                    "2) Kontağı açın (motoru çalıştırmanız gerekmez).\n" +
                    "3) Telefonun Bluetooth ayarlarında \"OBDII\" adlı cihazı eşleştirin.\n" +
                    "   Şifre sorarsa: 1234 veya 0000\n" +
                    "4) Uygulamaya dönüp Bağlan'a basın."
            )
            .setPositiveButton("Bluetooth ayarları") { _, _ -> openBluetoothSettings() }
            .setNegativeButton("Tamam", null)
            .show()
    }

    private fun openBluetoothSettings() {
        startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    @SuppressLint("MissingPermission")
    private fun connectTo(device: BluetoothDevice) {
        runTask("Bağlanılıyor: ${device.name ?: device.address}…") {
            val e = withContext(elmDispatcher) {
                val conn = Elm327.connect(device)
                try {
                    conn.initialize()
                } catch (ex: Exception) {
                    conn.close()
                    throw ex
                }
                conn
            }
            elm = e
            prefs.edit().putString("last_device", device.address).apply()
            val protocol = if (e.isCan) "CAN" else "OBD (eski protokol)"
            tvVehicle.text = "Adaptör: ${device.name ?: device.address} · $protocol"
            readCodesInternal()
        }
    }

    private fun disconnect() {
        elm?.close()
        elm = null
        lastCodes = emptyList()
        dtcContainer.removeAllViews()
        tvVehicle.text = ""
        tvSummary.text = ""
        updateUi()
    }

    // ---------- Hata kodları ----------

    private fun readCodes() = runTask("Hata kodları okunuyor…") { readCodesInternal() }

    private suspend fun readCodesInternal() {
        val e = elm ?: return
        val result = withContext(elmDispatcher) {
            val found = linkedMapOf<String, FoundDtc>()
            fun add(codes: List<String>, kind: String) =
                codes.forEach { found.getOrPut(it) { FoundDtc(it, mutableListOf()) }.kinds += kind }
            add(e.readDtcs(0x03), "Kayıtlı")
            add(e.readDtcs(0x07), "Bekleyen")
            add(e.readDtcs(0x0A), "Kalıcı")
            Triple(found.values.toList(), e.readMilStatus(), e.readVoltage())
        }
        val (codes, mil, voltage) = result
        lastCodes = codes
        showCodes(codes, mil, voltage)
    }

    private fun showCodes(codes: List<FoundDtc>, mil: Pair<Boolean, Int>?, voltage: String?) {
        dtcContainer.removeAllViews()
        val parts = mutableListOf<String>()
        mil?.let { parts += if (it.first) "Arıza lambası: YANIYOR" else "Arıza lambası: sönük" }
        voltage?.let { parts += "Akü: $it" }
        tvStatus.text = parts.joinToString("   ·   ").ifEmpty { "Bağlı" }

        tvSummary.text = if (codes.isEmpty()) "✓ Hata kodu bulunamadı." else "${codes.size} hata kodu bulundu"
        codes.forEach { dtcContainer.addView(buildCard(it)) }
    }

    private fun buildCard(found: FoundDtc): View {
        val info = DtcDatabase.lookup(found.code)
        val view = layoutInflater.inflate(R.layout.item_dtc, dtcContainer, false) as MaterialCardView
        view.findViewById<TextView>(R.id.tvCode).text = info.code
        view.findViewById<TextView>(R.id.tvKind).text = found.kinds.joinToString(" · ")
        view.findViewById<TextView>(R.id.tvDesc).text = info.description
        view.findViewById<TextView>(R.id.tvCategory).text = info.category
        view.findViewById<TextView>(R.id.tvSeverity).apply {
            text = "● ${info.severity.label}"
            setTextColor(info.severity.color)
            setTypeface(typeface, Typeface.BOLD)
        }
        view.findViewById<Button>(R.id.btnSearch).setOnClickListener {
            val q = Uri.encode("${info.code} arıza kodu")
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$q")))
            } catch (ex: Exception) {
                toast("Tarayıcı açılamadı.")
            }
        }
        return view
    }

    private fun confirmClear() {
        val list = if (lastCodes.isEmpty()) "Şu an görüntülenen kod yok."
        else lastCodes.joinToString("\n") { "• ${it.code}" }
        AlertDialog.Builder(this)
            .setTitle("Hata kodları silinsin mi?")
            .setMessage(
                "$list\n\n" +
                    "Not: OBD2 standardı kodları tek tek silmeye izin vermez; motor beynindeki " +
                    "tüm kayıtlı ve bekleyen kodlar birlikte silinir, arıza lambası söner.\n\n" +
                    "• Arıza giderilmediyse kod kısa süre içinde geri gelir.\n" +
                    "• \"Kalıcı\" kodlar silinemez, araç arızanın düzeldiğini kendisi doğrulayınca kaybolur.\n" +
                    "• Silme sırasında kontak açık, motor kapalı olmalı."
            )
            .setPositiveButton("Hepsini sil") { _, _ -> clearCodes() }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    private fun clearCodes() = runTask("Kodlar siliniyor…") {
        val e = elm ?: return@runTask
        val before = lastCodes.map { it.code }.toSet()
        val ok = withContext(elmDispatcher) { e.clearDtcs() }
        if (!ok) {
            toast("Araç silme komutunu kabul etmedi. Motoru kapatıp kontağı açık bırakarak tekrar deneyin.")
            return@runTask
        }
        delay(1500)
        readCodesInternal()
        val back = lastCodes.map { it.code }.filter { it in before }
        val msg = if (back.isEmpty()) "Kodlar silindi."
        else "Silindi, ama ${back.joinToString()} hemen geri geldi: arıza hâlâ devam ediyor."
        AlertDialog.Builder(this).setMessage(msg).setPositiveButton("Tamam", null).show()
    }

    // ---------- Yardımcılar ----------

    private fun runTask(message: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        tvStatus.text = message
        updateUi()
        lifecycleScope.launch {
            try {
                block()
            } catch (ex: Exception) {
                val msg = ex.message ?: ex.javaClass.simpleName
                if (elm != null && msg.contains("koptu")) disconnect()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Hata")
                    .setMessage(msg)
                    .setPositiveButton("Tamam", null)
                    .show()
                if (elm == null) tvStatus.text = "Bağlı değil"
            } finally {
                busy = false
                updateUi()
            }
        }
    }

    private fun updateUi() {
        val connected = elm != null
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        btnConnect.text = if (connected) "Bağlantıyı kes" else "Bağlan"
        btnConnect.isEnabled = !busy
        btnRead.isEnabled = connected && !busy
        btnClear.isEnabled = connected && !busy
        if (!connected && !busy) tvStatus.text = "Bağlı değil"
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
