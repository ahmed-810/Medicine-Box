package com.example.medicinebox

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

// ======================= اهتزاز خفيف عند "تم" (6.5) =======================

object Haptics {
    fun tick(ctx: Context) {
        runCatching {
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(30, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION") v.vibrate(30)
            }
        }
    }
}

// ======================= وضع كبار السن (6.2) =======================

object SeniorStore {
    private const val PREFS = "khafagy_ui"
    private const val KEY = "senior"

    var on by mutableStateOf(false)
        private set

    fun load(ctx: Context) {
        on = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    }

    fun set(ctx: Context, v: Boolean) {
        on = v
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, v).apply()
    }
}

// ======================= قفل التطبيق بـ PIN (6.4) =======================

object AppLock {
    private const val PREFS = "khafagy_lock"
    private const val GRACE_MS = 30_000L
    private const val MAX_FAILS = 5
    private const val COOLDOWN_MS = 30_000L

    var enabled by mutableStateOf(false)
        private set
    var locked by mutableStateOf(false)
        private set
    var cooldownUntil by mutableLongStateOf(0L)
        private set

    private var fails = 0
    private var bgAt = 0L

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun hash(salt: String, pin: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest((salt + pin).toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    fun load(ctx: Context) {
        enabled = p(ctx).contains("hash")
        locked = enabled
        useBio = p(ctx).getBoolean("bio", false)
    }

    fun setPin(ctx: Context, pin: String) {
        val saltBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val salt = saltBytes.joinToString("") { "%02x".format(it) }
        p(ctx).edit().putString("salt", salt).putString("hash", hash(salt, pin)).apply()
        enabled = true
        locked = false
        fails = 0
    }

    fun clear(ctx: Context) {
        p(ctx).edit().remove("salt").remove("hash").remove("bio").apply()
        useBio = false
        enabled = false
        locked = false
        fails = 0
    }

    /** true لو الـ PIN صح. لو غلط 5 مرات بنوقف المحاولات 30 ثانية. */
    fun check(ctx: Context, pin: String): Boolean {
        if (System.currentTimeMillis() < cooldownUntil) return false
        val salt = p(ctx).getString("salt", "") ?: ""
        val stored = p(ctx).getString("hash", "") ?: ""
        val ok = MessageDigest.isEqual(hash(salt, pin).toByteArray(), stored.toByteArray())
        if (ok) {
            fails = 0
        } else {
            fails++
            if (fails >= MAX_FAILS) {
                fails = 0
                cooldownUntil = System.currentTimeMillis() + COOLDOWN_MS
            }
        }
        return ok
    }

    fun unlock() { locked = false }

    var useBio by mutableStateOf(false)
        private set

    fun loadBio(ctx: Context) { useBio = p(ctx).getBoolean("bio", false) }
    fun setBio(ctx: Context, v: Boolean) { useBio = v; p(ctx).edit().putBoolean("bio", v).apply() }

    fun bioAvailable(ctx: Context): Boolean =
        androidx.biometric.BiometricManager.from(ctx)
            .canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS

    /** بيفتح نافذة البصمة. لو نجحت بنفك القفل. */
    fun promptBio(ctx: Context) {
        val act = ctx.unwrapActivity() as? androidx.fragment.app.FragmentActivity ?: return
        val executor = androidx.core.content.ContextCompat.getMainExecutor(act)
        val prompt = androidx.biometric.BiometricPrompt(act, executor, object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) { unlock() }
        })
        val info = androidx.biometric.BiometricPrompt.PromptInfo.Builder()
            .setTitle(ctx.getString(R.string.x_bio_title))
            .setNegativeButtonText(ctx.getString(R.string.x_bio_use_pin))
            .setAllowedAuthenticators(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        runCatching { prompt.authenticate(info) }
    }

    fun onBackground() { bgAt = System.currentTimeMillis() }

    fun onForeground() {
        if (enabled && bgAt > 0L && System.currentTimeMillis() - bgAt > GRACE_MS) locked = true
        bgAt = 0L
    }
}

/** لوحة أرقام: بتنادي onComplete لما يكتمل 4 أرقام */
@Composable
fun PinPad(title: String, error: String?, onComplete: (String) -> Unit) {
    val k = LocalKhafagy.current
    var pin by remember { mutableStateOf("") }

    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(title, color = k.text, fontWeight = FontWeight.Bold, fontSize = 18.sp, textAlign = TextAlign.Center)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            repeat(4) { i ->
                Box(
                    Modifier.size(16.dp).clip(CircleShape)
                        .background(if (i < pin.length) k.gold else k.line)
                )
            }
        }
        Text(error ?: " ", color = Color(0xFFD64545), fontSize = 13.sp, textAlign = TextAlign.Center)

        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("", "0", "⌫"))
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { key ->
                    Box(
                        Modifier.size(64.dp).clip(CircleShape)
                            .background(if (key.isEmpty()) Color.Transparent else k.surface2)
                            .sfxClickable(enabled = key.isNotEmpty()) {
                                if (key == "⌫") {
                                    pin = pin.dropLast(1)
                                } else if (pin.length < 4) {
                                    pin += key
                                    if (pin.length == 4) {
                                        val done = pin
                                        pin = ""
                                        onComplete(done)
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) { Text(key, color = k.text, fontSize = 24.sp, fontWeight = FontWeight.Medium) }
                }
            }
        }
    }
}

