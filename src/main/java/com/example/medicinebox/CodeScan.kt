package com.example.medicinebox

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/** نتيجة فهم الكود المقروء من علبة الدواء */
sealed class CodeResult {
    /** QR فيه رابط (غالبًا النشرة الإلكترونية) */
    data class Link(val url: String, val host: String, val egyGov: Boolean) : CodeResult()

    /** كود التتبع GS1 DataMatrix: رقم المنتج، الصلاحية (سنة*100+شهر)، التشغيلة */
    data class Gs1(val gtin: String, val expiryYm: Int?, val batch: String) : CodeResult()

    /** باركود خطي للمنتج (EAN/UPC): رقم المنتج بس، من غير صلاحية أو تشغيلة */
    data class Ean(val code: String, val egypt: Boolean) : CodeResult()

    object Unknown : CodeResult()
}

object CodeScan {

    private const val GS = '\u001d'

    /** طول القيم الثابتة في معرّفات GS1 (AI) اللي بنفهمها */
    private val FIXED = mapOf(
        "00" to 18, "01" to 14, "02" to 14,
        "11" to 6, "12" to 6, "13" to 6, "15" to 6, "16" to 6, "17" to 6, "20" to 2
    )
    private val VARIABLE = setOf("10", "21", "22", "30", "37", "90", "91", "92", "93", "94", "95", "96", "97", "98", "99")

    /** بيفك نص GS1 (بالأقواس أو من غيرها) لمجموعة AI -> قيمة */
    fun parseGs1(raw: String): Map<String, String> {
        var s = raw.trim()
        for (p in listOf("]d2", "]C1", "]Q3", "]d1")) if (s.startsWith(p)) s = s.removePrefix(p)

        val out = LinkedHashMap<String, String>()

        if (s.startsWith("(")) {
            Regex("""\((\d{2,4})\)([^(]*)""").findAll(s).forEach { out[it.groupValues[1]] = it.groupValues[2].trim() }
            return out
        }

        var i = 0
        while (i + 2 <= s.length) {
            if (s[i] == GS) { i++; continue }

            val ai = s.substring(i, i + 2)
            i += 2

            val fixed = FIXED[ai]
            if (fixed != null) {
                if (i + fixed > s.length) break
                out[ai] = s.substring(i, i + fixed)
                i += fixed
            } else if (ai in VARIABLE) {
                var j = i
                while (j < s.length && s[j] != GS && j - i < 30) j++
                out[ai] = s.substring(i, j)
                i = j
            } else {
                break
            }
        }
        return out
    }

    private fun expiryFrom(yymmdd: String?): Int? {
        if (yymmdd == null || yymmdd.length != 6 || !yymmdd.all { it.isDigit() }) return null
        val y = 2000 + yymmdd.substring(0, 2).toInt()
        val m = yymmdd.substring(2, 4).toInt()
        return if (m in 1..12) y * 100 + m else null
    }

    /** هل الرقم GTIN سليم (8 أو 12 أو 13 أو 14 رقم + رقم تحقق صح)؟ */
    fun validGtin(code: String): Boolean {
        if (code.length !in listOf(8, 12, 13, 14) || !code.all { it.isDigit() }) return false

        var sum = 0
        for (i in 0 until code.length - 1) {
            val d = code[code.length - 2 - i] - '0'
            sum += if (i % 2 == 0) d * 3 else d
        }
        return (10 - sum % 10) % 10 == code.last() - '0'
    }

    private class DateCand(val start: Int, val end: Int, val ym: Int)

    private val MONTH_NAMES = listOf("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")
    private val EXP_WORDS = Regex("""EXP|EXPIRY|EXPIRES|EXPIRATION|USE\s*BEFORE|BEST\s*BEFORE|USE\s*BY|صلاحية|انتهاء|الانتهاء|الصلاحية""")
    private val MFG_WORDS = Regex("""MFG|MFD|MANUF|PROD|PRODUCTION|DOM|إنتاج|انتاج|الانتاج|الإنتاج|تصنيع""")

    private fun normDigits(t: String): String = buildString {
        for (c in t) append(if (c in '٠'..'٩') ('0' + (c - '٠')) else if (c in '۰'..'۹') ('0' + (c - '۰')) else c)
    }

    private fun ymOf(month: Int, yearRaw: Int): Int? {
        val year = if (yearRaw < 100) yearRaw + 2000 else yearRaw
        return if (month in 1..12 && year in 2000..2100) year * 100 + month else null
    }

