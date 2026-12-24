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

    private suspend fun one(sentence: String): String {
        synchronized(cache) { cache[sentence] }?.let { return it }
        val result = translator.translate(LeafletFormat.forTranslation(sentence)).await().trim()
        synchronized(cache) { cache[sentence] = result }
        return result
    }

    /** بيترجم جملة جملة ويحافظ على ترتيب العناوين والنقط */
    suspend fun translate(ctx: Context, blocks: List<LeafletBlock>): Result<List<LeafletBlock>> = runCatching {
        translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        blocks.map { b ->
            val known = if (b.kind == LeafletKind.HEADING) LeafletFormat.headingAr(b.sentences.first()) else null
            LeafletBlock(b.kind, if (known != null) listOf(known) else b.sentences.map { one(it) })
        }
    }
}