@Composable
fun LockScreen() {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    var error by remember { mutableStateOf<Int?>(null) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(AppLock.cooldownUntil) {
        while (System.currentTimeMillis() < AppLock.cooldownUntil) {
            now = System.currentTimeMillis()
            kotlinx.coroutines.delay(500)
        }
        now = System.currentTimeMillis()
    }
    val wait = ((AppLock.cooldownUntil - now) / 1000L).coerceAtLeast(0L)
    val bioOk = remember { AppLock.useBio && AppLock.bioAvailable(ctx) }
    LaunchedEffect(Unit) { if (bioOk) AppLock.promptBio(ctx) }

    Box(
        Modifier.fillMaxSize().background(k.bg)
            .pointerInput(Unit) { detectTapGestures { } }
            .statusBarsPadding().navigationBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PinPad(
                title = stringResource(R.string.x_lock_enter),
                error = if (wait > 0) stringResource(R.string.x_lock_wait, wait.toInt())
                else error?.let { stringResource(it) }
            ) { pin ->
                if (AppLock.check(ctx, pin)) AppLock.unlock() else { error = R.string.x_lock_wrong; Sfx.error(ctx) }
            }
            if (bioOk) Text(
                stringResource(R.string.x_bio_use), color = k.gold, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                modifier = Modifier.sfxClickable { AppLock.promptBio(ctx) }.padding(8.dp)
            )
            Text(
                stringResource(R.string.x_lock_forgot), color = k.muted, fontSize = 12.sp,
                textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp)
            )
        }
    }
}

// ======================= بطاقة الطوارئ (6.7) =======================

object EmergencyStore {
    private const val PREFS = "khafagy_emerg"
    private const val CHANNEL = "emergency_card"
    private const val NOTIF_ID = 3201

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun get(ctx: Context, key: String): String = p(ctx).getString(key, "") ?: ""
    fun put(ctx: Context, key: String, v: String) { p(ctx).edit().putString(key, v.trim()).apply() }
    fun shown(ctx: Context) = p(ctx).getBoolean("show", false)
    fun setShown(ctx: Context, v: Boolean) { p(ctx).edit().putBoolean("show", v).apply(); refresh(ctx) }

