package com.example.medicinebox

import android.content.Context
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.tasks.await

/**
 * ترجمة نشرة الدواء من الإنجليزي للعربي على الموبايل نفسه (ML Kit Translate).
 * أول مرة بينزّل نموذج الترجمة (حوالي 30 ميجا، محتاج إنترنت مرة واحدة) وبعد كده بيشتغل بدون نت.
 * الترجمة آلية، فبنوضّح للمستخدم إنها تقريبية.
 */
object LeafletTranslate {

    private val translator by lazy {
        Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(TranslateLanguage.ENGLISH)
                .setTargetLanguage(TranslateLanguage.ARABIC)
                .build()
        )
    }

    private val cache = HashMap<String, String>()

    /** بيقسّم النص لقطع قصيرة عند نهاية الجمل عشان الترجمة تبقى أدق. */
    private fun chunks(text: String, max: Int = 450): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for (part in text.split(Regex("(?<=[.;:!?\\n])\\s+"))) {
            if (cur.isNotEmpty() && cur.length + part.length + 1 > max) {
                out.add(cur.toString()); cur.setLength(0)
            }
            if (cur.isNotEmpty()) cur.append(' ')
            cur.append(part)
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out
    }

    suspend fun translate(ctx: Context, text: String): Result<String> = runCatching {
        synchronized(cache) { cache[text] }?.let { return@runCatching it }
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        val parts = ArrayList<String>()
        for (c in chunks(text)) parts.add(translator.translate(c).await())
        val result = parts.joinToString("\n")
        synchronized(cache) { cache[text] = result }
        result
    }
}
