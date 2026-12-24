package com.example.medicinebox

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** نتيجة تحميل نشرة الدواء */
sealed class InfoResult {
    /** sections: مفتاح القسم -> النص */
    data class Ok(val sections: List<Pair<String, String>>) : InfoResult()
    object NotFound : InfoResult()
    object Offline : InfoResult()
}

/**
 * تفاصيل الدواء (زي الورقة اللي جوه العلبة) من نشرات الدواء الرسمية لهيئة الغذاء والدواء الأمريكية (FDA)
 * عن طريق openFDA (بيانات عامة CC0). بتتحمّل مرة واحدة لكل مادة فعالة وبتتخزّن في الموبايل،
 * وبعد كده بتشتغل من غير إنترنت. النص بالإنجليزي، ومش بيتعدّل ولا بيتخترع منه حاجة.
 */
object DrugInfo {

    /** ترتيب الأقسام وحقولها في openFDA */
    val SECTIONS: List<Pair<String, List<String>>> = listOf(
        "indications" to listOf("indications_and_usage"),
        "dosage" to listOf("dosage_and_administration"),
        "contra" to listOf("contraindications"),
        "warnings" to listOf("boxed_warning", "warnings_and_cautions", "warnings", "precautions"),
        "adverse" to listOf("adverse_reactions"),
        "interactions" to listOf("drug_interactions"),
        "pregnancy" to listOf("pregnancy", "nursing_mothers", "use_in_specific_populations"),
        "overdose" to listOf("overdosage"),
        "storage" to listOf("storage_and_handling", "how_supplied")
    )

    private val SALTS = setOf(
        "HCL", "HYDROCHLORIDE", "SODIUM", "POTASSIUM", "CALCIUM", "MAGNESIUM", "MALEATE", "SULFATE",
        "SULPHATE", "TARTRATE", "FUMARATE", "SUCCINATE", "MESYLATE", "BESYLATE", "PHOSPHATE", "CITRATE",
        "ACETATE", "TRIHYDRATE", "MONOHYDRATE", "DIHYDRATE", "ANHYDROUS", "BROMIDE", "CHLORIDE",
        "NITRATE", "HYDROBROMIDE", "DIPROPIONATE", "PROPIONATE", "VALERATE", "AXETIL", "PIVOXIL"
    )

    /** أسماء بريطانية/دولية -> اسم نشرات FDA */
    private val ALIAS = mapOf(
        "PARACETAMOL" to "ACETAMINOPHEN",
        "SALBUTAMOL" to "ALBUTEROL",
        "ADRENALINE" to "EPINEPHRINE",
        "NORADRENALINE" to "NOREPINEPHRINE",
        "FRUSEMIDE" to "FUROSEMIDE",
        "LIGNOCAINE" to "LIDOCAINE",
        "AMOXYCILLIN" to "AMOXICILLIN",
        "RIFAMPICIN" to "RIFAMPIN",
        "PETHIDINE" to "MEPERIDINE",
        "THYROXINE" to "LEVOTHYROXINE",
        "GLYCERYL TRINITRATE" to "NITROGLYCERIN",
        "CHLORPHENAMINE" to "CHLORPHENIRAMINE",
        "ORPHENADRINE" to "ORPHENADRINE"
    )