    private fun body(ctx: Context): String {
        val lines = ArrayList<String>()
        fun add(res: Int, key: String) { get(ctx, key).takeIf { it.isNotBlank() }?.let { lines.add(ctx.getString(res, it)) } }
        add(R.string.x_em_l_name, "name")
        add(R.string.x_em_l_blood, "blood")
        add(R.string.x_em_l_allergy, "allergies")
        add(R.string.x_em_l_cond, "conditions")
        val cn = get(ctx, "cname"); val cp = get(ctx, "cphone")
        if (cn.isNotBlank() || cp.isNotBlank()) lines.add(ctx.getString(R.string.x_em_l_contact, "$cn $cp".trim()))
        return lines.joinToString("\n")
    }

    @SuppressLint("MissingPermission")
    fun refresh(ctx: Context) {
        val c = ctx.applicationContext
        EmergencyWidget.updateAll(c)
        val nm = NotificationManagerCompat.from(c)
        val text = body(c)
        if (!shown(c) || text.isBlank()) { nm.cancel(NOTIF_ID); return }
        if (!nm.areNotificationsEnabled()) return

        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CHANNEL, c.getString(R.string.x_em_channel), NotificationManager.IMPORTANCE_LOW)
            ch.lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
            c.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
        val n = NotificationCompat.Builder(c, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_khafagy)
            .setContentIntent(EmergencyActivity.pending(c))
            .setContentTitle(c.getString(R.string.x_em_title))
            .setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        nm.notify(NOTIF_ID, n)
    }
}

// ======================= نسخ احتياطي واستعادة (6.8) =======================

object Backup {
    fun buildJson(ctx: Context): String {
        val photos = JSONObject()
        MedStore.items.forEach { m ->
            MedImages.bytes(ctx, m.id)?.let { photos.put(m.id.toString(), Base64.encodeToString(it, Base64.NO_WRAP)) }
        }
        val em = JSONObject()
        listOf("name", "blood", "allergies", "conditions", "cname", "cphone").forEach { em.put(it, EmergencyStore.get(ctx, it)) }
        val root = JSONObject()
            .put("app", "khafagy").put("version", 1).put("createdAt", System.currentTimeMillis())
            .put("meds", JSONArray(MedStore.toJson())).put("photos", photos).put("emergency", em)
        return root.toString()
    }

    fun export(ctx: Context, uri: Uri): Boolean = runCatching {
        val json = buildJson(ctx)
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        true
    }.getOrDefault(false)

    /** بيرجع عدد الأدوية المسترجعة، أو -1 لو الملف مش نسخة صالحة، -2 لو مشفّرة وعايزة كلمة سر، -3 لو كلمة السر غلط */
    fun restore(ctx: Context, uri: Uri, password: String? = null): Int = runCatching {
        val text = ctx.contentResolver.openInputStream(uri)!!.use { String(it.readBytes(), Charsets.UTF_8) }
        var root = JSONObject(text)
        if (root.optString("app") != "khafagy") return@runCatching -1
        if (root.optInt("enc", 0) == 1) {
            if (password.isNullOrEmpty()) return@runCatching -2
            val plain = BackupCrypto.decrypt(root, password) ?: return@runCatching -3
            root = JSONObject(plain)
            if (root.optString("app") != "khafagy") return@runCatching -1
        }
        val arr = root.getJSONArray("meds")
        val meds = MedStore.parse(arr.toString())
        if (meds.size != arr.length()) return@runCatching -1
        MedStore.replaceAll(ctx, meds)
        val photos = root.optJSONObject("photos")
        meds.forEach { m ->
            photos?.optString(m.id.toString(), "")?.takeIf { it.isNotEmpty() }?.let {
                MedImages.saveBytes(ctx, m.id, Base64.decode(it, Base64.NO_WRAP))
            }
        }
        root.optJSONObject("emergency")?.let { em ->
            listOf("name", "blood", "allergies", "conditions", "cname", "cphone").forEach { EmergencyStore.put(ctx, it, em.optString(it, "")) }
            EmergencyStore.refresh(ctx)
        }
        CloudSync.markDirty(ctx)
        meds.size
    }.getOrDefault(-1)
}

// ======================= تشفير النسخة التلقائية =======================

