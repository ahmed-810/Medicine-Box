package com.example.medicinebox

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
    val ingredient: String = ""
)

object MedStore {

    val items = mutableStateListOf<Medicine>()
    private var loaded = false

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("khafagy_meds", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true

        val raw = prefs(ctx).getString("list", null) ?: return

        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                items.add(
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
                        ingredient = o.optString("ingredient", "")
                    )
                )
            }
        }
    }

    private fun persist(ctx: Context) {
        val arr = JSONArray()
        items.forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id).put("name", m.name).put("dose", m.dose)
                    .put("instruction", m.instruction).put("slot", m.slot)
                    .put("pillsLeft", m.pillsLeft).put("perDose", m.perDose)
                    .put("lowDays", m.lowDays).put("foodMin", m.foodMin).put("photoRev", m.photoRev).put("ingredient", m.ingredient)
            )
        }
        prefs(ctx).edit().putString("list", arr.toString()).apply()
    }

    fun upsert(ctx: Context, m: Medicine) {
        val i = items.indexOfFirst { it.id == m.id }
        if (i >= 0) items[i] = m else items.add(m)
        persist(ctx)
        FoodAlerts.scheduleAll(ctx)
    }

    fun delete(ctx: Context, id: Long) {
        items.removeAll { it.id == id }
        persist(ctx)
        MedImages.delete(ctx, id)
        FoodAlerts.scheduleAll(ctx)
    }

    /** كل الأدوية المربوطة بخانة (0..3) */
    fun forSlot(slot: Int): List<Medicine> = items.filter { it.slot == slot }

    fun namesForSlot(slot: Int): String =
        forSlot(slot).joinToString(" • ") { it.name }

    /** بيتنادى لما الصندوق يبلّغ إن الجرعة اتاخدت: بينقّص الحبوب وبيبعت تنبيه لو قربت تخلص */
    fun onTaken(ctx: Context, doseNumber: Int) {
        val slot = doseNumber - 1
        var changed = false

        forSlot(slot).forEach { m ->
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

    private const val MAX_SIDE = 512
    private const val QUALITY = 80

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

    fun delete(ctx: Context, id: Long) {
        file(ctx, id).delete()
        cache.evictAll()
    }

    /** للعرض في القوائم: بنفك الصورة بنص الحجم عشان تفضل خفيفة. */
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
private fun MedPhoto(m: Medicine, size: Dp) {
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
        )
    } else {
        IconBadge(R.drawable.ic_pill, k.accentSoft, k.accent)
    }
}

// ======================= شاشة أدويتي =======================

@Composable
fun MedsScreen(onClose: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = androidx.compose.ui.platform.LocalContext.current

    var editing by remember { mutableStateOf<Medicine?>(null) }

    BackHandler { onClose() }

    Box(Modifier.fillMaxSize().background(k.bg).statusBarsPadding()) {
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
                TextButton(onClick = onClose) {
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
                        Text(stringResource(R.string.meds_empty), color = k.muted, fontSize = 14.sp)
                    }
                }

                item { WarningsCard(MedStore.items.toList()) }

                items(MedStore.items.toList(), key = { it.id }) { m ->
                    MedCard(m) { editing = m }
                }
            }

            Box(Modifier.padding(16.dp)) {
                PrimaryButton(
                    text = stringResource(R.string.meds_add),
                    onClick = { editing = Medicine(id = System.currentTimeMillis(), name = "") },
                    gold = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    editing?.let { m ->
        MedEditDialog(
            initial = m,
            isNew = MedStore.items.none { it.id == m.id },
            onDismiss = { editing = null },
            onSave = { MedStore.upsert(ctx, it); editing = null },
            onDelete = { MedStore.delete(ctx, m.id); editing = null }
        )
    }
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
private fun MedCard(m: Medicine, onClick: () -> Unit) {
    val k = LocalKhafagy.current

    KCard(Modifier.clickable { onClick() }) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MedPhoto(m, 56.dp)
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
        }
    }
}

