package com.example.medicinebox

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

// ======================= بيانات الأدوية =======================

/** instruction: 0 بدون، 1 قبل الأكل، 2 بعد الأكل. slot: -1 غير مربوط، أو رقم الخانة 0..3 */
data class Medicine(
    val id: Long,
    val name: String,
    val dose: String = "",
    val instruction: Int = 0,
    val slot: Int = -1,
    val pillsLeft: Int = 0,
    val perDose: Int = 1,
    val lowDays: Int = 3,
    // الفرق بالدقايق قبل/بعد الأكل (بيتستخدم لو instruction = 1 أو 2)
    val foodMin: Int = 30,
    // 0 = مفيش صورة، غير كده رقم بيتغيّر مع كل صورة جديدة (لتحديث الكاش)
    val photoRev: Long = 0,
    // المادة الفعالة (من قاعدة الأدوية لو الاسم اتاخد منها)
    val ingredient: String = "",
    // الجدول: 0 كل يوم، 1 أيام معينة (daysMask)، 2 كل N يوم (everyN)
    val schedType: Int = 0,
    // بت لكل يوم: 0 الأحد ... 6 السبت (127 = كل الأيام)
    val daysMask: Int = 127,
    val everyN: Int = 2,
    // أول يوم في الجدول/الكورس (رقم اليوم من 1970)، بيتحدد عند الحفظ، 0 = لسه
    val startDay: Long = 0,
    // مدة الكورس بالأيام، 0 = مفتوح
    val courseDays: Int = 0,
    // تاريخ الصلاحية: سنة*100+شهر (مثلًا 202706 = يونيو 2027)، 0 = مش محدد
    val expiryYm: Int = 0,
    // لو الجدول "كل X ساعات": المدة بالساعات (الجرعة الجاية بتتحسب من وقت الأخذ)
    val intervalHours: Int = 8,
    // باركود المنتج (EAN) لو اتمسح، عشان نتعرّف على نفس الدواء بعدين
    val gtin: String = "",
    // دواء حرج: التنبيه بتاعه يرن حتى في ساعات الهدوء
    val critical: Boolean = false
)

const val SCHED_DAILY = 0
const val SCHED_WEEKDAYS = 1
const val SCHED_EVERY_N = 2
const val SCHED_EVERY_HOURS = 3

/** هل الدواء ده مطلوب في اليوم ده (رقم اليوم من 1970)؟ بيراعي الكورس والجدول. */
fun Medicine.isActiveOn(day: Long): Boolean {
    if (courseDays > 0 && startDay > 0) {
        if (day < startDay || day > startDay + courseDays - 1) return false
    }

    return when (schedType) {
        SCHED_WEEKDAYS -> ((daysMask shr MedStore.weekday(day)) and 1) == 1
        SCHED_EVERY_N ->
            if (everyN <= 1 || startDay <= 0) true
            else day >= startDay && (day - startDay) % everyN == 0L
        else -> true
    }
}

/** آخر يوم في الكورس (null لو الكورس مفتوح أو لسه ما بدأش). */
fun Medicine.courseLastDay(): Long? =
    if (courseDays > 0 && startDay > 0) startDay + courseDays - 1 else null

object MedStore {

    val items = mutableStateListOf<Medicine>()
    private var loaded = false

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("khafagy_meds", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true

        val raw = prefs(ctx).getString("list", null) ?: return
        items.addAll(parse(raw))
    }

