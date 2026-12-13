package com.omer.obdariza

enum class Severity(val label: String, val color: Int) {
    HIGH("Ciddi – en kısa sürede servise gidin", 0xFFD32F2F.toInt()),
    MEDIUM("Orta – yakında kontrol ettirin", 0xFFF57C00.toInt()),
    LOW("Düşük – acil değil", 0xFF388E3C.toInt()),
}

data class DtcInfo(
    val code: String,
    val description: String,
    val category: String,
    val severity: Severity,
    val manufacturerSpecific: Boolean,
)

object DtcDatabase {

    private val descriptions: Map<String, String> = mapOf(
        "P0010" to "Eksantrik mili ayar (VVT) aktüatör devresi arızası (Bank 1)",
        "P0011" to "Eksantrik mili zamanlaması aşırı avansta (Bank 1)",
        "P0012" to "Eksantrik mili zamanlaması aşırı gecikmede (Bank 1)",
        "P0016" to "Krank mili ve eksantrik mili konumları uyumsuz (Bank 1)",
        "P0030" to "Oksijen sensörü ısıtıcı devresi (Bank 1, Sensör 1)",
        "P0036" to "Oksijen sensörü ısıtıcı devresi (Bank 1, Sensör 2)",
        "P0087" to "Yakıt rayı basıncı çok düşük",
        "P0088" to "Yakıt rayı basıncı çok yüksek",
        "P0093" to "Yakıt sisteminde büyük kaçak tespit edildi",
        "P0100" to "Hava kütle ölçer (MAF) devre arızası",
        "P0101" to "Hava kütle ölçer (MAF) değerleri beklenen aralıkta değil",
        "P0102" to "Hava kütle ölçer (MAF) sinyali düşük",
        "P0103" to "Hava kütle ölçer (MAF) sinyali yüksek",
        "P0106" to "Emme manifoldu basınç (MAP) sensörü değerleri hatalı",
        "P0107" to "Emme manifoldu basınç (MAP) sensörü sinyali düşük",
        "P0108" to "Emme manifoldu basınç (MAP) sensörü sinyali yüksek",
        "P0110" to "Emme havası sıcaklık sensörü devre arızası",
        "P0112" to "Emme havası sıcaklık sensörü sinyali düşük",
        "P0113" to "Emme havası sıcaklık sensörü sinyali yüksek",
        "P0115" to "Motor soğutma suyu sıcaklık sensörü devre arızası",
        "P0116" to "Soğutma suyu sıcaklık sensörü değerleri hatalı",
        "P0117" to "Soğutma suyu sıcaklık sensörü sinyali düşük",
        "P0118" to "Soğutma suyu sıcaklık sensörü sinyali yüksek",
        "P0120" to "Gaz kelebeği konum sensörü (TPS) devre arızası",
        "P0121" to "Gaz kelebeği konum sensörü (TPS) değerleri hatalı",
        "P0122" to "Gaz kelebeği konum sensörü (TPS) sinyali düşük",
        "P0123" to "Gaz kelebeği konum sensörü (TPS) sinyali yüksek",
        "P0125" to "Motor, yakıt kontrolü için yeterli sıcaklığa ulaşmıyor",
        "P0128" to "Termostat arızası – motor geç ısınıyor",
        "P0130" to "Oksijen sensörü devre arızası (Bank 1, Sensör 1)",
        "P0131" to "Oksijen sensörü voltajı düşük (Bank 1, Sensör 1)",
        "P0132" to "Oksijen sensörü voltajı yüksek (Bank 1, Sensör 1)",
        "P0133" to "Oksijen sensörü yavaş tepki veriyor (Bank 1, Sensör 1)",
        "P0134" to "Oksijen sensöründen sinyal yok (Bank 1, Sensör 1)",
        "P0135" to "Oksijen sensörü ısıtıcı arızası (Bank 1, Sensör 1)",
        "P0136" to "Oksijen sensörü devre arızası (Bank 1, Sensör 2)",
        "P0137" to "Oksijen sensörü voltajı düşük (Bank 1, Sensör 2)",
        "P0138" to "Oksijen sensörü voltajı yüksek (Bank 1, Sensör 2)",
        "P0140" to "Oksijen sensöründen sinyal yok (Bank 1, Sensör 2)",
        "P0141" to "Oksijen sensörü ısıtıcı arızası (Bank 1, Sensör 2)",
        "P0171" to "Karışım çok fakir – fazla hava / az yakıt (Bank 1)",
        "P0172" to "Karışım çok zengin – fazla yakıt (Bank 1)",
        "P0174" to "Karışım çok fakir – fazla hava / az yakıt (Bank 2)",
        "P0175" to "Karışım çok zengin – fazla yakıt (Bank 2)",
        "P0190" to "Yakıt rayı basınç sensörü devre arızası",
        "P0191" to "Yakıt rayı basınç sensörü değerleri hatalı",
        "P0200" to "Enjektör devre arızası",
        "P0201" to "1. silindir enjektör devre arızası",
        "P0202" to "2. silindir enjektör devre arızası",
        "P0203" to "3. silindir enjektör devre arızası",
        "P0204" to "4. silindir enjektör devre arızası",
        "P0205" to "5. silindir enjektör devre arızası",
        "P0206" to "6. silindir enjektör devre arızası",
        "P0217" to "Motor aşırı ısınma",
        "P0219" to "Motor izin verilen devrin üzerine çıktı",
        "P0234" to "Turbo basıncı aşırı yüksek",
        "P0299" to "Turbo basıncı düşük (güç kaybı)",
        "P0300" to "Rastgele / birden fazla silindirde tekleme",
        "P0301" to "1. silindirde tekleme",
        "P0302" to "2. silindirde tekleme",
        "P0303" to "3. silindirde tekleme",
        "P0304" to "4. silindirde tekleme",
        "P0305" to "5. silindirde tekleme",
        "P0306" to "6. silindirde tekleme",
        "P0307" to "7. silindirde tekleme",
        "P0308" to "8. silindirde tekleme",
        "P0325" to "Vuruntu sensörü devre arızası",
        "P0327" to "Vuruntu sensörü sinyali düşük",
        "P0328" to "Vuruntu sensörü sinyali yüksek",
        "P0335" to "Krank mili konum sensörü devre arızası",
        "P0336" to "Krank mili konum sensörü değerleri hatalı",
        "P0340" to "Eksantrik mili konum sensörü devre arızası",
        "P0341" to "Eksantrik mili konum sensörü değerleri hatalı",
        "P0351" to "1. ateşleme bobini devre arızası",
        "P0352" to "2. ateşleme bobini devre arızası",
        "P0353" to "3. ateşleme bobini devre arızası",
        "P0354" to "4. ateşleme bobini devre arızası",
        "P0380" to "Kızdırma bujisi devre arızası (dizel)",
        "P0400" to "EGR akış arızası",
        "P0401" to "EGR akışı yetersiz",
        "P0402" to "EGR akışı aşırı",
        "P0403" to "EGR valfi devre arızası",
        "P0420" to "Katalitik konvertör verimi düşük (Bank 1)",
        "P0430" to "Katalitik konvertör verimi düşük (Bank 2)",
        "P0440" to "Yakıt buharı (EVAP) sistemi arızası",
        "P0441" to "Yakıt buharı tahliye akışı hatalı",
        "P0442" to "Yakıt buharı sisteminde küçük kaçak",
        "P0443" to "Yakıt buharı tahliye valfi devre arızası",
        "P0446" to "Yakıt buharı havalandırma kontrol devresi arızası",
        "P0455" to "Yakıt buharı sisteminde büyük kaçak (depo kapağını kontrol edin)",
        "P0456" to "Yakıt buharı sisteminde çok küçük kaçak",
        "P0457" to "Yakıt deposu kapağı gevşek veya yok",
        "P0480" to "Soğutma fanı 1 kontrol devresi arızası",
        "P0500" to "Araç hız sensörü arızası",
        "P0501" to "Araç hız sensörü değerleri hatalı",
        "P0505" to "Rölanti kontrol sistemi arızası",
        "P0506" to "Rölanti devri beklenenden düşük",
        "P0507" to "Rölanti devri beklenenden yüksek",
        "P0520" to "Yağ basıncı sensörü / müşiri devre arızası",
        "P0521" to "Yağ basıncı sensörü değerleri hatalı",
        "P0524" to "Motor yağ basıncı çok düşük",
        "P0560" to "Sistem (akü) voltajı arızası",
        "P0562" to "Sistem (akü) voltajı düşük",
        "P0563" to "Sistem (akü) voltajı yüksek",
        "P0600" to "Motor beyni seri iletişim hatası",
        "P0601" to "Motor beyni hafıza hatası",
        "P0603" to "Motor beyni dahili hafıza (KAM) hatası",
        "P0606" to "Motor beyni işlemci arızası",
        "P0700" to "Şanzıman kontrol sisteminde arıza (şanzıman beyninde ayrıca kod var)",
        "P0705" to "Vites konum sensörü arızası",
        "P0715" to "Şanzıman türbin (giriş) hız sensörü arızası",
        "P0720" to "Şanzıman çıkış hız sensörü arızası",
        "P0730" to "Hatalı vites oranı",
        "P0740" to "Tork konvertörü kilitleme devresi arızası",
        "P2002" to "Partikül filtresi (DPF) verimi düşük",
        "P2096" to "Katalizör sonrası karışım çok fakir (Bank 1)",
        "P2097" to "Katalizör sonrası karışım çok zengin (Bank 1)",
        "P242F" to "Partikül filtresinde (DPF) kül birikimi sınırda",
        "P2463" to "Partikül filtresinde (DPF) aşırı is birikimi",
        "U0100" to "Motor beyni (ECM) ile iletişim kesildi",
        "U0101" to "Şanzıman beyni (TCM) ile iletişim kesildi",
        "U0121" to "ABS beyni ile iletişim kesildi",
        "U0140" to "Gövde kontrol modülü (BCM) ile iletişim kesildi",
    )