    /** المواد الفعالة من نص الاسم العلمي (بيدعم + و , و / وبيستعمل الاسم اللي بين القوسين لو موجود) */
    fun ingredientsOf(raw: String): List<String> {
        val out = LinkedHashSet<String>()

        raw.split('+', ',', '/', ';').forEach { part ->
            val inside = if ('(' in part) part.substringAfter('(').substringBefore(')') else ""
            val base = if (inside.isNotBlank() && inside.all { it.isLetter() || it == ' ' }) inside else part.substringBefore('(')

            val words = base.uppercase().split(Regex("[^A-Z]+")).filter { it.length >= 2 && it !in SALTS }
            if (words.isEmpty()) return@forEach

            val joined = words.joinToString(" ")
            val fixed = ALIAS[joined] ?: words.joinToString(" ") { ALIAS[it] ?: it }
            if (fixed.length >= 3) out.add(fixed)
        }

        return out.take(4)
    }

    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "druginfo").apply { mkdirs() }

    private fun cacheFile(ctx: Context, ingredient: String) =
        File(dir(ctx), ingredient.uppercase().filter { it.isLetterOrDigit() }.take(60) + ".json")

    private fun readCache(ctx: Context, ingredient: String): List<Pair<String, String>>? = runCatching {
        val f = cacheFile(ctx, ingredient)
        if (!f.exists()) return null
        val o = JSONObject(f.readText())
        val s = o.getJSONObject("s")
        SECTIONS.mapNotNull { (key, _) -> s.optString(key).takeIf { it.isNotBlank() }?.let { key to it } }
            .takeIf { it.isNotEmpty() }
    }.getOrNull()

    private fun writeCache(ctx: Context, ingredient: String, sections: List<Pair<String, String>>) {
        runCatching {
            val s = JSONObject()
            sections.forEach { (k, v) -> s.put(k, v) }
            cacheFile(ctx, ingredient).writeText(JSONObject().put("s", s).put("t", System.currentTimeMillis()).toString())
        }
    }

    private fun clean(arr: JSONArray?): String {
        if (arr == null) return ""
        val sb = StringBuilder()
        for (i in 0 until arr.length()) sb.append(arr.optString(i)).append("\n\n")

        var t = sb.toString()
            .replace(Regex("""[ \t ]+"""), " ")
            .replace(Regex("""\s*\n\s*\n\s*(\n\s*)*"""), "\n\n")
            .trim()

        // عنوان القسم المرقّم في أول النص (مثلاً "1 INDICATIONS AND USAGE")
        t = t.replace(Regex("""^\d+(\.\d+)*\s+[A-Z &,/()-]{6,}\s+(?=[A-Z][a-z])"""), "")

        if (t.length > 4000) t = t.take(4000).trimEnd() + "…"
        return t
    }

    private fun parse(json: String): List<Pair<String, String>>? {
        val results = JSONObject(json).optJSONArray("results") ?: return null
        var best: List<Pair<String, String>>? = null

        for (i in 0 until results.length()) {
            val r = results.optJSONObject(i) ?: continue
            val sections = SECTIONS.mapNotNull { (key, fields) ->
                val text = fields.map { clean(r.optJSONArray(it)) }.filter { it.isNotBlank() }.joinToString("\n\n")
                if (text.isBlank()) null else key to (if (text.length > 4000) text.take(4000).trimEnd() + "…" else text)
            }
            if (sections.isNotEmpty() && (best == null || sections.size > best.size)) best = sections
        }
        return best
    }

    /** بيرجع النشرة من الذاكرة المحفوظة، ولو مش موجودة بيحمّلها من openFDA */
    suspend fun load(ctx: Context, ingredient: String, force: Boolean = false): InfoResult =
        withContext(Dispatchers.IO) {
            if (!force) readCache(ctx, ingredient)?.let { return@withContext InfoResult.Ok(it) }

            try {
                val q = "openfda.generic_name:\"$ingredient\" OR openfda.brand_name:\"$ingredient\""
                val url = "https://api.fda.gov/drug/label.json?search=" +
                    URLEncoder.encode(q, "UTF-8") + "&limit=3"

                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = 10_000
                c.readTimeout = 12_000
                c.setRequestProperty("Accept", "application/json")

                try {
                    val code = c.responseCode
                    if (code == 404) return@withContext InfoResult.NotFound
                    if (code !in 200..299) return@withContext InfoResult.Offline

                    val body = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val sections = parse(body) ?: return@withContext InfoResult.NotFound
                    writeCache(ctx, ingredient, sections)
                    InfoResult.Ok(sections)
                } finally {
                    c.disconnect()
                }
            } catch (e: Exception) {
                InfoResult.Offline
            }
        }

    fun titleRes(key: String): Int = when (key) {
        "indications" -> R.string.lbl_indications
        "dosage" -> R.string.lbl_dosage
        "contra" -> R.string.lbl_contra
        "warnings" -> R.string.lbl_warnings
        "adverse" -> R.string.lbl_adverse
        "interactions" -> R.string.lbl_interactions
        "pregnancy" -> R.string.lbl_pregnancy
        "overdose" -> R.string.lbl_overdose
        else -> R.string.lbl_storage
    }
}