    /** قراءة قائمة الأدوية من JSON (بتتستخدم للتحميل المحلي واسترجاع السحابة) */
    fun parse(raw: String): List<Medicine> {
        val out = ArrayList<Medicine>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(
                    Medicine(
                        id = o.getLong("id"),
                        name = o.getString("name"),
                        dose = o.optString("dose", ""),
                        instruction = o.optInt("instruction", 0),
                        slot = o.optInt("slot", -1),
                        pillsLeft = o.optInt("pillsLeft", 0),
                        perDose = o.optInt("perDose", 1).coerceAtLeast(1),
                        lowDays = o.optInt("lowDays", 3),
                        foodMin = o.optInt("foodMin", 30),
                        photoRev = o.optLong("photoRev", 0),
                        ingredient = o.optString("ingredient", ""),
                        schedType = o.optInt("schedType", 0),
                        daysMask = o.optInt("daysMask", 127),
                        everyN = o.optInt("everyN", 2).coerceAtLeast(2),
                        startDay = o.optLong("startDay", 0),
                        courseDays = o.optInt("courseDays", 0),
                        expiryYm = o.optInt("expiryYm", 0),
                        intervalHours = o.optInt("intervalHours", 8).coerceIn(1, 24),
                        gtin = o.optString("gtin", ""),
                        critical = o.optBoolean("critical", false)
                    )
                )
            }
        }
        return out
    }

    fun toJson(): String {
        val arr = JSONArray()
        items.forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id).put("name", m.name).put("dose", m.dose)
                    .put("instruction", m.instruction).put("slot", m.slot)
                    .put("pillsLeft", m.pillsLeft).put("perDose", m.perDose)
                    .put("lowDays", m.lowDays).put("foodMin", m.foodMin).put("photoRev", m.photoRev).put("ingredient", m.ingredient)
                    .put("schedType", m.schedType).put("daysMask", m.daysMask).put("everyN", m.everyN)
                    .put("startDay", m.startDay).put("courseDays", m.courseDays).put("expiryYm", m.expiryYm)
                    .put("intervalHours", m.intervalHours).put("gtin", m.gtin).put("critical", m.critical)
            )
        }
        return arr.toString()
    }

    private fun persist(ctx: Context, sync: Boolean = true) {
        prefs(ctx).edit().putString("list", toJson()).apply()
        if (sync) CloudSync.markDirty(ctx)
    }

    /** استبدال القائمة كلها بنسخة من السحابة (من غير ما نعتبرها تعديل محلي) */
    fun replaceAll(ctx: Context, list: List<Medicine>) {
        items.clear()
        items.addAll(list)
        persist(ctx, sync = false)
        FoodAlerts.scheduleAll(ctx)
        IntervalDoses.refresh(ctx)
    }

    fun upsert(ctx: Context, m: Medicine) {
        val i = items.indexOfFirst { it.id == m.id }
        if (i >= 0) items[i] = m else items.add(m)
        persist(ctx)
        FoodAlerts.scheduleAll(ctx)
        IntervalDoses.refresh(ctx)
        checkDaily(ctx)
    }

    fun delete(ctx: Context, id: Long) {
        items.removeAll { it.id == id }
        persist(ctx)
        MedImages.delete(ctx, id)
        CloudSync.onDeleted(id)
        FoodAlerts.scheduleAll(ctx)
        IntervalDoses.refresh(ctx)
    }

    /** كل الأدوية المربوطة بخانة (0..3) */
    fun forSlot(slot: Int): List<Medicine> = items.filter { it.slot == slot }

    /** أسماء أدوية الخانة المطلوبة النهارده (اللي مش في جدول النهارده مش بتظهر). */
    /** في دواء حرج شغال النهارده في الخانة دي؟ (التنبيه بتاعه بيرن حتى في ساعات الهدوء) */
    fun hasCriticalForSlot(slot: Int): Boolean =
        forSlot(slot).any { it.critical && it.isActiveOn(epochDay()) }

    fun namesForSlot(slot: Int): String =
        forSlot(slot).filter { it.isActiveOn(epochDay()) }.joinToString(" • ") { it.name }

    // ---------- أدوات التاريخ (من غير java.time عشان minSdk 24) ----------

    /** رقم اليوم (من 1970) بالتوقيت المحلي للوقت ده. */
    fun epochDay(millis: Long = System.currentTimeMillis()): Long =
        (millis + java.util.TimeZone.getDefault().getOffset(millis)) / 86_400_000L

    /** يوم الأسبوع لرقم يوم: 0 الأحد ... 6 السبت (1/1/1970 كان خميس). */
    fun weekday(epochDay: Long): Int = (((epochDay + 4) % 7) + 7).toInt() % 7

    /** رقم آخر يوم في شهر الصلاحية (ym = سنة*100+شهر). */
    fun expiryLastDay(ym: Int): Long {
        val c = java.util.Calendar.getInstance()
        c.clear()
        c.set(ym / 100, (ym % 100) - 1, 1, 12, 0, 0)
        c.set(java.util.Calendar.DAY_OF_MONTH, c.getActualMaximum(java.util.Calendar.DAY_OF_MONTH))
        return epochDay(c.timeInMillis)
    }

    fun expiryText(ym: Int): String = String.format(java.util.Locale.US, "%02d/%d", ym % 100, ym / 100)

    /** قبل انتهاء الصلاحية بكام يوم نبعت تنبيه */
    const val EXPIRY_WARN_DAYS = 30

    /**
     * فحص يومي للصلاحية وانتهاء الكورس. بيتنادى من منبّه الجرعة اليومي وعند فتح التطبيق
     * وبعد إعادة تشغيل الموبايل وبعد حفظ أي دواء. كل حالة بتتبلّغ مرة واحدة بس.
     */
    fun checkDaily(ctx: Context) {
        init(ctx)
        Notifier.createChannels(ctx)

        val today = epochDay()
        val p = prefs(ctx)

        items.toList().forEach { m ->
            // ---- الصلاحية ----
            if (m.expiryYm > 0) {
                val left = expiryLastDay(m.expiryYm) - today
                val stage = when {
                    left < 0 -> 2
                    left <= EXPIRY_WARN_DAYS -> 1
                    else -> 0
                }
                val key = "exp_" + m.id
                val mark = m.expiryYm.toString() + ":" + stage

                if (stage > 0 && p.getString(key, null) != mark) {
                    p.edit().putString(key, mark).apply()
                    val id = 7000 + (m.id % 500).toInt()

                    if (stage == 2) {
                        Notifier.notifyAlert(
                            ctx, id,
                            ctx.tr(R.string.notif_expired_title),
                            ctx.tr(R.string.notif_expired_text, m.name, expiryText(m.expiryYm))
                        )
                    } else {
                        Notifier.notifyAlert(
                            ctx, id,
                            ctx.tr(R.string.notif_expiry_soon_title),
                            ctx.tr(R.string.notif_expiry_soon_text, m.name, expiryText(m.expiryYm), left.toString())
                        )
                    }
                }
            }

            // ---- انتهاء الكورس ----
            val last = m.courseLastDay()
            if (last != null && today > last) {
                val key = "course_" + m.id
                val mark = m.startDay.toString() + ":" + m.courseDays

                if (p.getString(key, null) != mark) {
                    p.edit().putString(key, mark).apply()
                    Notifier.notifyAlert(
                        ctx, 7600 + (m.id % 500).toInt(),
                        ctx.tr(R.string.notif_course_done_title),
                        ctx.tr(R.string.notif_course_done_text, m.name)
                    )
                }
            }
        }
    }

    /** بيتنادى لما الصندوق يبلّغ إن الجرعة اتاخدت: بينقّص الحبوب وبيبعت تنبيه لو قربت تخلص */
    fun onTaken(ctx: Context, doseNumber: Int) {
        val slot = doseNumber - 1
        var changed = false
        val today = epochDay()

        // الدوا اللي مش في جدول النهارده (أو كورسه خلص) ما بيتخصمش
        forSlot(slot).filter { it.isActiveOn(today) }.forEach { m ->
            val left = (m.pillsLeft - m.perDose).coerceAtLeast(0)
            if (left != m.pillsLeft) {
                val updated = m.copy(pillsLeft = left)
                val i = items.indexOfFirst { it.id == m.id }
                if (i >= 0) items[i] = updated
                changed = true
                checkLowStock(ctx, updated)
            }
        }

        if (changed) persist(ctx)
    }

    private fun checkLowStock(ctx: Context, m: Medicine) {
        if (m.slot < 0) return

        val daysLeft = m.pillsLeft / m.perDose
        val today = System.currentTimeMillis() / 86_400_000L
        val key = "notified_" + m.id
        val p = prefs(ctx)

        if (m.pillsLeft <= 0) {
            if (p.getLong(key, -1L) != today) {
                p.edit().putLong(key, today).apply()
                Notifier.notifyAlert(
                    ctx, 3200 + (m.id % 800).toInt(),
                    ctx.tr(R.string.low_stock_title),
                    ctx.tr(R.string.out_stock_text, m.name)
                )
            }
        } else if (daysLeft <= m.lowDays && p.getLong(key, -1L) != today) {
            p.edit().putLong(key, today).apply()
            Notifier.notifyAlert(
                ctx, 3200 + (m.id % 800).toInt(),
                ctx.tr(R.string.low_stock_title),
                ctx.tr(R.string.low_stock_text, m.name, daysLeft.toString())
            )
        }
    }
}

// ======================= صور الأدوية (خفيفة) =======================

/**
 * الصورة بتتصغّر لأقصى طول 512 بكسل وبتتحفظ WebP بجودة 80،
 * فالصورة الواحدة غالبًا بتبقى أقل من 40 كيلوبايت، والعرض بيستخدم كاش صغير في الذاكرة.
 */
object MedImages {

    private const val MAX_SIDE = 1280
    private const val QUALITY = 90

    private val cache = object : android.util.LruCache<String, android.graphics.Bitmap>(24) {}

    private fun dir(ctx: Context) = java.io.File(ctx.filesDir, "med_images").apply { mkdirs() }
    private fun file(ctx: Context, id: Long) = java.io.File(dir(ctx), "$id.webp")

