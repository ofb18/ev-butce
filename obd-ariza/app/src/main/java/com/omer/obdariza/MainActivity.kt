package com.omer.obdariza

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.tabs.TabLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private data class FoundDtc(val code: String, val kinds: MutableList<String>)

    // Ortak
    private lateinit var tvStatus: TextView
    private lateinit var tvVehicle: TextView
    private lateinit var btnConnect: MaterialButton
    private lateinit var progress: View
    private lateinit var tabs: TabLayout
    private lateinit var pages: List<View>

    // Arızalar
    private lateinit var tvSummary: TextView
    private lateinit var btnRead: MaterialButton
    private lateinit var btnClear: MaterialButton
    private lateinit var dtcContainer: LinearLayout

    // Canlı veri
    private lateinit var tvRpm: TextView
    private lateinit var tvSpeed: TextView
    private lateinit var rpmBar: LinearProgressIndicator
    private lateinit var liveGrid: GridLayout
    private lateinit var tvLiveRate: TextView
    private lateinit var btnRecord: MaterialButton
    private lateinit var btnLpg: MaterialButton
    private lateinit var tvTripTitle: TextView
    private lateinit var chart: LineChartView
    private lateinit var tvTripSummary: TextView
    private lateinit var btnShareCsv: MaterialButton
    private val valueViews = mutableMapOf<Int, TextView>()

    // Araç bilgisi
    private lateinit var btnInfo: MaterialButton
    private lateinit var tvReadinessSummary: TextView
    private lateinit var readinessContainer: LinearLayout
    private lateinit var tvFreeze: TextView
    private lateinit var tvVin: TextView
    private var infoLoaded = false

    private val elmThread = Executors.newSingleThreadExecutor()
    private val elmDispatcher: CoroutineDispatcher = elmThread.asCoroutineDispatcher()
    private var elm: Elm327? = null
    private var busy = false
    private var lastCodes: List<FoundDtc> = emptyList()

    private var liveJob: Job? = null
    private val latest = mutableMapOf<Int, Double>()
    private var trip: TripLog? = null
    private var lastTrip: TripLog? = null

    private val prefs by lazy { getSharedPreferences("obd", MODE_PRIVATE) }

    private var fuelType: FuelType
        get() = if (prefs.getString("fuel_type", null) == FuelType.LPG.name) FuelType.LPG else FuelType.PETROL
        set(v) = prefs.edit().putString("fuel_type", v.name).apply()
    private var displacementL: Double
        get() = prefs.getFloat("engine_l", 1.4f).toDouble()
        set(v) = prefs.edit().putFloat("engine_l", v.toFloat()).apply()
    private var fuelSource: FuelSource? = null

    /** İzin ekranından dönünce kurulacak APK. */
    private var pendingApk: File? = null

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) chooseDevice()
            else toast("Bluetooth izni olmadan adaptöre bağlanılamaz.")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Tema sürüş sırasında değişirse ekran (ve bağlantı) yeniden kurulmasın; açılıştaki tema kalır
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        delegate.localNightMode =
            if (night == Configuration.UI_MODE_NIGHT_YES) AppCompatDelegate.MODE_NIGHT_YES
            else AppCompatDelegate.MODE_NIGHT_NO
        setContentView(R.layout.activity_main)
        val versionName = packageManager.getPackageInfo(packageName, 0).versionName
        title = "${getString(R.string.app_name)} $versionName"

        tvStatus = findViewById(R.id.tvStatus)
        tvVehicle = findViewById(R.id.tvVehicle)
        btnConnect = findViewById(R.id.btnConnect)
        progress = findViewById(R.id.progress)
        tabs = findViewById(R.id.tabs)
        pages = listOf(findViewById(R.id.pageFaults), findViewById(R.id.pageLive), findViewById(R.id.pageInfo))

        tvSummary = findViewById(R.id.tvSummary)
        btnRead = findViewById(R.id.btnRead)
        btnClear = findViewById(R.id.btnClear)
        dtcContainer = findViewById(R.id.dtcContainer)

        tvRpm = findViewById(R.id.tvRpm)
        tvSpeed = findViewById(R.id.tvSpeed)
        rpmBar = findViewById(R.id.rpmBar)
        liveGrid = findViewById(R.id.liveGrid)
        tvLiveRate = findViewById(R.id.tvLiveRate)
        btnRecord = findViewById(R.id.btnRecord)
        btnLpg = findViewById(R.id.btnLpg)
        tvTripTitle = findViewById(R.id.tvTripTitle)
        chart = findViewById(R.id.chart)
        tvTripSummary = findViewById(R.id.tvTripSummary)
        btnShareCsv = findViewById(R.id.btnShareCsv)

        btnInfo = findViewById(R.id.btnInfo)
        tvReadinessSummary = findViewById(R.id.tvReadinessSummary)
        readinessContainer = findViewById(R.id.readinessContainer)
        tvFreeze = findViewById(R.id.tvFreeze)
        tvVin = findViewById(R.id.tvVin)

        btnConnect.setOnClickListener { if (elm == null) startConnect() else disconnect() }
        btnRead.setOnClickListener { readCodes() }
        btnClear.setOnClickListener { confirmClear() }
        btnRecord.setOnClickListener { if (trip == null) startTrip() else stopTrip() }
        btnLpg.setOnClickListener { markLpg() }
        btnShareCsv.setOnClickListener { shareCsv() }
        btnInfo.setOnClickListener { readVehicleInfo() }

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = onTabChanged(tab.position)
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })

        buildLiveGrid()
        updateUi()
        checkForUpdate()
    }

    override fun onResume() {
        super.onResume()
        pendingApk?.let { if (canInstall()) { pendingApk = null; launchInstall(it) } }
        if (tabs.selectedTabPosition == 1) startLive()
    }

    override fun onPause() {
        super.onPause()
        if (trip == null) stopLive() // kayıt sürüyorsa arka planda devam etsin
    }

    override fun onDestroy() {
        super.onDestroy()
        liveJob?.cancel()
        elm?.close()
        elmThread.shutdown()
    }

    private fun onTabChanged(pos: Int) {
        pages.forEachIndexed { i, v -> v.visibility = if (i == pos) View.VISIBLE else View.GONE }
        if (pos == 1) startLive() else if (trip == null) stopLive()
        if (pos == 2 && elm != null && !infoLoaded) readVehicleInfo()
    }

    // ================= Bağlantı =================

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
        val devices = adapter.bondedDevices.sortedByDescending { looksLikeObd(it) }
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
            val protocol = when (e.isCan) {
                true -> "CAN"
                false -> "OBD (eski protokol)"
                null -> "protokol bilinmiyor"
            }
            tvVehicle.text = "Adaptör: ${device.name ?: device.address} · $protocol"
            resetLiveValues()
            buildLiveGrid()
            try {
                readCodesInternal()
            } finally {
                // Canlı veri sekmesindeyken bağlanıldıysa okuma hemen başlasın
                if (tabs.selectedTabPosition == 1 &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) startLive()
            }
        }
    }

    private fun disconnect() {
        if (trip != null) stopTrip()
        stopLive()
        elm?.close()
        elm = null
        lastCodes = emptyList()
        infoLoaded = false
        dtcContainer.removeAllViews()
        tvVehicle.text = ""
        tvSummary.text = ""
        tvLiveRate.text = ""
        resetLiveValues()
        updateUi()
    }

    // ================= Hata kodları =================

    private fun readCodes() = runTask("Hata kodları okunuyor…") { readCodesInternal() }

    private class CodeScan(
        val codes: List<FoundDtc>,
        val stored: DtcReply,
        val pendingAnswered: Boolean,
        val mil: Pair<Boolean, Int>?,
        val voltage: String?,
    )

    /** Kodları okuyup gösterir; kayıtlı kod listesine ne kadar güvenilebileceğini döndürür. */
    private suspend fun readCodesInternal(): ReadStatus {
        val e = elm ?: return ReadStatus.FAILED
        // Okuma yarıda kalırsa önceki sonuç ekranda kalmasın
        tvSummary.text = ""
        dtcContainer.removeAllViews()
        lastCodes = emptyList()
        val result = withContext(elmDispatcher) {
            val found = linkedMapOf<String, FoundDtc>()
            fun add(codes: List<String>, kind: String) =
                codes.forEach { found.getOrPut(it) { FoundDtc(it, mutableListOf()) }.kinds += kind }
            val stored = e.readDtcs(0x03)
            val pending = e.readDtcs(0x07)
            add(stored.codes, "Kayıtlı")
            add(pending.codes, "Bekleyen")
            add(e.readDtcs(0x0A).codes, "Kalıcı")
            CodeScan(found.values.toList(), stored, pending.complete, e.readMilStatus(), e.readVoltage())
        }
        lastCodes = result.codes
        val status = ObdParser.readStatus(result.stored, result.mil)
        showCodes(result, status, e.isCan != null)
        return status
    }

    private fun showCodes(scan: CodeScan, status: ReadStatus, protocolKnown: Boolean) {
        val codes = scan.codes
        val mil = scan.mil
        val voltage = scan.voltage
        dtcContainer.removeAllViews()
        val parts = mutableListOf<String>()
        mil?.let { parts += if (it.first) "Arıza lambası: YANIYOR" else "Arıza lambası: sönük" }
        voltage?.let { parts += "Akü: $it" }
        tvStatus.text = parts.joinToString("   ·   ").ifEmpty { "Bağlı" }

        tvSummary.text = when {
            !protocolKnown ->
                "⚠ Adaptör araç protokolünü bildirmedi. Yanlış kod göstermemek için kodlar okunmadı."
            status == ReadStatus.FAILED ->
                "⚠ Kayıtlı hata kodları okunamadı. Kontağın açık olduğundan emin olup tekrar deneyin."
            status == ReadStatus.PARTIAL && mil != null && mil.second > scan.stored.count ->
                "⚠ Araç ${mil.second} kayıtlı kod bildiriyor, ${scan.stored.count} tanesi okunabildi. Tekrar deneyin."
            status == ReadStatus.PARTIAL ->
                "⚠ Kodlar eksik okunmuş olabilir. Tekrar deneyin."
            codes.isNotEmpty() -> "${codes.size} hata kodu bulundu"
            scan.pendingAnswered -> "✓ Hata kodu bulunamadı."
            else -> "✓ Kayıtlı hata kodu yok. (Bekleyen kodlar okunamadı.)"
        }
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
        view.findViewById<Button>(R.id.btnSearch).setOnClickListener { searchWeb("${info.code} arıza kodu") }
        return view
    }

    private fun searchWeb(query: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))))
        } catch (ex: Exception) {
            toast("Tarayıcı açılamadı.")
        }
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
                    "• Silme işlemi muayene hazırlık testlerini sıfırlar; muayeneden hemen önce silmeyin.\n" +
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
        infoLoaded = false
        delay(1500)
        val status = readCodesInternal()
        val back = lastCodes.map { it.code }.filter { it in before }
        val msg = when {
            back.isNotEmpty() -> "Silindi, ama ${back.joinToString()} hemen geri geldi: arıza hâlâ devam ediyor."
            status != ReadStatus.OK ->
                "Araç silme komutunu onayladı, ama kodlar tekrar okunamadı. \"Hataları oku\" ile kontrol edin."
            else -> "Kodlar silindi."
        }
        AlertDialog.Builder(this).setMessage(msg).setPositiveButton("Tamam", null).show()
    }

    // ================= Canlı veri =================

    private fun liveDefs(): List<PidDef> {
        val e = elm
        return Pids.LIVE.filter { e == null || e.isSupported(it.pid) }
    }

    /** Tüketim için her turda okunacak PID'ler (araç yakıt akışı, MAF ya da MAP). */
    private fun fuelFastPids(): Set<Int> {
        val e = elm ?: return emptySet()
        return Fuel.fastPids(e::isSupported, e.diesel == true)
    }

    private fun fuelAvailable(): Boolean = elm == null || fuelFastPids().isNotEmpty()

    private fun computeFuel() {
        val r = Fuel.compute(latest, fuelType, elm?.diesel == true, displacementL)
        fuelSource = r?.source
        if (r == null) {
            latest.remove(Pids.FUEL_LPH.pid)
            latest.remove(Pids.FUEL_L100.pid)
            return
        }
        latest[Pids.FUEL_LPH.pid] = r.litersPerHour
        val per100 = r.per100km(latest[Pids.SPEED.pid])
        if (per100 != null) latest[Pids.FUEL_L100.pid] = per100 else latest.remove(Pids.FUEL_L100.pid)
    }

    private fun showFuelSettings() {
        val view = layoutInflater.inflate(R.layout.dialog_fuel, null)
        val group = view.findViewById<android.widget.RadioGroup>(R.id.rgFuel)
        val etDisp = view.findViewById<android.widget.EditText>(R.id.etDisplacement)
        val tvSource = view.findViewById<TextView>(R.id.tvFuelSource)
        group.check(if (fuelType == FuelType.LPG) R.id.rbLpg else R.id.rbPetrol)
        etDisp.setText(Fuel.format(displacementL))
        tvSource.text = when (fuelSource) {
            null -> "Hesap kaynağı: henüz veri yok."
            else -> "Hesap kaynağı: ${fuelSource!!.label}." +
                if (fuelSource == FuelSource.MAP) "\nBu yöntem motor hacmine göre tahmin yapar." else ""
        }
        AlertDialog.Builder(this)
            .setTitle("Yakıt hesabı")
            .setView(view)
            .setPositiveButton("Kaydet") { _, _ ->
                fuelType = if (group.checkedRadioButtonId == R.id.rbLpg) FuelType.LPG else FuelType.PETROL
                etDisp.text.toString().replace(',', '.').toDoubleOrNull()
                    ?.takeIf { it in 0.6..6.0 }?.let { displacementL = it }
                buildLiveGrid()
                computeFuel()
                renderLive()
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }

    /** Devir ve hız dışındaki değerler için kart ızgarası. */
    private fun buildLiveGrid() {
        liveGrid.removeAllViews()
        valueViews.clear()
        val fuelCards = if (fuelAvailable()) Pids.DERIVED else emptyList()
        for (def in fuelCards + liveDefs()) {
            if (def.pid in Pids.FAST) continue
            val card = layoutInflater.inflate(R.layout.item_value, liveGrid, false)
            card.findViewById<TextView>(R.id.tvName).text =
                if (def in Pids.DERIVED) "${def.name} · ${fuelType.label} (${def.unit})"
                else "${def.name} (${def.unit})"
            if (def in Pids.DERIVED) card.setOnClickListener { showFuelSettings() }
            valueViews[def.pid] = card.findViewById(R.id.tvValue)
            card.layoutParams = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1f),
            ).apply {
                width = 0
                val m = (4 * resources.displayMetrics.density).toInt()
                setMargins(m, m, m, m)
            }
            liveGrid.addView(card)
        }
    }

    private fun startLive() {
        val e = elm ?: return
        if (liveJob?.isActive == true) return
        liveJob = lifecycleScope.launch {
            val defs = liveDefs()
            val fuelPids = fuelFastPids()
            val fuelDefs = (listOf(Pids.FUEL_RATE) + defs).filter { it.pid in fuelPids }.distinct()
            val fast = defs.filter { it.pid in Pids.FAST } + fuelDefs
            val slow = defs.filter { it.pid !in Pids.FAST && it.pid !in fuelPids }
            var i = 0
            var cycles = 0
            var misses = 0
            var t0 = System.currentTimeMillis()
            while (isActive && elm === e) {
                val batch = fast + listOfNotNull(slow.getOrNull(if (slow.isEmpty()) 0 else i % slow.size))
                i++
                val values = try {
                    withContext(elmDispatcher) {
                        batch.mapNotNull { d -> e.readPid(d)?.let { d.pid to it } }.toMap()
                    }
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    showError(ex.message ?: "Bağlantı koptu")
                    disconnect()
                    break
                }
                if (values.isEmpty()) {
                    misses++
                    if (misses >= 5) {
                        resetLiveValues() // eski değerler güncelmiş gibi kalmasın
                        tvLiveRate.text = "Araç yanıt vermiyor. Kontak kapandı mı?"
                        delay(1000)
                    }
                } else {
                    misses = 0
                }
                latest.putAll(values)
                computeFuel()
                renderLive()
                trip?.let { t ->
                    if (values.isNotEmpty()) {
                        val startedBefore = t.engineStartMs() != null
                        t.add(latest)
                        // Motor yeni çalıştı: ilk dakikalar benzinle yanar
                        if (!startedBefore && t.engineStartMs() != null && t.lpgSwitchMs == null) {
                            setFuel(FuelType.PETROL)
                        }
                    }
                    btnRecord.text = "Kaydı durdur  (${t.durationSec / 60}:${"%02d".format(t.durationSec % 60)})"
                }
                cycles++
                val now = System.currentTimeMillis()
                if (now - t0 >= 3000 && misses < 5) {
                    val hz = cycles * 1000.0 / (now - t0)
                    tvLiveRate.text = String.format(Locale("tr", "TR"), "Tazeleme: saniyede %.1f tur", hz) +
                        (fuelSource?.let { "\nTüketim: ${it.label}, ${fuelType.label} (değiştirmek için karta dokunun)" } ?: "")
                    cycles = 0
                    t0 = now
                }
            }
        }
    }

    private fun stopLive() {
        liveJob?.cancel()
        liveJob = null
    }

    private fun resetLiveValues() {
        latest.clear()
        tvRpm.text = "—"
        tvSpeed.text = "—"
        rpmBar.setProgressCompat(0, false)
        valueViews.values.forEach { it.text = "—" }
        fuelSource = null
    }

    private fun renderLive() {
        latest[Pids.RPM.pid]?.let {
            tvRpm.text = Pids.RPM.format(it)
            rpmBar.setProgressCompat(it.toInt().coerceAtMost(7000), false)
        }
        latest[Pids.SPEED.pid]?.let { tvSpeed.text = Pids.SPEED.format(it) }
        for ((pid, tv) in valueViews) {
            val d = Pids.byPid(pid) ?: continue
            tv.text = latest[pid]?.let { d.format(it) } ?: if (pid == Pids.FUEL_L100.pid && latest[Pids.FUEL_LPH.pid] != null) "duruyor" else "—"
        }
    }

    // ================= Sürüş kaydı =================

    private fun setFuel(f: FuelType) {
        if (fuelType == f) return
        fuelType = f
        buildLiveGrid()
        computeFuel()
        renderLive()
    }

    private fun markLpg() {
        val t = trip ?: return
        t.markLpgSwitch()
        setFuel(FuelType.LPG)
        btnLpg.isEnabled = false
        val d = t.lpgDelaySec()
        btnLpg.text = if (d != null) "LPG'ye geçti ✓  (çalıştıktan ${d / 60}:${"%02d".format(d % 60)} sonra)"
        else "LPG'ye geçti ✓"
    }

    private fun startTrip() {
        if (elm == null) {
            toast("Önce adaptöre bağlanın.")
            return
        }
        trip = TripLog()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        btnRecord.text = "Kaydı durdur"
        btnLpg.text = "LPG'ye geçti"
        btnLpg.isEnabled = true
        btnLpg.visibility = View.VISIBLE
        startLive()
    }

    private fun stopTrip() {
        val t = trip ?: return
        trip = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        btnRecord.text = "Sürüş kaydını başlat"
        btnLpg.visibility = View.GONE
        if (tabs.selectedTabPosition != 1) stopLive()
        if (t.rows.isEmpty()) {
            toast("Kayıtta veri yok.")
            return
        }
        lastTrip = t
        tvTripTitle.visibility = View.VISIBLE
        chart.visibility = View.VISIBLE
        btnShareCsv.visibility = View.VISIBLE
        chart.setSeries(
            listOf(
                LineChartView.Series("Hız", 0xFF1565C0.toInt(), t.series(Pids.SPEED.pid)),
                LineChartView.Series("Devir", 0xFFE65100.toInt(), t.series(Pids.RPM.pid)),
            )
        )
        tvTripSummary.text = t.summary(fuelType.label)
    }

    private fun shareCsv() {
        val t = lastTrip ?: return
        try {
            val dir = File(cacheDir, "trips").apply { mkdirs() }
            val file = File(dir, t.fileName())
            file.writeText(t.toCsv(), Charsets.UTF_8)
            val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/csv"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Sürüş kaydı ${t.fileName()}")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "Kaydı paylaş"))
        } catch (ex: Exception) {
            showError("Dosya paylaşılamadı: ${ex.message}")
        }
    }

    // ================= Araç bilgisi =================

    private fun readVehicleInfo() {
        if (elm == null) {
            toast("Önce adaptöre bağlanın.")
            return
        }
        val wasLive = liveJob?.isActive == true
        stopLive()
        runTask("Araç bilgileri okunuyor…") {
            val e = elm ?: return@runTask
            val readiness = withContext(elmDispatcher) { e.readReadiness() }
            showReadiness(readiness)
            val freeze = withContext(elmDispatcher) { e.readFreezeFrame() }
            showFreeze(freeze)
            val vin = withContext(elmDispatcher) { e.readVin() }
            showVin(vin)
            infoLoaded = true
            tvStatus.text = "Bağlı"
            if (wasLive || trip != null) startLive()
        }
    }

    private fun showReadiness(r: Readiness?) {
        readinessContainer.removeAllViews()
        if (r == null) {
            tvReadinessSummary.text = "Araç bu bilgiyi vermedi."
            return
        }
        val bad = r.incomplete
        tvReadinessSummary.text = when {
            r.milOn -> "✗ Arıza lambası yanıyor – bu haliyle muayeneden geçmez."
            bad.isEmpty() -> "✓ Tüm testler tamam – muayeneye hazır görünüyor."
            else -> "⚠ ${bad.size} test tamamlanmadı. Kod sildiyseniz ya da akü söküldüyse, " +
                "şehir içi + şehir dışı karışık 50–100 km sürüşten sonra tekrar kontrol edin."
        }
        tvReadinessSummary.setTextColor(
            when {
                r.milOn -> Severity.HIGH.color
                bad.isEmpty() -> Severity.LOW.color
                else -> Severity.MEDIUM.color
            }
        )
        for (m in r.monitors) {
            val tv = TextView(this)
            tv.text = if (m.complete) "✓  ${m.name}" else "✗  ${m.name} – tamamlanmadı"
            tv.setTextColor(if (m.complete) Severity.LOW.color else Severity.MEDIUM.color)
            tv.textSize = 15f
            tv.setPadding(0, 6, 0, 6)
            readinessContainer.addView(tv)
        }
        val engine = TextView(this)
        engine.text = if (r.diesel) "Motor tipi: dizel" else "Motor tipi: benzinli"
        engine.alpha = 0.6f
        engine.setPadding(0, 8, 0, 0)
        readinessContainer.addView(engine)
    }

    private fun showFreeze(f: Pair<String, List<Pair<PidDef, Double>>>?) {
        if (f == null) {
            tvFreeze.text = "Kayıtlı donmuş çerçeve yok (arıza kodu yoksa normaldir)."
            return
        }
        val (code, values) = f
        val info = DtcDatabase.lookup(code)
        val sb = StringBuilder("Tetikleyen kod: $code – ${info.description}\n")
        values.forEach { (d, v) -> sb.append("\n• ${d.name}: ${d.format(v)} ${d.unit}") }
        if (values.isEmpty()) sb.append("\nAraç çerçeve değerlerini vermedi.")
        tvFreeze.text = sb.toString()
    }

    private fun showVin(vin: String?) {
        if (vin == null) {
            tvVin.text = "Araç şasi numarasını vermedi (eski protokollü araçlarda yaygın; şasi numarası ruhsatta yazar)."
            return
        }
        val sb = StringBuilder(vin)
        Pids.vinMaker(vin)?.let { sb.append("\nÜretici: $it") }
        Pids.vinYear(vin)?.let { sb.append("\nModel yılı (VIN'e göre): $it") }
        sb.append("\n\nRuhsattaki şasi numarasıyla karşılaştırabilirsiniz.")
        tvVin.text = sb.toString()
    }

    // ================= Yardımcılar =================

    private fun runTask(message: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        tvStatus.text = message
        updateUi()
        val elmAtStart = elm
        lifecycleScope.launch {
            try {
                block()
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                val msg = ex.message ?: ex.javaClass.simpleName
                val lost = ex is ConnectionLostException
                // Aynı kopmayı canlı veri döngüsü zaten bildirdiyse ikinci uyarı gösterme
                val alreadyHandled = lost && elmAtStart != null && elm == null
                if (lost && elm != null) disconnect()
                if (!alreadyHandled) showError(msg)
                tvStatus.text = if (elm == null) "Bağlı değil" else "Bağlı"
            } finally {
                busy = false
                updateUi()
            }
        }
    }

    private fun showError(msg: String) {
        AlertDialog.Builder(this)
            .setTitle("Hata")
            .setMessage(msg)
            .setPositiveButton("Tamam", null)
            .show()
    }

    private fun updateUi() {
        val connected = elm != null
        progress.visibility = if (busy) View.VISIBLE else View.GONE
        btnConnect.text = if (connected) "Bağlantıyı kes" else "Bağlan"
        btnConnect.isEnabled = !busy
        btnRead.isEnabled = connected && !busy
        btnClear.isEnabled = connected && !busy
        btnInfo.isEnabled = connected && !busy
        btnRecord.isEnabled = connected || trip != null
        if (!connected && !busy) tvStatus.text = "Bağlı değil"
    }

    // ================= Güncelleme =================

    private fun currentVersion(): Long {
        val info = packageManager.getPackageInfo(packageName, 0)
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }

    private fun checkForUpdate() {
        lifecycleScope.launch {
            val latest = withContext(Dispatchers.IO) { Updater.fetchLatest() } ?: return@launch
            val current = currentVersion()
            if (latest <= current || isFinishing) return@launch
            AlertDialog.Builder(this@MainActivity)
                .setTitle("Yeni sürüm var")
                .setMessage("Yüklü: 1.0.$current\nYeni: 1.0.$latest\n\nŞimdi güncellensin mi?")
                .setPositiveButton("Güncelle") { _, _ -> downloadUpdate(latest) }
                .setNegativeButton("Sonra", null)
                .show()
        }
    }

    private fun downloadUpdate(n: Int) {
        val dlg = AlertDialog.Builder(this)
            .setTitle("Güncelleme indiriliyor")
            .setMessage("%0")
            .setCancelable(false)
            .show()
        lifecycleScope.launch {
            val file = File(File(cacheDir, "updates"), "obd-ariza.apk")
            try {
                withContext(Dispatchers.IO) {
                    Updater.download(n, file) { p -> runOnUiThread { dlg.setMessage("%$p") } }
                }
                dlg.dismiss()
                if (canInstall()) {
                    launchInstall(file)
                } else {
                    pendingApk = file
                    toast("Bu uygulamaya \"bilinmeyen uygulamaları yükle\" izni verip geri dönün, kurulum başlayacak.")
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                dlg.dismiss()
                showError("Güncelleme indirilemedi: ${e.message ?: "bağlantı hatası"}")
            }
        }
    }

    private fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls()

    private fun launchInstall(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(i)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