@Composable
private fun MedEditDialog(
    initial: Medicine,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (Medicine) -> Unit,
    onDelete: () -> Unit
) {
    val k = LocalKhafagy.current

    var name by remember { mutableStateOf(initial.name) }
    var dose by remember { mutableStateOf(initial.dose) }
    var pills by remember { mutableStateOf(if (isNew) "" else initial.pillsLeft.toString()) }
    var per by remember { mutableStateOf(initial.perDose.toString()) }
    var low by remember { mutableStateOf(initial.lowDays.toString()) }
    var instr by remember { mutableStateOf(initial.instruction) }
    var slot by remember { mutableStateOf(initial.slot) }
    var foodMin by remember { mutableStateOf(initial.foodMin.toString()) }
    var newPhoto by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var removePhoto by remember { mutableStateOf(false) }
    var ingredient by remember { mutableStateOf(initial.ingredient) }
    var suggestions by remember { mutableStateOf<List<DrugHit>>(emptyList()) }
    var pickedName by remember { mutableStateOf<String?>(initial.name.ifBlank { null }) }
    var scanning by remember { mutableStateOf(false) }
    var scanMsg by remember { mutableStateOf<Int?>(null) }

    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    val pickPhoto = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) scope.launch {
            val b = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { MedImages.decode(ctx, uri) }
            if (b != null) { newPhoto = b; removePhoto = false }
        }
    }

    // اقتراحات الاسم من قاعدة الأدوية
    androidx.compose.runtime.LaunchedEffect(name) {
        if (name == pickedName) { suggestions = emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(150)
        suggestions = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            DrugDb.search(ctx, name)
        }
    }

    // قراءة اسم الدواء من صورة العلبة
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
            // الصورة كمان تتحفظ كصورة للدواء لو مفيش صورة
            if (newPhoto == null && initial.photoRev == 0L) {
                newPhoto = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    MedImages.decode(ctx, boxUri)
                }
            }
            scanning = false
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

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = k.text,
        unfocusedTextColor = k.text,
        focusedBorderColor = k.accent,
        unfocusedBorderColor = k.line,
        focusedLabelColor = k.accent,
        unfocusedLabelColor = k.muted,
        cursorColor = k.accent
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = k.surface,
        title = {
            Text(
                stringResource(if (isNew) R.string.meds_add else R.string.meds_edit),
                color = k.text,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // الصورة
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val shown = newPhoto
                    if (shown != null) {
                        androidx.compose.foundation.Image(
                            bitmap = shown.asImageBitmap(),
                            contentDescription = null,
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                            modifier = Modifier.size(72.dp).clip(RoundedCornerShape(14.dp))
                        )
                    } else if (!removePhoto && initial.photoRev != 0L) {
                        MedPhoto(initial, 72.dp)
                    } else {
                        IconBadge(R.drawable.ic_pill, k.accentSoft, k.accent)
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(onClick = {
                            pickPhoto.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
                                )
                            )
                        }) { Text(stringResource(R.string.photo_gallery), color = k.accent) }
                        TextButton(onClick = { takePhoto.launch(null) }) {
                            Text(stringResource(R.string.photo_camera), color = k.accent)
                        }
                        if (newPhoto != null || (!removePhoto && initial.photoRev != 0L)) {
                            TextButton(onClick = { newPhoto = null; removePhoto = true }) {
                                Text(stringResource(R.string.photo_remove), color = k.muted)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = name, onValueChange = { name = it; ingredient = "" },
                    label = { Text(stringResource(R.string.f_name)) },
                    singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth()
                )

                if (suggestions.isNotEmpty()) {
                    scanMsg?.let { Text(stringResource(it), color = k.muted, fontSize = 12.sp) }
                    suggestions.forEach { h ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(k.surface2)
                                .clickable {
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

                TextButton(
                    enabled = !scanning,
                    onClick = { scanBox.launch(boxUri) }
                ) {
                    Text(
                        stringResource(if (scanning) R.string.scan_busy else R.string.scan_box),
                        color = k.accent
                    )
                }
                OutlinedTextField(
                    value = dose, onValueChange = { dose = it },
                    label = { Text(stringResource(R.string.f_dose)) },
                    singleLine = true, colors = fieldColors, modifier = Modifier.fillMaxWidth()
                )

                Text(stringResource(R.string.f_instruction), color = k.ink2, fontSize = 13.sp)
                ChipRow(
                    options = listOf(0, 1, 2),
                    selected = instr,
                    label = {
                        stringResource(
                            when (it) {
                                1 -> R.string.instr_before
                                2 -> R.string.instr_after
                                else -> R.string.instr_none
                            }
                        )
                    }
                ) { instr = it }

                if (instr != 0) {
                    OutlinedTextField(
                        value = foodMin, onValueChange = { foodMin = it.filter(Char::isDigit).take(3) },
                        label = {
                            Text(
                                stringResource(
                                    if (instr == 1) R.string.f_food_before_min else R.string.f_food_after_min
                                )
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Text(stringResource(R.string.f_slot), color = k.ink2, fontSize = 13.sp)
                ChipRow(
                    options = listOf(-1, 0, 1, 2, 3),
                    selected = slot,
                    label = { if (it < 0) stringResource(R.string.slot_none) else (it + 1).toString() }
                ) { slot = it }

                val num = KeyboardOptions(keyboardType = KeyboardType.Number)
                OutlinedTextField(
                    value = pills, onValueChange = { pills = it.filter(Char::isDigit).take(4) },
                    label = { Text(stringResource(R.string.f_pills_left)) },
                    singleLine = true, keyboardOptions = num, colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = per, onValueChange = { per = it.filter(Char::isDigit).take(2) },
                    label = { Text(stringResource(R.string.f_per_dose)) },
                    singleLine = true, keyboardOptions = num, colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = low, onValueChange = { low = it.filter(Char::isDigit).take(2) },
                    label = { Text(stringResource(R.string.f_low_days)) },
                    singleLine = true, keyboardOptions = num, colors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank(),
                onClick = {
                    val fm = (foodMin.toIntOrNull() ?: 30).coerceIn(1, 240)
                    var rev = initial.photoRev
                    newPhoto?.let {
                        MedImages.save(ctx, initial.id, it)
                        rev = System.currentTimeMillis()
                    }
                    if (removePhoto && newPhoto == null) {
                        MedImages.delete(ctx, initial.id)
                        rev = 0L
                    }

                    onSave(
                        initial.copy(
                            foodMin = fm,
                            ingredient = ingredient,
                            photoRev = rev,
                            name = name.trim(),
                            dose = dose.trim(),
                            instruction = instr,
                            slot = slot,
                            pillsLeft = pills.toIntOrNull() ?: 0,
                            perDose = (per.toIntOrNull() ?: 1).coerceAtLeast(1),
                            lowDays = low.toIntOrNull() ?: 3
                        )
                    )
                }
            ) { Text(stringResource(R.string.action_save), color = k.accent) }
        },
        dismissButton = {
            Row {
                if (!isNew) {
                    TextButton(onClick = onDelete) {
                        Text(stringResource(R.string.action_delete), color = k.gold)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.action_cancel), color = k.muted)
                }
            }
        }
    )
}

@Composable
private fun ChipRow(
    options: List<Int>,
    selected: Int,
    label: @Composable (Int) -> String,
    onSelect: (Int) -> Unit
) {
    val k = LocalKhafagy.current

    Row(
        Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { v ->
            val on = v == selected
            Box(
                Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (on) k.accent else k.surface2)
                    .clickable { onSelect(v) }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    label(v),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (on) k.onAccent else k.ink2
                )
            }
        }
    }
}