    /** يقرأ صورة من المعرض: بيصغّرها وهي بتتفك (من غير ما يحمّل الأصلية كاملة) ويعدّل الاتجاه. */
    fun decode(ctx: Context, uri: android.net.Uri): android.graphics.Bitmap? = runCatching {
        val resolver = ctx.contentResolver

        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }

        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_SIDE && bounds.outHeight / (sample * 2) >= MAX_SIDE) sample *= 2

        val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = resolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, opts) }
            ?: return@runCatching null

        val degrees = runCatching {
            resolver.openInputStream(uri)?.use {
                when (android.media.ExifInterface(it).getAttributeInt(
                    android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL
                )) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } ?: 0f
        }.getOrDefault(0f)

        fit(raw, degrees)
    }.getOrNull()

    fun fit(src: android.graphics.Bitmap, degrees: Float = 0f): android.graphics.Bitmap {
        val scale = minOf(1f, MAX_SIDE.toFloat() / maxOf(src.width, src.height))
        val m = android.graphics.Matrix().apply {
            postScale(scale, scale)
            if (degrees != 0f) postRotate(degrees)
        }
        return android.graphics.Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    }

    fun save(ctx: Context, id: Long, bmp: android.graphics.Bitmap) {
        val format = webpFormat()

        java.io.FileOutputStream(file(ctx, id)).use { bmp.compress(format, QUALITY, it) }

        cache.evictAll()
    }

    @Suppress("DEPRECATION")
    private fun webpFormat(): android.graphics.Bitmap.CompressFormat =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
            android.graphics.Bitmap.CompressFormat.WEBP_LOSSY
        else
            android.graphics.Bitmap.CompressFormat.WEBP

    fun exists(ctx: Context, id: Long): Boolean = file(ctx, id).exists()

    fun bytes(ctx: Context, id: Long): ByteArray? = file(ctx, id).takeIf { it.exists() }?.readBytes()

    fun saveBytes(ctx: Context, id: Long, data: ByteArray) {
        file(ctx, id).writeBytes(data)
        cache.evictAll()
    }

    fun delete(ctx: Context, id: Long) {
        file(ctx, id).delete()
        cache.evictAll()
    }

    /** للعرض في القوائم: بنفك الصورة بنص الحجم عشان تفضل خفيفة. */
    /** للعرض الكبير والتكبير: الصورة كاملة الدقة من غير تصغير، عشان تفضل واضحة. */
    fun loadFull(ctx: Context, id: Long, rev: Long): android.graphics.Bitmap? {
        val f = file(ctx, id)
        if (!f.exists()) return null
        return android.graphics.BitmapFactory.decodeFile(f.path)
    }

    /** نسخة للمزامنة السحابية: لازم تبقى أقل من 900 كيلوبايت (حد Firestore). */
    fun syncBytes(ctx: Context, id: Long): ByteArray? {
        val raw = bytes(ctx, id) ?: return null
        if (raw.size <= 800_000) return raw
        val src = android.graphics.BitmapFactory.decodeByteArray(raw, 0, raw.size) ?: return null
        var side = 1024
        var q = 80
        while (true) {
            val sc = minOf(1f, side.toFloat() / maxOf(src.width, src.height))
            val b = android.graphics.Bitmap.createScaledBitmap(src, (src.width * sc).toInt().coerceAtLeast(1), (src.height * sc).toInt().coerceAtLeast(1), true)
            val out = java.io.ByteArrayOutputStream()
            b.compress(webpFormat(), q, out)
            if (out.size() <= 800_000 || side <= 400) return out.toByteArray()
            side = (side * 0.8f).toInt(); q = (q - 5).coerceAtLeast(60)
        }
    }

    fun load(ctx: Context, id: Long, rev: Long): android.graphics.Bitmap? {
        val key = "$id:$rev"
        cache.get(key)?.let { return it }

        val f = file(ctx, id)
        if (!f.exists()) return null

        val bmp = android.graphics.BitmapFactory.decodeFile(
            f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
        ) ?: return null

        cache.put(key, bmp)
        return bmp
    }
}

/** قراءة النص من صورة علبة الدواء (ML Kit، على الموبايل بدون إنترنت). */
object BoxReader {
    suspend fun readText(ctx: Context, uri: android.net.Uri): String =
        kotlinx.coroutines.suspendCancellableCoroutine { c ->
            val image = runCatching {
                com.google.mlkit.vision.common.InputImage.fromFilePath(ctx, uri)
            }.getOrNull()

            if (image == null) {
                c.resumeWith(Result.success(""))
                return@suspendCancellableCoroutine
            }

            com.google.mlkit.vision.text.TextRecognition
                .getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS)
                .process(image)
                .addOnSuccessListener { c.resumeWith(Result.success(it.text)) }
                .addOnFailureListener { c.resumeWith(Result.success("")) }
        }
}

@Composable
private fun MedPhoto(m: Medicine, size: Dp, onClick: (() -> Unit)? = null) {
    val k = LocalKhafagy.current
    val ctx = androidx.compose.ui.platform.LocalContext.current

    val bmp by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, m.id, m.photoRev) {
        value = if (m.photoRev == 0L) null
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MedImages.load(ctx, m.id, m.photoRev) }
    }

    val b = bmp
    if (b != null) {
        androidx.compose.foundation.Image(
            bitmap = b.asImageBitmap(),
            contentDescription = m.name,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.size(size).clip(RoundedCornerShape(14.dp))
                .then(if (onClick != null) Modifier.sfxClickable { onClick() } else Modifier)
        )
    } else {
        IconBadge(R.drawable.ic_pill, k.accentSoft, k.accent)
    }
}

// ======================= شاشة أدويتي =======================

/** صورة الدواء بحجم كبير: تكبير بإصبعين، ضغطتين للتقريب، ضغطة واحدة أو رجوع للإغلاق */
@Composable
private fun PhotoViewer(bmp: android.graphics.Bitmap, title: String, onClose: () -> Unit) {
    val k = LocalKhafagy.current
    BackHandler { onClose() }

    var scale by remember { mutableStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    Box(
        Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.94f))
    ) {
        androidx.compose.foundation.Image(
            bitmap = bmp.asImageBitmap(),
            contentDescription = title,
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .androidx_graphics(scale, offset)
                .androidx_pointer(
                    onTap = { onClose() },
                    onDoubleTap = {
                        if (scale > 1f) { scale = 1f; offset = androidx.compose.ui.geometry.Offset.Zero } else scale = 2.5f
                    },
                    onTransform = { pan, zoom ->
                        scale = (scale * zoom).coerceIn(1f, 5f)
                        offset = if (scale <= 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
                    }
                )
        )

        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RoundIconButton(R.drawable.ic_x, stringResource(R.string.action_close)) { onClose() }
            Text(
                title,
                Modifier.weight(1f).padding(horizontal = 12.dp),
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = androidx.compose.ui.graphics.Color.White,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            Spacer(Modifier.width(44.dp))
        }
    }
}

private fun Modifier.androidx_graphics(scale: Float, offset: androidx.compose.ui.geometry.Offset): Modifier =
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
        translationX = offset.x
        translationY = offset.y
    }

private fun Modifier.androidx_pointer(
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
    onTransform: (androidx.compose.ui.geometry.Offset, Float) -> Unit
): Modifier = this
    .pointerInput(Unit) {
        detectTransformGestures { _, pan, zoom, _ -> onTransform(pan, zoom) }
    }
    .pointerInput(Unit) {
        detectTapGestures(
            onDoubleTap = { onDoubleTap() },
            onTap = { onTap() }
        )
    }