/** شاشة تفاصيل الدواء (بتفتح من الـ٣ نقط جنب الاسم) */
@Composable
fun DrugDetailsScreen(name: String, ingredient: String, onClose: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current

    BackHandler { onClose() }

    // بيانات الدواء من قاعدة الأدوية (لو الاسم متطابق)
    val hit by produceState<DrugHit?>(null, name) {
        value = withContext(Dispatchers.Default) { DrugDb.find(ctx, name) }
    }

    val ingredients = remember(ingredient, hit, name) {
        val raw = ingredient.ifBlank { hit?.sci.orEmpty() }
        DrugInfo.ingredientsOf(raw).ifEmpty { DrugInfo.ingredientsOf(name) }
    }

    val stag = remember { StaggerState() }
    var picked by remember { mutableIntStateOf(0) }
    var retry by remember { mutableIntStateOf(0) }
    var translateOn by rememberSaveable { mutableStateOf(false) }
    val current = ingredients.getOrNull(picked)

    val state by produceState<InfoResult?>(null, current, retry) {
        value = null
        value = if (current == null) InfoResult.NotFound else DrugInfo.load(ctx, current, force = retry > 0)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(k.bg)
            .statusBarsPadding()
            .smoothEnter()
    ) {
        Column(Modifier.fillMaxSize()) {

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RoundIconButton(R.drawable.ic_x, stringResource(R.string.action_close)) { onClose() }
                Text(
                    stringResource(R.string.med_details),
                    Modifier.weight(1f),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.text,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.padding(22.dp))
            }

            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {

                // ---------- بيانات أساسية ----------
                Staggered(0, stag) { KCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            IconBadge(R.drawable.ic_pill, k.accentSoft, k.accent)
                            Column(Modifier.weight(1f)) {
                                Text(name, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = k.text)
                                hit?.nameAr?.takeIf { it.isNotBlank() }?.let {
                                    Text(it, fontSize = 14.sp, color = k.ink2)
                                }
                            }
                        }

                        InfoLine(R.string.info_ingredient, ingredients.joinToString(" + "))
                        InfoLine(R.string.info_maker, hit?.maker.orEmpty())
                        val arabic = LangStore.current(ctx) == AppLang.AR
                        InfoLine(R.string.info_class, DrugLabels.drugClass(hit?.cls.orEmpty(), arabic))
                        InfoLine(R.string.info_route, DrugLabels.route(hit?.route.orEmpty(), arabic))
                    }
                } }

                // ---------- لو أكتر من مادة فعالة ----------
                if (ingredients.size > 1) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ingredients.forEachIndexed { i, ing ->
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (i == picked) k.gold else k.surface2)
                                    .sfxClickable { picked = i }
                                    .padding(horizontal = 12.dp, vertical = 9.dp)
                            ) {
                                Text(
                                    ing.lowercase().replaceFirstChar { it.uppercase() },
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (i == picked) k.onGold else k.ink2
                                )
                            }
                        }
                    }
                }

                // ---------- النشرة ----------
                when (val s = state) {
                    null -> repeat(3) { SkeletonCard(if (it == 0) 2 else 4) }

                    is InfoResult.Ok -> s.sections.forEachIndexed { i, (key, text) ->
                        Staggered(1 + i.coerceAtMost(5), stag) {
                            LeafletSection(
                                title = stringResource(DrugInfo.titleRes(key)),
                                text = text,
                                startOpen = i == 0,
                                stateKey = "$current-$key",
                                translate = translateOn
                            )
                        }
                    }

                    InfoResult.NotFound -> NoteCard(R.string.info_notfound)

                    InfoResult.Offline -> NoteCard(R.string.info_offline, retry = { retry++ })
                }

                // ---------- ترجمة النشرة ----------
                if (state is InfoResult.Ok) {
                    Row(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (translateOn) k.accent else k.surface2)
                            .sfxClickable { translateOn = !translateOn }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        KIcon(R.drawable.ic_globe, if (translateOn) k.onAccent else k.accent, 18.dp)
                        Text(
                            stringResource(if (translateOn) R.string.tr_show_original else R.string.tr_translate),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (translateOn) k.onAccent else k.text
                        )
                    }
                    if (translateOn) Text(stringResource(R.string.tr_note), fontSize = 12.sp, color = k.muted)
                }

                // ---------- المصدر والتنبيه ----------
                Text(stringResource(R.string.info_source), fontSize = 12.sp, color = k.muted)
                Text(stringResource(R.string.info_disclaimer), fontSize = 12.sp, color = k.muted)

                Spacer(Modifier.height(24.dp).navigationBarsPadding())
            }
        }
    }
}