/** AES-256-GCM بمفتاح مشتق من كلمة سر (PBKDF2). الملف بيحمل الـ salt والـ iv عشان الاستعادة على أي موبايل بكلمة السر. */
object BackupCrypto {
    private const val ITER = 120_000
    private val rnd = java.security.SecureRandom()

    private fun kdfName() =
        if (Build.VERSION.SDK_INT >= 26) "PBKDF2WithHmacSHA256" else "PBKDF2WithHmacSHA1"

    fun newSalt(): ByteArray = ByteArray(16).also { rnd.nextBytes(it) }

    fun deriveKey(password: String, salt: ByteArray, kdf: String): ByteArray {
        val spec = javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, ITER, 256)
        return javax.crypto.SecretKeyFactory.getInstance(kdf).generateSecret(spec).encoded
    }

    fun currentKdf() = kdfName()

    fun encrypt(plain: String, key: ByteArray, salt: ByteArray, kdf: String): String {
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.GCMParameterSpec(128, iv))
        val data = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        return JSONObject()
            .put("app", "khafagy").put("enc", 1).put("kdf", kdf).put("iter", ITER)
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            .put("data", Base64.encodeToString(data, Base64.NO_WRAP))
            .toString()
    }

    /** null لو كلمة السر غلط أو الملف اتلعب فيه */
    fun decrypt(root: JSONObject, password: String): String? = runCatching {
        val salt = Base64.decode(root.getString("salt"), Base64.NO_WRAP)
        val iv = Base64.decode(root.getString("iv"), Base64.NO_WRAP)
        val data = Base64.decode(root.getString("data"), Base64.NO_WRAP)
        val kdf = root.optString("kdf", "PBKDF2WithHmacSHA1")
        val iter = root.optInt("iter", ITER)
        val spec = javax.crypto.spec.PBEKeySpec(password.toCharArray(), salt, iter, 256)
        val key = javax.crypto.SecretKeyFactory.getInstance(kdf).generateSecret(spec).encoded
        val c = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        c.init(javax.crypto.Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"), javax.crypto.spec.GCMParameterSpec(128, iv))
        String(c.doFinal(data), Charsets.UTF_8)
    }.getOrNull()
}

// ======================= نسخ احتياطي أسبوعي تلقائي (7.11) =======================

class AutoBackupWorker(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, params) {
    override suspend fun doWork(): androidx.work.ListenableWorker.Result {
        val c = applicationContext
        if (!AutoBackup.enabled(c)) return androidx.work.ListenableWorker.Result.success()
        MedStore.init(c)
        if (!AutoBackup.hasKey(c)) return androidx.work.ListenableWorker.Result.success()
        return if (AutoBackup.runNow(c)) androidx.work.ListenableWorker.Result.success() else androidx.work.ListenableWorker.Result.retry()
    }
}