/** بيحمّل صورة دواء محفوظ ويعرضها كبيرة */
@Composable
private fun MedPhotoViewer(m: Medicine, onClose: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val bmp by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(null, m.id, m.photoRev) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MedImages.loadFull(ctx, m.id, m.photoRev) }
    }
    bmp?.let { PhotoViewer(it, m.name, onClose) }
}

@Composable
fun MedsScreen(onClose: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = androidx.compose.ui.platform.LocalContext.current

    var editing by remember { mutableStateOf<Medicine?>(null) }
    var viewing by remember { mutableStateOf<Medicine?>(null) }
    var quickScan by remember { mutableStateOf(false) }
    var showRx by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val stag = remember { StaggerState() }

    BackHandler { onClose() }

    // نحمّل قاعدة الأدوية في الخلفية أول ما الشاشة تفتح عشان ما تعلقش وإنت بتكتب
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            DrugDb.load(ctx)
            Interactions.load(ctx)
        }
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
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.meds_title),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.text,
                    modifier = Modifier.weight(1f)
                )
                KTextButton(onClick = onClose) {
                    Text(stringResource(R.string.action_close), color = k.accent)
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (MedStore.items.isEmpty()) {
                    item {
                        Staggered(0, stag) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                EmptyState(R.drawable.ic_pill, stringResource(R.string.meds_empty), stringResource(R.string.x_empty_meds_hint))
                                PrimaryButton(
                                    text = stringResource(R.string.meds_add_first),
                                    onClick = { quickScan = false; editing = Medicine(id = System.currentTimeMillis(), name = "") },
                                    gold = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }

                item { Staggered(1, stag) { WarningsCard(MedStore.items.toList()) } }

                // 8.16: بحث سريع (بيظهر لما الأدوية تبقى 4 أو أكتر)
                if (MedStore.items.size >= 4) {
                    item {
                        androidx.compose.material3.OutlinedTextField(
                            value = query, onValueChange = { query = it }, singleLine = true,
                            label = { Text(stringResource(R.string.meds_search)) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                val shownMeds = MedStore.items.filter {
                    query.isBlank() || it.name.contains(query, ignoreCase = true) || it.ingredient.contains(query, ignoreCase = true)
                }
                itemsIndexed(shownMeds, key = { _, med -> med.id }) { i, m ->
                    Staggered(2 + i.coerceAtMost(6), stag) {
                        MedCard(m, onPhoto = { viewing = m }) { editing = m }
                    }
                }
            }

            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(
                        text = stringResource(R.string.meds_add),
                        onClick = { quickScan = false; editing = Medicine(id = System.currentTimeMillis(), name = "") },
                        gold = true,
                        modifier = Modifier.weight(1f)
                    )
                    PrimaryButton(
                        text = stringResource(R.string.meds_quick),
                        onClick = { quickScan = true; editing = Medicine(id = System.currentTimeMillis(), name = "") },
                        modifier = Modifier.weight(1f)
                    )
                }
                PrimaryButton(
                    text = stringResource(R.string.rx_btn),
                    onClick = { showRx = true },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    viewing?.let { m -> MedPhotoViewer(m) { viewing = null } }

    editing?.let { m ->
        MedEditScreen(
            initial = m,
            isNew = MedStore.items.none { it.id == m.id },
            onDismiss = { editing = null },
            onSave = { MedStore.upsert(ctx, it); Sfx.saved(ctx); editing = null },
            onDelete = { MedStore.delete(ctx, m.id); Sfx.deleted(ctx); editing = null },
            autoScan = quickScan
        )
    }

    if (showRx) RxDialog(onClose = { showRx = false })
}

@Composable
private fun WarningsCard(meds: List<Medicine>) {
    val k = LocalKhafagy.current
    val ctx = androidx.compose.ui.platform.LocalContext.current

    // نحمّل قواعد البيانات ونفحص في الخلفية عشان الشاشة ما تتقلش
    val result by androidx.compose.runtime.produceState<Pair<List<DrugWarning>, Boolean>?>(null, meds) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            val w = Interactions.check(ctx, meds)
            w to Interactions.available
        }
    }

    val (warnings, interactionsOn) = result ?: return

    if (warnings.isEmpty() && interactionsOn) {
        Text(
            stringResource(R.string.warn_source) + "\n" + stringResource(R.string.warn_disclaimer),
            fontSize = 12.sp,
            color = k.muted
        )
        return
    }

    KCard(container = if (warnings.isEmpty()) null else k.pendingBg) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (warnings.isNotEmpty()) {
                Text(
                    stringResource(R.string.warn_title),
                    fontSize = 15.sp, fontWeight = FontWeight.Bold, color = k.text
                )
                warnings.forEach { w ->
                    val line = if (w.kind == 0)
                        stringResource(R.string.warn_duplicate, w.a, w.b, w.note)
                    else
                        stringResource(R.string.warn_interaction, w.a, w.b) +
                            (if (w.severity.isNotBlank()) " (" + w.severity + ")" else "") +
                            (if (w.note.isNotBlank()) ": " + w.note else "")
                    Text(line, fontSize = 13.sp, color = k.ink2)
                }
            }

            if (!interactionsOn) {
                Text(stringResource(R.string.warn_no_db), fontSize = 12.sp, color = k.muted)
            }

            if (interactionsOn) {
                Text(stringResource(R.string.warn_source), fontSize = 12.sp, color = k.muted)
            }

            Text(stringResource(R.string.warn_disclaimer), fontSize = 12.sp, color = k.muted)
        }
    }
}

@Composable
private fun MedCard(m: Medicine, onPhoto: () -> Unit, onClick: () -> Unit) {
    val k = LocalKhafagy.current
    val cardCtx = androidx.compose.ui.platform.LocalContext.current

    KCard(Modifier.sfxClickable { onClick() }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MedPhoto(m, 56.dp, onClick = if (m.photoRev != 0L) onPhoto else null)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(m.name, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = k.text)
                    val sub = listOfNotNull(
                        m.dose.takeIf { it.isNotBlank() },
                        when (m.instruction) {
                            1 -> stringResource(R.string.instr_before_n, m.foodMin.toString())
                            2 -> stringResource(R.string.instr_after_n, m.foodMin.toString())
                            else -> null
                        }
                    ).joinToString(" • ")
                    if (sub.isNotEmpty()) Text(sub, fontSize = 13.sp, color = k.muted)
                }
            }

            Spacer(Modifier.height(6.dp))

            Text(
                if (m.slot >= 0) stringResource(R.string.dose_n, (m.slot + 1).toString())
                else stringResource(R.string.slot_none),
                fontSize = 13.sp,
                color = k.ink2
            )

            val low = m.slot >= 0 && m.pillsLeft / m.perDose <= m.lowDays
            Text(
                stringResource(R.string.pills_left, m.pillsLeft.toString()),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (low) k.gold else k.text
            )

            // الدواء قرّب يخلص: زرار يبعت طلب إعادة للصيدلية (واتساب أو أي تطبيق)
            if (low) {
                val reorderCtx = androidx.compose.ui.platform.LocalContext.current
                Text(
                    stringResource(R.string.reorder_btn),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.accent,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .sfxClickable {
                            val txt = reorderCtx.getString(
                                R.string.reorder_text,
                                (m.name + if (m.dose.isNotBlank()) " " + m.dose else ""),
                                m.pillsLeft.toString()
                            )
                            val i = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_TEXT, txt)
                            }
                            reorderCtx.startActivity(
                                android.content.Intent.createChooser(i, null).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                )
            }

            // الجدول (لو مش كل يوم)
            // (stringResource لازم يتنادى جوه Composable، فنجهّز أسماء الأيام الأول)
            val dayLabels = listOf(
                R.string.day_sun, R.string.day_mon, R.string.day_tue, R.string.day_wed,
                R.string.day_thu, R.string.day_fri, R.string.day_sat
            ).map { stringResource(it) }

            when (m.schedType) {
                SCHED_WEEKDAYS -> Text(
                    stringResource(
                        R.string.card_sched_days,
                        (0..6).filter { ((m.daysMask shr it) and 1) == 1 }
                            .joinToString("، ") { dayLabels[it] }
                    ),
                    fontSize = 12.sp, color = k.muted
                )
                SCHED_EVERY_N -> Text(
                    stringResource(R.string.card_sched_every, m.everyN.toString()),
                    fontSize = 12.sp, color = k.muted
                )
                SCHED_EVERY_HOURS -> {
                    Text(
                        stringResource(R.string.card_sched_hours, m.intervalHours.toString()),
                        fontSize = 12.sp, color = k.muted
                    )
                    val next = if (m.slot >= 0) IntervalDoses.nextDueTime(cardCtx, m.slot) else null
                    if (next != null) {
                        Text(
                            stringResource(R.string.card_next_dose, formatTime(next.first, next.second)),
                            fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = k.gold
                        )
                    }
                }
            }

            // الكورس
            val lastDay = m.courseLastDay()
            if (lastDay != null) {
                val daysLeft = lastDay - MedStore.epochDay() + 1
                Text(
                    if (daysLeft <= 0) stringResource(R.string.card_course_done)
                    else stringResource(R.string.card_course_left, daysLeft.toString()),
                    fontSize = 12.sp,
                    color = if (daysLeft <= 0) k.gold else k.muted
                )
            }

            // الصلاحية
            if (m.expiryYm > 0) {
                val expLeft = MedStore.expiryLastDay(m.expiryYm) - MedStore.epochDay()
                Text(
                    if (expLeft < 0) stringResource(R.string.card_expired, MedStore.expiryText(m.expiryYm))
                    else stringResource(R.string.card_expiry, MedStore.expiryText(m.expiryYm)),
                    fontSize = 12.sp,
                    fontWeight = if (expLeft <= MedStore.EXPIRY_WARN_DAYS) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (expLeft <= MedStore.EXPIRY_WARN_DAYS) k.gold else k.muted
                )
            } else {
                Text(stringResource(R.string.card_no_expiry), fontSize = 12.sp, color = k.gold)
            }
        }
    }
}