@Composable
private fun InfoLine(label: Int, value: String) {
    if (value.isBlank()) return
    val k = LocalKhafagy.current

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(label), fontSize = 13.sp, color = k.muted)
        Text(
            value, Modifier.weight(1f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = k.ink2,
            style = TextStyle(textDirection = TextDirection.Content)
        )
    }
}

@Composable
private fun NoteCard(text: Int, retry: (() -> Unit)? = null) {
    val k = LocalKhafagy.current

    KCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                KIcon(R.drawable.ic_info, k.gold, 20.dp)
                Text(stringResource(text), Modifier.weight(1f), fontSize = 14.sp, color = k.ink2)
            }
            if (retry != null) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(k.gold)
                        .sfxClickable(onClick = retry)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text(stringResource(R.string.info_retry), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = k.onGold)
                }
            }
        }
    }
}

@Composable
private fun LeafletSection(title: String, text: String, startOpen: Boolean, stateKey: String, translate: Boolean = false) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    var open by rememberSaveable(stateKey) { mutableStateOf(startOpen) }

    val blocks = remember(text) { LeafletFormat.blocks(text) }

    // null = لسه بيترجم، Result = خلص (نجح أو فشل)
    val tr by produceState<Result<List<LeafletBlock>>?>(null, blocks, translate, open) {
        value = null
        if (translate && open) value = LeafletTranslate.translate(ctx, blocks)
    }

    KCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().sfxClickable { open = !open },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = k.text)
                Box(Modifier.rotate(if (open) 180f else 0f)) {
                    KIcon(R.drawable.ic_chevron_down, k.muted, 20.dp)
                }
            }
            if (open) {
                val done = if (translate) tr?.getOrNull() else null
                if (translate && tr == null) {
                    Text(stringResource(R.string.tr_working), fontSize = 13.sp, color = k.muted)
                } else if (translate && tr?.isFailure == true) {
                    Text(stringResource(R.string.tr_failed), fontSize = 13.sp, color = k.gold)
                }
                LeafletBody(done ?: blocks, arabic = done != null)
                if (text.endsWith("…")) {
                    Text(stringResource(R.string.leaflet_cut), fontSize = 12.sp, color = k.gold)
                }
            }
        }
    }
}

/** الترجمة من اليمين، والنص الأصلي من الشمال، مهما كانت لغة التطبيق */
@Composable
private fun LeafletBody(blocks: List<LeafletBlock>, arabic: Boolean) {
    val k = LocalKhafagy.current
    val direction = if (arabic) LayoutDirection.Rtl else LayoutDirection.Ltr
    val style = TextStyle(textDirection = if (arabic) TextDirection.Rtl else TextDirection.Ltr)

    CompositionLocalProvider(LocalLayoutDirection provides direction) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            blocks.forEach { b ->
                val body = b.sentences.joinToString(" ")
                when (b.kind) {
                    LeafletKind.HEADING -> Text(
                        body, Modifier.fillMaxWidth().padding(top = 6.dp),
                        fontSize = 14.sp, fontWeight = FontWeight.Bold, color = k.gold, style = style
                    )
                    LeafletKind.BULLET -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("•", fontSize = 14.sp, lineHeight = 22.sp, color = k.gold, fontWeight = FontWeight.Bold)
                        Text(body, Modifier.weight(1f), fontSize = 13.sp, lineHeight = 22.sp, color = k.ink2, style = style)
                    }
                    LeafletKind.PARA -> Text(
                        body, Modifier.fillMaxWidth(), fontSize = 13.sp, lineHeight = 22.sp, color = k.ink2, style = style
                    )
                }
            }
        }
    }
}
