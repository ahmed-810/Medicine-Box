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

    /** تاريخ الصلاحية من نص مطبوع على العلبة (مثلاً "EXP DATE : 10/2027") كسنة*100+شهر */
    fun expiryFromText(text: String): Int? {
        val m = Regex("""EXP[A-Z.\s]*[:：]?\s*(\d{1,2})\s*[/\-.]\s*(\d{2,4})""", RegexOption.IGNORE_CASE)
            .find(text) ?: return null

        val month = m.groupValues[1].toInt()
        var year = m.groupValues[2].toInt()
        if (year < 100) year += 2000
        return if (month in 1..12 && year in 2000..2100) year * 100 + month else null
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