@Composable
internal fun RoundIconButton(
    res: Int,
    desc: String,
    gold: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val k = LocalKhafagy.current
    val bg = if (gold && enabled) k.gold else k.surface2
    val fg = if (gold && enabled) k.onGold else if (enabled) k.ink2 else k.muted

    Box(
        Modifier
            .size(44.dp)
            .clip(androidx.compose.foundation.shape.CircleShape)
            .background(bg)
            .sfxClickable(enabled = enabled, onClick = onClick)
            .androidx_semantics(desc),
        contentAlignment = Alignment.Center
    ) { KIcon(res, fg, 22.dp) }
}

private fun Modifier.androidx_semantics(desc: String): Modifier =
    this.then(Modifier.semantics { contentDescription = desc })

/** أيقونة إجراء كبيرة (معرض / كاميرا / قراءة) مع كلمة صغيرة تحتها */
@Composable
private fun ActionTile(res: Int, label: String, busy: Boolean = false, onClick: () -> Unit) {
    val k = LocalKhafagy.current

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(k.surface2)
                .border(1.dp, k.line, RoundedCornerShape(18.dp))
                .sfxClickable(enabled = !busy, onClick = onClick)
                .androidx_semantics(label),
            contentAlignment = Alignment.Center
        ) {
            if (busy) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(22.dp), color = k.gold, strokeWidth = 2.dp
                )
            } else {
                KIcon(res, k.accent, 26.dp)
            }
        }
        Text(label, fontSize = 11.sp, color = k.muted, maxLines = 1)
    }
}

@Composable
private fun SectionCard(
    icon: Int,
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val k = LocalKhafagy.current

    KCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    Modifier.size(32.dp).clip(androidx.compose.foundation.shape.CircleShape).background(k.accentSoft),
                    contentAlignment = Alignment.Center
                ) { KIcon(icon, k.accent, 18.dp) }
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = k.text)
                if (trailing != null) {
                    Spacer(Modifier.weight(1f))
                    trailing()
                }
            }
            content()
        }
    }
}

@Composable
private fun IconChip(res: Int?, text: String, on: Boolean, onClick: () -> Unit) {
    val k = LocalKhafagy.current

    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (on) k.gold else k.surface2)
            .sfxClickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (res != null) KIcon(res, if (on) k.onGold else k.ink2, 16.dp)
        Text(
            text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            color = if (on) k.onGold else k.ink2
        )
    }
}

@Composable
private fun NumberStepper(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    step: Int = 1,
    onChange: (Int) -> Unit
) {
    val k = LocalKhafagy.current

    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp, color = k.ink2)

        RoundIconButton(R.drawable.ic_minus, "-", enabled = value > min) {
            onChange((value - step).coerceAtLeast(min))
        }
        Text(
            value.toString(),
            Modifier.width(52.dp),
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = k.text,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        RoundIconButton(R.drawable.ic_plus, "+", enabled = value < max) {
            onChange((value + step).coerceAtMost(max))
        }
    }
}

private fun hasCameraPermission(ctx: Context) =
    androidx.core.content.ContextCompat.checkSelfPermission(
        ctx, android.Manifest.permission.CAMERA
    ) == android.content.pm.PackageManager.PERMISSION_GRANTED

private fun Context.findActivity(): android.app.Activity? {
    var c: Context? = this
    while (c is android.content.ContextWrapper) {
        if (c is android.app.Activity) return c
        c = c.baseContext
    }
    return null
}