    /**
     * تاريخ الصلاحية من نص مطبوع على العلبة، كسنة*100+شهر.
     * بيفهم: 10/2027 ، 10-27 ، 2027/10 ، 15/10/2027 ، OCT 2027 ، EXP: 10 2027 ، وأرقام عربية.
     * لو في تاريخ إنتاج (MFG) جنبه بيتجاهله ويختار تاريخ الانتهاء.
     */
    fun expiryFromText(raw: String): Int? {
        val text = normDigits(raw).uppercase()
        val cands = ArrayList<DateCand>()
        fun overlaps(s: Int, e: Int) = cands.any { s < it.end && e > it.start }

        // يوم/شهر/سنة
        Regex("""(?<!\d)(\d{1,2})\s*[/\-.]\s*(\d{1,2})\s*[/\-.]\s*(\d{4}|\d{2})(?!\d)""").findAll(text).forEach { m ->
            ymOf(m.groupValues[2].toInt(), m.groupValues[3].toInt())?.let { cands.add(DateCand(m.range.first, m.range.last + 1, it)) }
        }
        // سنة/شهر
        Regex("""(?<!\d)(20\d{2})\s*[/\-.]\s*(\d{1,2})(?!\d)""").findAll(text).forEach { m ->
            if (!overlaps(m.range.first, m.range.last + 1))
                ymOf(m.groupValues[2].toInt(), m.groupValues[1].toInt())?.let { cands.add(DateCand(m.range.first, m.range.last + 1, it)) }
        }
        // شهر/سنة (بفاصل) أو شهر + مسافة + سنة من 4 أرقام
        Regex("""(?<!\d)(\d{1,2})\s*(?:[/\-.]\s*(\d{4}|\d{2})|\s+(20\d{2}))(?!\d)""").findAll(text).forEach { m ->
            if (!overlaps(m.range.first, m.range.last + 1)) {
                val y = m.groupValues[2].ifEmpty { m.groupValues[3] }
                ymOf(m.groupValues[1].toInt(), y.toInt())?.let { cands.add(DateCand(m.range.first, m.range.last + 1, it)) }
            }
        }
        // اسم الشهر بالإنجليزي
        Regex("""(JAN|FEB|MAR|APR|MAY|JUN|JUL|AUG|SEP|OCT|NOV|DEC)[A-Z]*\.?\s*[-/,.]?\s*(20\d{2}|\d{2})(?!\d)""").findAll(text).forEach { m ->
            if (!overlaps(m.range.first, m.range.last + 1))
                ymOf(MONTH_NAMES.indexOf(m.groupValues[1]) + 1, m.groupValues[2].toInt())?.let { cands.add(DateCand(m.range.first, m.range.last + 1, it)) }
        }
        if (cands.isEmpty()) return null

        // كل تاريخ بنشوف أقرب كلمة قبله: صلاحية ولا إنتاج
        fun label(c: DateCand): Int {   // 1 = صلاحية، -1 = إنتاج، 0 = من غير كلمة
            val before = text.substring(maxOf(0, c.start - 35), c.start)
            val e = EXP_WORDS.findAll(before).lastOrNull()?.range?.last ?: -1
            val g = MFG_WORDS.findAll(before).lastOrNull()?.range?.last ?: -1
            return if (e < 0 && g < 0) 0 else if (e > g) 1 else -1
        }

        cands.filter { label(it) == 1 }.maxByOrNull { it.ym }?.let { return it.ym }

        val now = java.util.Calendar.getInstance()
        val minYm = (now.get(java.util.Calendar.YEAR) - 1) * 100 + 1
        val maxYm = (now.get(java.util.Calendar.YEAR) + 12) * 100 + 12
        return cands.filter { label(it) == 0 && it.ym in minYm..maxYm }.maxByOrNull { it.ym }?.ym
    }

    /** رقم التشغيلة من نص مطبوع (B.N / BATCH / LOT) */
    fun batchFromText(text: String): String? =
        Regex("""(?:B\.?\s?N\.?|BATCH(?:\s*NO\.?)?|LOT)\s*[:：]?\s*([A-Z0-9][A-Z0-9\-]{3,19})""", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(1)

    fun decode(raw: String): CodeResult {
        val v = raw.trim()

        if (validGtin(v)) return CodeResult.Ean(v, v.startsWith("622"))

        if (v.startsWith("https://", ignoreCase = true) || v.startsWith("http://", ignoreCase = true)) {
            val host = runCatching { android.net.Uri.parse(v).host.orEmpty().lowercase() }.getOrDefault("")
            if (host.isBlank()) return CodeResult.Unknown
            return CodeResult.Link(v, host, host.endsWith(".gov.eg"))
        }

        val g = parseGs1(v)
        val gtin = g["01"]
        if (gtin != null) {
            return CodeResult.Gs1(gtin, expiryFrom(g["17"]), g["10"].orEmpty())
        }

        return CodeResult.Unknown
    }

    private fun activityOf(ctx: Context): Context {
        var c = ctx
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return ctx
    }

    /** بيفتح ماسح الكود بتاع خدمات جوجل (من غير إذن كاميرا للتطبيق). onFail لو الخدمة مش موجودة أو فشلت. */
    fun start(ctx: Context, onRaw: (String) -> Unit, onFail: () -> Unit) {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_QR_CODE,
                Barcode.FORMAT_DATA_MATRIX,
                Barcode.FORMAT_EAN_13,
                Barcode.FORMAT_CODE_128
            )
            .build()

        runCatching {
            GmsBarcodeScanning.getClient(activityOf(ctx), options)
                .startScan()
                .addOnSuccessListener { b -> onRaw(b.rawValue.orEmpty()) }
                .addOnFailureListener { onFail() }
        }.onFailure { onFail() }
    }
}