object AutoBackup {
    private const val NAME = "auto_backup"
    private const val FILE = "Khafagy-auto-backup.json"
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("khafagy_autobackup", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = prefs(ctx).getBoolean("on", false)
    fun lastTime(ctx: Context) = prefs(ctx).getLong("last", 0L)

    fun hasKey(ctx: Context) = prefs(ctx).getString("key", null) != null

    /** بنحتفظ بالمفتاح المشتق (مش كلمة السر نفسها) في تخزين التطبيق الخاص عشان النسخة الأسبوعية تتشفّر في الخلفية. */
    fun setPassword(ctx: Context, password: String) {
        val salt = BackupCrypto.newSalt()
        val kdf = BackupCrypto.currentKdf()
        val key = BackupCrypto.deriveKey(password, salt, kdf)
        prefs(ctx).edit()
            .putString("key", Base64.encodeToString(key, Base64.NO_WRAP))
            .putString("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .putString("kdf", kdf)
            .apply()
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        if (on && !hasKey(ctx)) return
        prefs(ctx).edit().putBoolean("on", on).apply()
        val wm = androidx.work.WorkManager.getInstance(ctx.applicationContext)
        if (on) {
            val req = androidx.work.PeriodicWorkRequestBuilder<AutoBackupWorker>(7, java.util.concurrent.TimeUnit.DAYS).build()
            wm.enqueueUniquePeriodicWork(NAME, androidx.work.ExistingPeriodicWorkPolicy.KEEP, req)
            // أول نسخة فورًا
            wm.enqueue(androidx.work.OneTimeWorkRequestBuilder<AutoBackupWorker>().build())
        } else wm.cancelUniqueWork(NAME)
    }

    /** عند فتح التطبيق: نتأكد إن الجدولة شغالة لو مفعّلة */
    fun ensure(ctx: Context) { if (enabled(ctx)) setEnabledSchedule(ctx) }
    private fun setEnabledSchedule(ctx: Context) {
        val req = androidx.work.PeriodicWorkRequestBuilder<AutoBackupWorker>(7, java.util.concurrent.TimeUnit.DAYS).build()
        androidx.work.WorkManager.getInstance(ctx.applicationContext)
            .enqueueUniquePeriodicWork(NAME, androidx.work.ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** بيكتب النسخة في مجلد التنزيلات/Khafagy (أندرويد 10+) أو في تخزين التطبيق الخاص قبل كده. */
    fun runNow(ctx: Context): Boolean = runCatching {
        val p = prefs(ctx)
        val keyB64 = p.getString("key", null) ?: return@runCatching false   // مفيش كلمة سر = مفيش نسخة (مش بنكتب ملف غير مشفّر)
        val salt = Base64.decode(p.getString("salt", "")!!, Base64.NO_WRAP)
        val bytes = BackupCrypto.encrypt(
            Backup.buildJson(ctx),
            Base64.decode(keyB64, Base64.NO_WRAP), salt, p.getString("kdf", BackupCrypto.currentKdf())!!
        ).toByteArray(Charsets.UTF_8)
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val r = ctx.contentResolver
            val coll = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            runCatching {
                r.delete(coll, "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(FILE))
            }
            val v = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, FILE)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS + "/Khafagy")
            }
            val uri = r.insert(coll, v) ?: return@runCatching false
            r.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
        } else {
            val dir = java.io.File(ctx.filesDir, "auto_backup").apply { mkdirs() }
            java.io.File(dir, FILE).writeBytes(bytes)
        }
        prefs(ctx).edit().putLong("last", System.currentTimeMillis()).apply()
        true
    }.getOrDefault(false)
}

// ======================= تقارير الأعطال (7.9) =======================

object CrashReports {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("khafagy_crash", Context.MODE_PRIVATE)
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("on", false)
    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("on", on).apply()
        apply(ctx)
    }
    /** التجميع متوقف افتراضيًا، وبيشتغل بس لو المستخدم وافق */
    fun apply(ctx: Context) {
        runCatching { com.google.firebase.crashlytics.FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(enabled(ctx)) }
    }
}

// ======================= واجهة الإعدادات =======================

@Composable
private fun SwitchRow(title: String, hint: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    val k = LocalKhafagy.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = k.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            if (hint != null) Text(hint, color = k.muted, fontSize = 12.sp)
        }
        val sfxCtx = LocalContext.current
        Switch(
            checked = checked, onCheckedChange = { Sfx.toggle(sfxCtx); onChange(it) },
            colors = SwitchDefaults.colors(checkedTrackColor = k.gold, checkedThumbColor = k.onGold)
        )
    }
}

@Composable
private fun TextLink(text: String, color: Color? = null, onClick: () -> Unit) {
    val k = LocalKhafagy.current
    Text(text, color = color ?: k.gold, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.sfxClickable { onClick() })
}