@Composable
private fun MedEditScreen(
    initial: Medicine,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (Medicine) -> Unit,
    onDelete: () -> Unit,
    autoScan: Boolean = false
) {
    val k = LocalKhafagy.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    BackHandler { onDismiss() }

    var name by remember { mutableStateOf(initial.name) }
    var dose by remember { mutableStateOf(initial.dose) }
    var pills by remember { mutableStateOf(if (isNew) "" else initial.pillsLeft.toString()) }
    var per by remember { mutableStateOf(initial.perDose) }
    var low by remember { mutableStateOf(initial.lowDays) }
    var instr by remember { mutableStateOf(initial.instruction) }
    var slot by remember { mutableStateOf(initial.slot) }
    var foodMin by remember { mutableStateOf(initial.foodMin) }
    var ingredient by remember { mutableStateOf(initial.ingredient) }
    var schedType by remember { mutableStateOf(initial.schedType) }
    var daysMask by remember { mutableStateOf(initial.daysMask) }
    var everyN by remember { mutableStateOf(initial.everyN) }
    var courseDays by remember { mutableStateOf(initial.courseDays) }
    var intervalH by remember { mutableStateOf(initial.intervalHours) }
    var gtin by remember { mutableStateOf(initial.gtin) }
    var critical by remember { mutableStateOf(initial.critical) }
    var viewerBmp by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val nowCal = remember { java.util.Calendar.getInstance() }
    val thisYear = nowCal.get(java.util.Calendar.YEAR)
    var expiryOn by remember { mutableStateOf(initial.expiryYm > 0 || isNew) }
    var expMonth by remember {
        mutableStateOf(if (initial.expiryYm > 0) initial.expiryYm % 100 else nowCal.get(java.util.Calendar.MONTH) + 1)
    }
    var expYear by remember {
        mutableStateOf(if (initial.expiryYm > 0) initial.expiryYm / 100 else thisYear + 1)
    }
    var newPhoto by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var removePhoto by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf<List<DrugHit>>(emptyList()) }
    var pickedName by remember { mutableStateOf<String?>(initial.name.ifBlank { null }) }
    var scanning by remember { mutableStateOf(false) }
    var scanMsg by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var codeMsg by remember { mutableStateOf<String?>(null) }
    var linkToOpen by remember { mutableStateOf<CodeResult.Link?>(null) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = k.text,
        unfocusedTextColor = k.text,
        focusedContainerColor = k.surface2,
        unfocusedContainerColor = k.surface2,
        focusedBorderColor = k.gold,
        unfocusedBorderColor = k.line,
        focusedLabelColor = k.gold,
        unfocusedLabelColor = k.muted,
        cursorColor = k.gold
    )
    val fieldShape = RoundedCornerShape(14.dp)

    // ---------- الأذونات: الكاميرا (المعرض بيستخدم منتقي الصور بتاع النظام، مش محتاج إذن) ----------
    val prefs = remember { ctx.getSharedPreferences("khafagy_ui", Context.MODE_PRIVATE) }
    var camDenied by remember { mutableStateOf(false) }
    var pendingCamera by remember { mutableStateOf<(() -> Unit)?>(null) }

    val camPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { granted ->
        camDenied = !granted
        if (granted) pendingCamera?.invoke()
        pendingCamera = null
    }

    fun withCamera(action: () -> Unit) {
        if (hasCameraPermission(ctx)) {
            camDenied = false
            action()
        } else {
            pendingCamera = action
            camPermission.launch(android.Manifest.permission.CAMERA)
        }
    }

    // أول ما الشاشة تتفتح لأول مرة: نطلب إذن الكاميرا قبل أي حاجة
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (!hasCameraPermission(ctx) && !prefs.getBoolean("cam_asked", false)) {
            prefs.edit().putBoolean("cam_asked", true).apply()
            camPermission.launch(android.Manifest.permission.CAMERA)
        }
    }

    // ---------- الصورة ----------
    val pickPhoto = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) scope.launch {
            val b = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MedImages.decode(ctx, uri) }
            if (b != null) { newPhoto = b; removePhoto = false }
        }
    }

    val takePhoto = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.TakePicturePreview()
    ) { b ->
        if (b != null) scope.launch {
            newPhoto = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { MedImages.fit(b) }
            removePhoto = false
        }
    }

    // ---------- اقتراحات الاسم من قاعدة الأدوية ----------
    androidx.compose.runtime.LaunchedEffect(name) {
        if (name == pickedName) { suggestions = emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(200)
        suggestions = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            DrugDb.search(ctx, name)
        }
    }

    // ---------- قراءة اسم الدواء من العلبة ----------
    val boxFile = remember { java.io.File(ctx.cacheDir, "ocr").apply { mkdirs() }.resolve("box.jpg") }
    val boxUri = remember {
        androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", boxFile)
    }
    val scanBox = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.TakePicture()
    ) { ok ->
        if (ok) scope.launch {
            scanning = true
            scanMsg = null
            val text = BoxReader.readText(ctx, boxUri)
            val hits = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                DrugDb.matchText(ctx, text)
            }
            suggestions = hits
            pickedName = null
            scanMsg = if (hits.isEmpty()) R.string.scan_none else R.string.scan_pick

            // الصلاحية والتشغيلة من الطباعة على العلبة
            val printedParts = ArrayList<String>()
            CodeScan.expiryFromText(text)?.let { ym ->
                expiryOn = true
                expYear = (ym / 100).coerceIn(thisYear - 2, thisYear + 20)
                expMonth = ym % 100
                printedParts.add(ctx.getString(R.string.code_read_exp, String.format("%02d/%d", ym % 100, ym / 100)))
            }
            if (printedParts.isEmpty()) printedParts.add(ctx.getString(R.string.scan_no_exp))
            CodeScan.batchFromText(text)?.let { printedParts.add(ctx.getString(R.string.code_batch, it)) }
            if (printedParts.isNotEmpty()) codeMsg = printedParts.joinToString(" • ")
            if (newPhoto == null && initial.photoRev == 0L) {
                newPhoto = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    MedImages.decode(ctx, boxUri)
                }
            }
            scanning = false
        }
    }

    fun scanCode() {
        CodeScan.start(
            ctx,
            onRaw = { raw ->
                when (val r = CodeScan.decode(raw)) {
                    is CodeResult.Link -> { codeMsg = null; linkToOpen = r }
                    is CodeResult.Gs1 -> {
                        val ym = r.expiryYm
                        val parts = ArrayList<String>()
                        if (ym != null) {
                            expiryOn = true
                            expYear = (ym / 100).coerceIn(thisYear - 2, thisYear + 20)
                            expMonth = ym % 100
                            parts.add(ctx.getString(R.string.code_read_exp, String.format("%02d/%d", ym % 100, ym / 100)))
                        }
                        if (r.batch.isNotBlank()) parts.add(ctx.getString(R.string.code_batch, r.batch))
                        codeMsg = if (parts.isEmpty()) ctx.getString(R.string.code_unknown) else parts.joinToString(" • ")
                    }
                    is CodeResult.Ean -> {
                        gtin = r.code
                        val known = MedStore.items.firstOrNull { it.gtin == r.code && it.id != initial.id }
                        if (known != null) {
                            if (name.isBlank()) {
                                name = known.name
                                pickedName = known.name
                                ingredient = known.ingredient
                                if (dose.isBlank()) dose = known.dose
                            }
                            codeMsg = ctx.getString(R.string.code_ean_known, known.name)
                        } else {
                            val hits = DrugDb.byBarcode(ctx, r.code)
                            if (hits.size == 1) {
                                val h = hits[0]
                                if (name.isBlank()) {
                                    name = h.nameEn
                                    pickedName = h.nameEn
                                    if (ingredient.isBlank()) ingredient = h.sci
                                }
                                codeMsg = ctx.getString(R.string.code_ean_db, h.nameEn)
                            } else if (hits.size > 1) {
                                suggestions = hits.take(8)
                                pickedName = null
                                codeMsg = ctx.getString(R.string.code_ean_multi, hits.size)
                            } else {
                                val country = ctx.getString(if (r.egypt) R.string.country_egypt else R.string.country_other)
                                codeMsg = ctx.getString(R.string.code_ean, r.code, country) + "\n" + ctx.getString(R.string.code_ean_note)
                            }
                        }
                    }
                    CodeResult.Unknown -> codeMsg = ctx.getString(R.string.code_unknown)
                }
            },
            onFail = { codeMsg = ctx.getString(R.string.code_fail) }
        )
    }

    fun save() {
        if (saving || name.isBlank()) return
        saving = true
        scope.launch {
            var rev = initial.photoRev
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val p = newPhoto
                if (p != null) {
                    MedImages.save(ctx, initial.id, p)
                    rev = System.currentTimeMillis()
                } else if (removePhoto) {
                    MedImages.delete(ctx, initial.id)
                    rev = 0L
                }
            }
            val today = MedStore.epochDay()
            // لو الجدول أو الكورس اتغيّر (أو أول مرة) العدّ بيبدأ من النهارده
            val restart = initial.startDay <= 0L ||
                schedType != initial.schedType ||
                everyN != initial.everyN ||
                courseDays != initial.courseDays

            onSave(
                initial.copy(
                    schedType = schedType,
                    daysMask = daysMask,
                    everyN = everyN,
                    courseDays = courseDays,
                    startDay = if (restart) today else initial.startDay,
                    expiryYm = if (expiryOn) expYear * 100 + expMonth else 0,
                    name = name.trim(),
                    dose = dose.trim(),
                    instruction = instr,
                    slot = slot,
                    pillsLeft = pills.toIntOrNull() ?: 0,
                    perDose = per,
                    lowDays = low,
                    foodMin = foodMin,
                    ingredient = ingredient,
                    intervalHours = intervalH,
                    gtin = gtin,
                    critical = critical,
                    photoRev = rev
                )
            )
        }
    }

    // 8.1: الإضافة السريعة: لو جينا من "مسح باركود" بنفتح الماسح على طول
    androidx.compose.runtime.LaunchedEffect(Unit) { if (autoScan) scanCode() }

    Box(
        Modifier
            .fillMaxSize()
            .background(k.bg)
            .statusBarsPadding()
            .androidx_imePadding()
            .smoothEnter()
    ) {
        Column(Modifier.fillMaxSize()) {

            // ---------- الشريط العلوي ----------
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RoundIconButton(R.drawable.ic_x, stringResource(R.string.action_close)) { onDismiss() }

                Text(
                    stringResource(if (isNew) R.string.meds_add else R.string.meds_edit),
                    Modifier.weight(1f),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.text,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )

                RoundIconButton(
                    R.drawable.ic_check, stringResource(R.string.action_save),
                    gold = true, enabled = name.isNotBlank() && !saving
                ) { save() }
            }

            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {

                // ---------- الصورة + الأدوات ----------
                KCard {
                    Row(
                        Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        val shown = newPhoto
                        Box(
                            Modifier
                                .size(104.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(k.surface2)
                                .border(1.dp, k.line, RoundedCornerShape(24.dp))
                                .sfxClickable(enabled = shown != null || (!removePhoto && initial.photoRev != 0L)) {
                                    if (shown != null) viewerBmp = shown
                                    else scope.launch {
                                        viewerBmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            MedImages.loadFull(ctx, initial.id, initial.photoRev)
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            if (shown != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = shown.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else if (!removePhoto && initial.photoRev != 0L) {
                                MedPhoto(initial, 104.dp)
                            } else {
                                KIcon(R.drawable.ic_image, k.muted, 40.dp)
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                ActionTile(R.drawable.ic_image, stringResource(R.string.act_gallery)) {
                                    pickPhoto.launch(
                                        androidx.activity.result.PickVisualMediaRequest(
                                            androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                                        )
                                    )
                                }
                                ActionTile(R.drawable.ic_camera, stringResource(R.string.act_camera)) {
                                    withCamera { takePhoto.launch(null) }
                                }
                                ActionTile(
                                    R.drawable.ic_scan, stringResource(R.string.act_scan), busy = scanning
                                ) {
                                    withCamera { scanBox.launch(boxUri) }
                                }
                            }

                            if (newPhoto != null || (!removePhoto && initial.photoRev != 0L)) {
                                Row(
                                    Modifier.sfxClickable { newPhoto = null; removePhoto = true },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    KIcon(R.drawable.ic_trash, k.muted, 16.dp)
                                    Text(stringResource(R.string.photo_remove), fontSize = 12.sp, color = k.muted)
                                }
                            }
                        }
                    }

                    if (camDenied) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .sfxClickable {
                                    ctx.startActivity(
                                        android.content.Intent(
                                            android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            android.net.Uri.parse("package:" + ctx.packageName)
                                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                    )
                                }
                                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            KIcon(R.drawable.ic_settings_gear, k.gold, 18.dp)
                            Text(stringResource(R.string.perm_camera_needed), fontSize = 12.sp, color = k.gold)
                        }
                    }
                }

                // ---------- مسح الكود على العلبة ----------
                KCard {
                    Column(Modifier.fillMaxWidth()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .sfxClickable { scanCode() }
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            IconBadge(R.drawable.ic_qr, k.accentSoft, k.accent)
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.scan_code_title), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = k.text)
                                Text(stringResource(R.string.scan_code_sub), fontSize = 12.sp, color = k.muted)
                            }
                        }
                        codeMsg?.let {
                            Text(it, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp), fontSize = 12.sp, color = k.ink2)
                        }
                    }
                }

                // ---------- الاسم والجرعة ----------
                SectionCard(
                    R.drawable.ic_pill,
                    stringResource(R.string.f_name),
                    trailing = {
                        val canOpen = name.isNotBlank()
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(if (canOpen) k.accentSoft else k.surface2)
                                .sfxClickable(enabled = canOpen) { showInfo = true }
                                .androidx_semantics(stringResource(R.string.med_details)),
                            contentAlignment = Alignment.Center
                        ) { KIcon(R.drawable.ic_more_vert, if (canOpen) k.accent else k.muted, 20.dp) }
                    }
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it; ingredient = "" },
                        label = { Text(stringResource(R.string.f_name)) },
                        singleLine = true,
                        shape = fieldShape,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (suggestions.isNotEmpty()) {
                        scanMsg?.let { Text(stringResource(it), color = k.muted, fontSize = 12.sp) }
                        suggestions.forEach { h ->
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(k.surface2)
                                    .sfxClickable {
                                        name = h.nameEn
                                        pickedName = h.nameEn
                                        ingredient = h.sci
                                        suggestions = emptyList()
                                        scanMsg = null
                                    }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Text(h.nameEn, color = k.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                val sub = listOf(h.nameAr, h.sci).filter { it.isNotBlank() }.joinToString(" • ")
                                if (sub.isNotEmpty()) Text(sub, color = k.muted, fontSize = 12.sp)
                            }
                        }
                    } else if (scanMsg != null) {
                        Text(stringResource(scanMsg!!), color = k.muted, fontSize = 12.sp)
                    }

                    if (ingredient.isNotBlank()) {
                        Text(stringResource(R.string.f_ingredient, ingredient), color = k.ink2, fontSize = 12.sp)
                    }

                    OutlinedTextField(
                        value = dose,
                        onValueChange = { dose = it },
                        label = { Text(stringResource(R.string.f_dose)) },
                        singleLine = true,
                        shape = fieldShape,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // ---------- الأكل ----------
                SectionCard(R.drawable.ic_clipboard_list, stringResource(R.string.f_instruction)) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconChip(R.drawable.ic_ban, stringResource(R.string.instr_none), instr == 0) { instr = 0 }
                        IconChip(R.drawable.ic_utensils, stringResource(R.string.instr_before), instr == 1) { instr = 1 }
                        IconChip(R.drawable.ic_utensils, stringResource(R.string.instr_after), instr == 2) { instr = 2 }
                    }

                    if (instr != 0) {
                        NumberStepper(
                            label = stringResource(
                                if (instr == 1) R.string.f_food_before_min else R.string.f_food_after_min
                            ),
                            value = foodMin, min = 5, max = 240, step = 5
                        ) { foodMin = it }
                    }
                }

                // ---------- الجرعة في الصندوق ----------
                SectionCard(R.drawable.ic_grid, stringResource(R.string.f_slot)) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconChip(R.drawable.ic_ban, stringResource(R.string.slot_none), slot < 0) { slot = -1 }
                        (0..3).forEach { i ->
                            IconChip(null, (i + 1).toString(), slot == i) { slot = i }
                        }
                    }
                }

                // ---------- الجدول والكورس ----------
                SectionCard(R.drawable.ic_calendar, stringResource(R.string.f_schedule)) {
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconChip(null, stringResource(R.string.sched_daily), schedType == SCHED_DAILY) {
                            schedType = SCHED_DAILY
                        }
                        IconChip(null, stringResource(R.string.sched_days), schedType == SCHED_WEEKDAYS) {
                            schedType = SCHED_WEEKDAYS
                        }
                        IconChip(null, stringResource(R.string.sched_every), schedType == SCHED_EVERY_N) {
                            schedType = SCHED_EVERY_N
                        }
                        IconChip(null, stringResource(R.string.sched_hours), schedType == SCHED_EVERY_HOURS) {
                            schedType = SCHED_EVERY_HOURS
                        }
                    }

                    if (schedType == SCHED_WEEKDAYS) {
                        val dayNames = listOf(
                            R.string.day_sun, R.string.day_mon, R.string.day_tue, R.string.day_wed,
                            R.string.day_thu, R.string.day_fri, R.string.day_sat
                        )
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            (0..6).forEach { d ->
                                val on = ((daysMask shr d) and 1) == 1
                                IconChip(null, stringResource(dayNames[d]), on) {
                                    val next = daysMask xor (1 shl d)
                                    // لازم يفضل يوم واحد على الأقل
                                    if ((next and 127) != 0) daysMask = next and 127
                                }
                            }
                        }
                    }

                    if (schedType == SCHED_EVERY_N) {
                        NumberStepper(stringResource(R.string.f_every_n), everyN, 2, 30) { everyN = it }
                    }

                    if (schedType == SCHED_EVERY_HOURS) {
                        NumberStepper(stringResource(R.string.f_every_hours), intervalH, 1, 24) { intervalH = it }
                        Text(stringResource(R.string.hours_hint), fontSize = 12.sp, color = k.muted)
                    }

                    NumberStepper(stringResource(R.string.f_course_days), courseDays, 0, 365) { courseDays = it }

                    if (schedType != SCHED_EVERY_HOURS) {
                        Text(stringResource(R.string.sched_hint), fontSize = 12.sp, color = k.muted)
                    }
                }

                // ---------- دواء حرج (8.8) ----------
                SectionCard(R.drawable.ic_bell, stringResource(R.string.f_critical)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconChip(null, stringResource(R.string.critical_no), !critical) { critical = false }
                        IconChip(null, stringResource(R.string.critical_yes), critical) { critical = true }
                    }
                    Text(stringResource(R.string.critical_hint), fontSize = 12.sp, color = k.muted)
                }

                // ---------- تاريخ الصلاحية ----------
                SectionCard(R.drawable.ic_calendar_x, stringResource(R.string.f_expiry)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconChip(null, stringResource(R.string.expiry_none), !expiryOn) { expiryOn = false }
                        IconChip(null, stringResource(R.string.expiry_set), expiryOn) { expiryOn = true }
                    }

                    Text(stringResource(R.string.expiry_hint), fontSize = 12.sp, color = k.muted)

                    if (expiryOn) {
                        NumberStepper(stringResource(R.string.f_exp_month), expMonth, 1, 12) { expMonth = it }
                        NumberStepper(stringResource(R.string.f_exp_year), expYear, thisYear - 2, thisYear + 20) {
                            expYear = it
                        }
                    }
                }

                // ---------- المخزون ----------
                SectionCard(R.drawable.ic_package, stringResource(R.string.f_stock)) {
                    OutlinedTextField(
                        value = pills,
                        onValueChange = { pills = it.filter(Char::isDigit).take(4) },
                        label = { Text(stringResource(R.string.f_pills_left)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = fieldShape,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                    NumberStepper(stringResource(R.string.f_per_dose), per, 1, 20) { per = it }
                    NumberStepper(stringResource(R.string.f_low_days), low, 1, 30) { low = it }
                }

                // ---------- حذف ----------
                if (!isNew) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .sfxClickable { onDelete() }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        KIcon(R.drawable.ic_trash, k.gold, 20.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_delete), color = k.gold, fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(Modifier.height(24.dp).navigationBarsPadding())
            }
        }

        if (showInfo) {
            DrugDetailsScreen(name.trim(), ingredient) { showInfo = false }
        }

        viewerBmp?.let { PhotoViewer(it, name.trim()) { viewerBmp = null } }

        linkToOpen?.let { l ->
            AlertDialog(
                onDismissRequest = { linkToOpen = null },
                containerColor = k.surface,
                titleContentColor = k.text,
                textContentColor = k.ink2,
                title = { Text(stringResource(R.string.dlg_open_title)) },
                text = {
                    Text(
                        stringResource(if (l.egyGov) R.string.dlg_open_gov else R.string.dlg_open_warn, l.host)
                    )
                },
                confirmButton = {
                    KTextButton(onClick = {
                        runCatching {
                            ctx.startActivity(
                                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(l.url))
                                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                        linkToOpen = null
                    }) { Text(stringResource(R.string.dlg_open), color = k.gold) }
                },
                dismissButton = {
                    KTextButton(onClick = { linkToOpen = null }) {
                        Text(stringResource(R.string.action_cancel), color = k.muted)
                    }
                }
            )
        }
    }
}

private fun Modifier.androidx_imePadding(): Modifier = this.imePadding()