    private val highSeverity = setOf(
        "P0016", "P0087", "P0093", "P0217", "P0219", "P0234", "P0335",
        "P0520", "P0521", "P0524", "P0601", "P0606", "U0100",
    )

    private val lowSeverity = setOf(
        "P0030", "P0036", "P0125", "P0128", "P0135", "P0141",
        "P0440", "P0441", "P0442", "P0443", "P0446", "P0455", "P0456", "P0457",
    )

    fun lookup(code: String): DtcInfo {
        val manufacturer = isManufacturerSpecific(code)
        val desc = descriptions[code]
            ?: if (manufacturer) "Üreticiye özel kod – anlamı araç markasına göre değişir. 'İnternette ara' ile markanızla birlikte arayın."
            else "Bu kodun açıklaması uygulamada yok. 'İnternette ara' ile detayına bakabilirsiniz."
        return DtcInfo(code, desc, category(code), severity(code), manufacturer)
    }

    private fun isManufacturerSpecific(code: String): Boolean {
        val d = code.getOrNull(1) ?: return false
        return when (code[0]) {
            'P' -> d == '1' || (d == '3' && code.getOrNull(2)?.let { it in "0123456789" && it < '4' } == true)
            else -> d == '1' || d == '2'
        }
    }

    private fun severity(code: String): Severity = when {
        code in highSeverity -> Severity.HIGH
        code in lowSeverity -> Severity.LOW
        code.startsWith("P030") -> Severity.HIGH // tekleme katalizöre zarar verir
        else -> Severity.MEDIUM
    }

    private fun category(code: String): String = when (code[0]) {
        'C' -> "Şasi (fren, ABS, süspansiyon, direksiyon)"
        'B' -> "Gövde (klima, hava yastığı, kapılar, aydınlatma)"
        'U' -> "Modüller arası iletişim ağı"
        else -> when (code.getOrNull(2)) {
            '0', '1', '2' -> "Yakıt ve hava ölçümü"
            '3' -> "Ateşleme sistemi / tekleme"
            '4' -> "Emisyon kontrol sistemi"
            '5' -> "Hız, rölanti kontrolü ve yardımcı girişler"
            '6' -> "Motor beyni ve çıkış devreleri"
            '7', '8', '9' -> "Şanzıman"
            else -> "Motor ve aktarma organları"
        }
    }
}