@Composable
private fun KField(label: String, value: String, onChange: (String) -> Unit) {
    val k = LocalKhafagy.current
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = k.text, unfocusedTextColor = k.text,
            focusedBorderColor = k.gold, unfocusedBorderColor = k.line,
            focusedLabelColor = k.gold, unfocusedLabelColor = k.muted, cursorColor = k.gold
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
fun ExtrasSettings(section: String) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    val danger = Color(0xFFD64545)

    val bioAvailable = remember { AppLock.bioAvailable(ctx) }
    var senior by remember { mutableStateOf(SeniorStore.on) }
    var showSetPin by remember { mutableStateOf(false) }
    var showDisablePin by remember { mutableStateOf(false) }
    var showEmergency by remember { mutableStateOf(false) }
    var emShown by remember { mutableStateOf(EmergencyStore.shown(ctx)) }
    var showPrivacy by remember { mutableStateOf(false) }
    var showConsents by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<Int?>(null) }
    var confirmRestore by remember { mutableStateOf<Uri?>(null) }
    var showBkPw by remember { mutableStateOf(false) }
    var pwFor by remember { mutableStateOf<Uri?>(null) }
    var restoredCount by remember { mutableStateOf(0) }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            val okExport = Backup.export(ctx, uri)
            if (okExport) Sfx.saved(ctx) else Sfx.error(ctx)
            msg = if (okExport) R.string.x_bk_done else R.string.x_bk_fail
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) confirmRestore = uri
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {

        if (section == "display") KCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                SwitchRow(stringResource(R.string.x_senior), stringResource(R.string.x_senior_hint), senior) {
                    senior = it; SeniorStore.set(ctx, it)
                }
                SwitchRow(stringResource(R.string.x_sfx), stringResource(R.string.x_sfx_hint), Sfx.enabled) {
                    Sfx.set(ctx, it); if (it) Sfx.confirm(ctx)
                }
                var celeb by remember { mutableStateOf(Celebrate.enabled(ctx)) }
                SwitchRow(stringResource(R.string.celebrate_title), stringResource(R.string.celebrate_hint), celeb) {
                    celeb = it; Celebrate.set(ctx, it)
                }
            }
        }

        if (section == "security") KCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                SwitchRow(stringResource(R.string.x_lock), stringResource(R.string.x_lock_hint), AppLock.enabled) {
                    if (it) showSetPin = true else showDisablePin = true
                }
                if (AppLock.enabled && bioAvailable) {
                    SwitchRow(stringResource(R.string.x_bio), stringResource(R.string.x_bio_hint), AppLock.useBio) {
                        AppLock.setBio(ctx, it)
                    }
                }
            }
        }

        // ---- بطاقة الطوارئ ----
        if (section == "emergency") KCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.x_em_title), color = k.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(stringResource(R.string.x_em_hint), color = k.muted, fontSize = 13.sp)
                TextLink(stringResource(R.string.x_em_edit)) { showEmergency = true }
                SwitchRow(stringResource(R.string.x_em_show), stringResource(R.string.x_em_show_hint), emShown) {
                    emShown = it; EmergencyStore.setShown(ctx, it)
                }
            }
        }

        // ---- نسخ احتياطي ----
        if (section == "backup") KCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.x_bk_title), color = k.text, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(stringResource(R.string.x_bk_hint), color = k.muted, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    TextLink(stringResource(R.string.x_bk_export)) { exporter.launch("khafagy-backup.json") }
                    TextLink(stringResource(R.string.x_bk_import)) { importer.launch(arrayOf("application/json", "application/octet-stream", "text/plain", "*/*")) }
                }
                msg?.let { Text(stringResource(it, restoredCount), color = k.gold, fontSize = 13.sp) }

                var auto by remember { mutableStateOf(AutoBackup.enabled(ctx)) }
                SwitchRow(stringResource(R.string.ab_title), stringResource(R.string.ab_hint), auto) {
                    if (it) showBkPw = true else { auto = false; AutoBackup.setEnabled(ctx, false) }
                }
                if (showBkPw) {
                    BackupPasswordDialog(confirmTwice = true, onCancel = { showBkPw = false }) { pw ->
                        showBkPw = false
                        AutoBackup.setPassword(ctx, pw)
                        AutoBackup.setEnabled(ctx, true)
                        auto = true
                    }
                }
                if (auto && AutoBackup.lastTime(ctx) > 0L) {
                    Text(
                        stringResource(R.string.ab_last, java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(AutoBackup.lastTime(ctx))),
                        color = k.muted, fontSize = 12.sp
                    )
                }
            }
        }

        // ---- الخصوصية ----
        if (section == "security") KCard {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                var crash by remember { mutableStateOf(CrashReports.enabled(ctx)) }
                SwitchRow(stringResource(R.string.cr_title), stringResource(R.string.cr_hint), crash) { crash = it; CrashReports.setEnabled(ctx, it) }
                TextLink(stringResource(R.string.x_privacy)) { showPrivacy = true }
                TextLink(stringResource(R.string.cs_log_link)) { showConsents = true }
            }
        }
    }

    if (showSetPin) PinSetupDialog(
        onDone = { pin -> AppLock.setPin(ctx, pin); showSetPin = false },
        onCancel = { showSetPin = false }
    )

    if (showDisablePin) {
        var err by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showDisablePin = false },
            containerColor = k.surface,
            confirmButton = {},
            dismissButton = { KTextButton(onClick = { showDisablePin = false }) { Text(stringResource(R.string.auth_cancel), color = k.text) } },
            text = {
                PinPad(stringResource(R.string.x_lock_enter_to_off), err) { pin ->
                    if (AppLock.check(ctx, pin)) { AppLock.clear(ctx); showDisablePin = false }
                    else { err = ctx.getString(R.string.x_lock_wrong); Sfx.error(ctx) }
                }
            }
        )
    }

    if (showEmergency) EmergencyDialog(onClose = { showEmergency = false; EmergencyStore.refresh(ctx) })

    confirmRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            containerColor = k.surface,
            title = { Text(stringResource(R.string.x_bk_import), color = k.text, fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.x_bk_confirm), color = k.text) },
            confirmButton = {
                KTextButton(onClick = {
                    val n = Backup.restore(ctx, uri)
                    confirmRestore = null
                    if (n == -2) {
                        pwFor = uri
                    } else {
                        restoredCount = n
                        if (n >= 0) Sfx.success(ctx) else Sfx.error(ctx)
                        msg = if (n >= 0) R.string.x_bk_restored else R.string.x_bk_bad
                    }
                }) { Text(stringResource(R.string.x_bk_import), color = danger, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { KTextButton(onClick = { confirmRestore = null }) { Text(stringResource(R.string.auth_cancel), color = k.text) } }
        )
    }

    pwFor?.let { uri ->
        BackupPasswordDialog(confirmTwice = false, onCancel = { pwFor = null }) { pw ->
            val n = Backup.restore(ctx, uri, pw)
            restoredCount = n
            if (n >= 0) { Sfx.success(ctx); pwFor = null } else Sfx.error(ctx)
            msg = when { n >= 0 -> R.string.x_bk_restored; n == -3 -> R.string.x_bk_badpw; else -> R.string.x_bk_bad }
            if (n != -3) pwFor = null
        }
    }

    if (showConsents) ConsentCenterDialog { showConsents = false }

    if (showPrivacy) {
        AlertDialog(
            onDismissRequest = { showPrivacy = false },
            containerColor = k.surface,
            title = { Text(stringResource(R.string.x_privacy), color = k.text, fontWeight = FontWeight.Bold) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.x_privacy_text), color = k.text, fontSize = 14.sp, lineHeight = 22.sp)
                }
            },
            confirmButton = { KTextButton(onClick = { showPrivacy = false }) { Text(stringResource(R.string.x_close), color = k.gold, fontWeight = FontWeight.Bold) } }
        )
    }
}

@Composable
private fun BackupPasswordDialog(confirmTwice: Boolean, onCancel: () -> Unit, onOk: (String) -> Unit) {
    val k = LocalKhafagy.current
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<Int?>(null) }
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = k.surface,
        title = { Text(stringResource(R.string.bk_pw_title), color = k.text, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(if (confirmTwice) R.string.bk_pw_hint else R.string.x_bk_needpw), color = k.muted, fontSize = 13.sp)
                OutlinedTextField(
                    value = pw, onValueChange = { pw = it; err = null }, singleLine = true,
                    label = { Text(stringResource(R.string.bk_pw_field)) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (confirmTwice) OutlinedTextField(
                    value = pw2, onValueChange = { pw2 = it; err = null }, singleLine = true,
                    label = { Text(stringResource(R.string.bk_pw_again)) },
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                err?.let { Text(stringResource(it), color = k.gold, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            KTextButton(onClick = {
                when {
                    pw.length < 6 -> err = R.string.bk_pw_short
                    confirmTwice && pw != pw2 -> err = R.string.bk_pw_mismatch
                    else -> onOk(pw)
                }
            }) { Text(stringResource(R.string.sx_save), color = k.gold, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { KTextButton(onClick = onCancel) { Text(stringResource(R.string.auth_cancel), color = k.text) } }
    )
}

@Composable
private fun PinSetupDialog(onDone: (String) -> Unit, onCancel: () -> Unit) {
    val k = LocalKhafagy.current
    var first by remember { mutableStateOf<String?>(null) }
    var err by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = k.surface,
        confirmButton = {},
        dismissButton = { KTextButton(onClick = onCancel) { Text(stringResource(R.string.auth_cancel), color = k.text) } },
        text = {
            PinPad(
                stringResource(if (first == null) R.string.x_lock_new else R.string.x_lock_repeat), err
            ) { pin ->
                val f = first
                if (f == null) { first = pin; err = null }
                else if (f == pin) onDone(pin)
                else { first = null; err = ctx.getString(R.string.x_lock_mismatch) }
            }
        }
    )
}

@Composable
private fun EmergencyDialog(onClose: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(EmergencyStore.get(ctx, "name")) }
    var blood by remember { mutableStateOf(EmergencyStore.get(ctx, "blood")) }
    var allergies by remember { mutableStateOf(EmergencyStore.get(ctx, "allergies")) }
    var conditions by remember { mutableStateOf(EmergencyStore.get(ctx, "conditions")) }
    var cname by remember { mutableStateOf(EmergencyStore.get(ctx, "cname")) }
    var cphone by remember { mutableStateOf(EmergencyStore.get(ctx, "cphone")) }

    AlertDialog(
        onDismissRequest = onClose,
        containerColor = k.surface,
        title = { Text(stringResource(R.string.x_em_title), color = k.text, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                KField(stringResource(R.string.x_em_f_name), name) { name = it }
                KField(stringResource(R.string.x_em_f_blood), blood) { blood = it }
                KField(stringResource(R.string.x_em_f_allergy), allergies) { allergies = it }
                KField(stringResource(R.string.x_em_f_cond), conditions) { conditions = it }
                KField(stringResource(R.string.x_em_f_cname), cname) { cname = it }
                KField(stringResource(R.string.x_em_f_cphone), cphone) { cphone = it }
                Spacer(Modifier.height(4.dp))
            }
        },
        confirmButton = {
            KTextButton(onClick = {
                EmergencyStore.put(ctx, "name", name); EmergencyStore.put(ctx, "blood", blood)
                EmergencyStore.put(ctx, "allergies", allergies); EmergencyStore.put(ctx, "conditions", conditions)
                EmergencyStore.put(ctx, "cname", cname); EmergencyStore.put(ctx, "cphone", cphone)
                Sfx.saved(ctx)
                onClose()
            }) { Text(stringResource(R.string.x_save), color = k.gold, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { KTextButton(onClick = onClose) { Text(stringResource(R.string.auth_cancel), color = k.text) } }
    )
}
