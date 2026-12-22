package com.example.medicinebox

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

/**
 * مقدّم الرعاية (5.4 و5.5 و5.6): المريض بيعمل كود دعوة، مقدّم الرعاية بحسابه الخاص بيدخل الكود
 * وبيشوف الأدوية والسجل (قراءة فقط) وبيوصله تنبيه لو جرعة فاتت.
 * الصلاحيات متنفّذة في قواعد Firestore (firestore.rules) مش في التطبيق بس.
 */
object CaregiverRepo {

    class CgInfo(val uid: String, val email: String)
    class PatientInfo(val uid: String, val label: String)
    class PatientData(val meds: List<Medicine>, val history: List<HistoryItem>)

    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"   // من غير حروف متشابهة
    const val INVITE_HOURS = 24

    private fun db() = FirebaseFirestore.getInstance()
    private fun me() = FirebaseAuth.getInstance().currentUser

    fun normalize(code: String) = code.uppercase().filter { it in ALPHABET }

    fun pretty(code: String) = if (code.length == 8) code.substring(0, 4) + "-" + code.substring(4) else code

    // ---------- جهة المريض ----------

    suspend fun createInvite(): String {
        val u = me() ?: error("no user")
        val rnd = java.security.SecureRandom()
        val code = (1..8).map { ALPHABET[rnd.nextInt(ALPHABET.length)] }.joinToString("")
        val now = System.currentTimeMillis()
        db().document("invites/$code").set(
            mapOf(
                "patientUid" to u.uid,
                "patientLabel" to (u.email ?: ""),
                "createdAt" to now,
                "expiresAt" to now + INVITE_HOURS * 3_600_000L
            )
        ).await()
        // بنسجّل الكود عندنا عشان يتمسح مع حذف الحساب
        db().document("users/${u.uid}/myInvites/$code").set(mapOf("createdAt" to now)).await()
        return code
    }

    suspend fun listCaregivers(): List<CgInfo> {
        val u = me() ?: return emptyList()
        return db().collection("users/${u.uid}/caregivers").get().await().documents
            .map { CgInfo(it.id, it.getString("email") ?: "") }
    }

    suspend fun revoke(cgUid: String) {
        val u = me() ?: return
        db().document("users/${u.uid}/caregivers/$cgUid").delete().await()
    }

    // ---------- جهة مقدّم الرعاية ----------

    suspend fun listPatients(): List<PatientInfo> {
        val u = me() ?: return emptyList()
        return db().collection("users/${u.uid}/patients").get().await().documents
            .map { PatientInfo(it.id, it.getString("label") ?: "") }
    }

    /** بيرجع null لو نجح، أو رقم رسالة الخطأ */
    suspend fun accept(ctx: Context, raw: String): Int? {
        val u = me() ?: return R.string.auth_err_generic
        val code = normalize(raw)
        if (code.length != 8) return R.string.cg_err_code
        return try {
            val inv = db().document("invites/$code").get().await()
            if (!inv.exists() || (inv.getLong("expiresAt") ?: 0L) < System.currentTimeMillis()) {
                return R.string.cg_err_code
            }
            val patient = inv.getString("patientUid") ?: return R.string.cg_err_code
            if (patient == u.uid) return R.string.cg_err_self

            db().document("users/$patient/caregivers/${u.uid}")
                .set(mapOf("code" to code, "email" to (u.email ?: ""), "since" to System.currentTimeMillis())).await()
            db().document("users/${u.uid}/patients/$patient")
                .set(mapOf("label" to (inv.getString("patientLabel") ?: ""), "since" to System.currentTimeMillis())).await()
            runCatching { db().document("invites/$code").delete().await() }   // الكود لمرة واحدة

            CaregiverWatcher.schedule(ctx)
            null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            when (e.code) {
                FirebaseFirestoreException.Code.UNAVAILABLE -> R.string.auth_err_network
                FirebaseFirestoreException.Code.PERMISSION_DENIED -> R.string.cg_err_denied
                else -> R.string.auth_err_generic
            }
        } catch (e: Exception) {
            R.string.auth_err_generic
        }
    }

    suspend fun removePatient(ctx: Context, patientUid: String) {
        val u = me() ?: return
        runCatching { db().document("users/$patientUid/caregivers/${u.uid}").delete().await() }
        db().document("users/${u.uid}/patients/$patientUid").delete().await()
        if (listPatients().isEmpty()) CaregiverWatcher.cancel(ctx)
    }

    suspend fun recentHistory(patientUid: String, limit: Long): List<HistoryItem> =
        db().collection("users/$patientUid/history")
            .orderBy("date", Query.Direction.DESCENDING).limit(limit).get().await().documents
            .mapNotNull { d ->
                val dose = d.getLong("dose")?.toInt() ?: return@mapNotNull null
                val date = d.getString("date") ?: return@mapNotNull null
                HistoryItem(dose, d.getBoolean("taken") ?: false, date, d.getString("time") ?: "")
            }

    suspend fun loadPatient(patientUid: String): PatientData {
        val meds = db().document("users/$patientUid/sync/meds").get().await()
            .getString("json")?.let { MedStore.parse(it) } ?: emptyList()
        return PatientData(meds, recentHistory(patientUid, 200))
    }
}

/** شغل خلفي كل 15 دقيقة (أقل مدة بيسمح بيها أندرويد) بيدوّر على جرعات فاتت عند المرضى المتابَعين */
class CaregiverWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    private companion object { const val ESCALATE_AFTER_MS = 60L * 60L * 1000L }

    override suspend fun doWork(): Result {
        val c = applicationContext
        if (!AuthRepo.available(c) || FirebaseAuth.getInstance().currentUser == null) return Result.success()

        return try {
            Notifier.createChannels(c)
            val prefs = c.getSharedPreferences("khafagy_cg", Context.MODE_PRIVATE)
            val firstRun = !prefs.contains("seen")
            val seen = (prefs.getStringSet("seen", emptySet()) ?: emptySet()).toMutableSet()
            val since = dayString(-1)

            // التصعيد: أول تنبيه لما الجرعة تفوت، ولو فاتت أكتر من ساعة ولسه (ما اتاخدتش) تنبيه تاني أشد مرة واحدة
            val now = System.currentTimeMillis()
            val firstAt = (prefs.getStringSet("esc1", emptySet()) ?: emptySet())
                .mapNotNull { e -> e.substringAfterLast('=').toLongOrNull()?.let { e.substringBeforeLast('=') to it } }
                .toMap().toMutableMap()
            val done2 = (prefs.getStringSet("esc2", emptySet()) ?: emptySet()).toMutableSet()

            for (p in CaregiverRepo.listPatients()) {
                val hist = runCatching { CaregiverRepo.recentHistory(p.uid, 30) }.getOrNull() ?: continue
                for (h in hist) {
                    if (h.taken) continue
                    val key = "${p.uid}|${h.date}|${h.time}|${h.dose}"
                    val label = p.label.ifBlank { "—" }
                    if (seen.add(key) && !firstRun && h.date >= since) {
                        firstAt[key] = now
                        Notifier.notifyAlert(
                            c, key.hashCode(),
                            c.tr(R.string.cg_notif_title),
                            c.tr(R.string.cg_notif_text, label, h.dose, h.time),
                            Notifier.CHANNEL_CAREGIVER
                        )
                    } else {
                        val t1 = firstAt[key]
                        if (t1 != null && key !in done2 && now - t1 >= ESCALATE_AFTER_MS && h.date >= since) {
                            done2.add(key)
                            Notifier.notifyAlert(
                                c, key.hashCode() + 1,
                                c.tr(R.string.cg_esc_title),
                                c.tr(R.string.cg_esc_text, label, h.dose, h.time),
                                Notifier.CHANNEL_CAREGIVER
                            )
                        }
                    }
                }
            }
            prefs.edit()
                .putStringSet("seen", seen.toList().takeLast(300).toSet())
                .putStringSet("esc1", firstAt.entries.sortedBy { it.value }.takeLast(200).map { "${it.key}=${it.value}" }.toSet())
                .putStringSet("esc2", done2.toList().takeLast(200).toSet())
                .apply()
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }

    private fun dayString(offset: Int): String {
        val cal = java.util.Calendar.getInstance()
        cal.add(java.util.Calendar.DAY_OF_YEAR, offset)
        return String.format(
            java.util.Locale.US, "%04d-%02d-%02d",
            cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH) + 1, cal.get(java.util.Calendar.DAY_OF_MONTH)
        )
    }
}

object CaregiverWatcher {
    private const val NAME = "cg_watch"
    private const val PREFS = "khafagy_cg"

    fun schedule(ctx: Context) {
        val c = ctx.applicationContext
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("is_cg", true).apply()
        val req = PeriodicWorkRequestBuilder<CaregiverWorker>(15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun cancel(ctx: Context) {
        val c = ctx.applicationContext
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("is_cg", false).remove("seen").apply()
        WorkManager.getInstance(c).cancelUniqueWork(NAME)
    }

    /** عند فتح التطبيق: لو الحساب بيتابع حد، نتأكد إن الشغل الخلفي متجدول */
    fun ensure(ctx: Context) {
        val c = ctx.applicationContext
        if (c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("is_cg", false)) schedule(c)
    }
}

object CaregiverUi {
    var viewing by mutableStateOf<CaregiverRepo.PatientInfo?>(null)
}

// ======================= الواجهة =======================

@Composable
fun CaregiverCard() {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val danger = Color(0xFFD64545)

    var invite by remember { mutableStateOf<String?>(null) }
    var cgs by remember { mutableStateOf<List<CaregiverRepo.CgInfo>>(emptyList()) }
    var patients by remember { mutableStateOf<List<CaregiverRepo.PatientInfo>>(emptyList()) }
    var msg by remember { mutableStateOf<Int?>(null) }
    var showEnter by remember { mutableStateOf(false) }
    var codeInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun reload() {
        scope.launch {
            runCatching {
                cgs = CaregiverRepo.listCaregivers()
                patients = CaregiverRepo.listPatients()
            }
        }
    }

    LaunchedEffect(AuthRepo.signedIn) { if (AuthRepo.signedIn) reload() }

    val ctxCg = androidx.compose.ui.platform.LocalContext.current
    var askCgConsent by remember { mutableStateOf(false) }
    fun makeInvite() {
        busy = true; msg = null
        scope.launch {
            try { invite = CaregiverRepo.createInvite(); reload() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { msg = R.string.cg_err_denied }
            busy = false
        }
    }

    KCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.cg_title), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = k.text)

            // ----- أنا المريض -----
            Text(stringResource(R.string.cg_patient_hint), color = k.muted, fontSize = 13.sp)
            Text(
                stringResource(R.string.cg_create_invite),
                color = k.gold, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                modifier = Modifier.sfxClickable(enabled = !busy) {
                    if (!CloudSync.enabled) { msg = R.string.cg_need_sync; return@sfxClickable }
                    if (!ConsentLog.granted(ctxCg, ConsentLog.CAREGIVER)) { askCgConsent = true; return@sfxClickable }
                    makeInvite()
                }
            )
            if (askCgConsent) CaregiverConsent { yes -> askCgConsent = false; if (yes) makeInvite() }
            invite?.let { code ->
                Column(
                    Modifier.fillMaxWidth().background(k.surface2, androidx.compose.foundation.shape.RoundedCornerShape(14.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(CaregiverRepo.pretty(code), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = k.gold)
                    Text(stringResource(R.string.cg_code_hint), color = k.muted, fontSize = 12.sp)
                    Text(
                        stringResource(R.string.cg_share),
                        color = k.text, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                        modifier = Modifier.sfxClickable {
                            val i = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, ctx.getString(R.string.cg_share_text, CaregiverRepo.pretty(code)))
                            }
                            ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    )
                }
            }
            cgs.forEach { cg ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(cg.email.ifBlank { "—" }, color = k.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Text(
                        stringResource(R.string.cg_revoke), color = danger, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                        modifier = Modifier.sfxClickable { scope.launch { runCatching { CaregiverRepo.revoke(cg.uid) }; reload() } }
                    )
                }
            }

            androidx.compose.material3.HorizontalDivider(color = k.line)

            // ----- أنا مقدّم الرعاية -----
            Text(stringResource(R.string.cg_follow_hint), color = k.muted, fontSize = 13.sp)
            patients.forEach { p ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(p.label.ifBlank { "—" }, color = k.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            stringResource(R.string.cg_follow), color = k.gold, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                            modifier = Modifier.sfxClickable { CaregiverUi.viewing = p }
                        )
                        Text(
                            stringResource(R.string.cg_remove), color = danger, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                            modifier = Modifier.sfxClickable { scope.launch { runCatching { CaregiverRepo.removePatient(ctx, p.uid) }; reload() } }
                        )
                    }
                }
            }
            Text(
                stringResource(R.string.cg_add_patient),
                color = k.gold, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                modifier = Modifier.sfxClickable { codeInput = ""; msg = null; showEnter = true }
            )

            msg?.let { Text(stringResource(it), color = k.gold, fontSize = 13.sp) }
        }
    }

    if (showEnter) {
        AlertDialog(
            onDismissRequest = { if (!busy) showEnter = false },
            containerColor = k.surface,
            title = { Text(stringResource(R.string.cg_add_patient), color = k.text, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = codeInput,
                    onValueChange = { codeInput = it.take(12) },
                    label = { Text(stringResource(R.string.cg_code_label)) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = k.text, unfocusedTextColor = k.text,
                        focusedBorderColor = k.gold, unfocusedBorderColor = k.line,
                        focusedLabelColor = k.gold, unfocusedLabelColor = k.muted, cursorColor = k.gold
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                KTextButton(enabled = !busy && codeInput.isNotBlank(), onClick = {
                    busy = true
                    scope.launch {
                        val r = CaregiverRepo.accept(ctx, codeInput)
                        busy = false
                        if (r == null) { Sfx.success(ctx); showEnter = false; msg = R.string.cg_added; reload() } else { Sfx.error(ctx); msg = r }
                    }
                }) { Text(stringResource(R.string.cg_confirm), color = k.gold, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                KTextButton(enabled = !busy, onClick = { showEnter = false }) {
                    Text(stringResource(R.string.auth_cancel), color = k.text)
                }
            }
        )
    }
}

/** شاشة متابعة مريض (قراءة فقط) */
@Composable
fun PatientViewScreen(p: CaregiverRepo.PatientInfo, onClose: () -> Unit) {
    val k = LocalKhafagy.current
    val danger = Color(0xFFD64545)
    val stag = remember { StaggerState() }
    BackHandler { onClose() }

    var data by remember { mutableStateOf<CaregiverRepo.PatientData?>(null) }
    var failed by remember { mutableStateOf(false) }

    LaunchedEffect(p.uid) {
        try { data = CaregiverRepo.loadPatient(p.uid) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { failed = true }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(k.bg)
            .pointerInput(Unit) { detectTapGestures { } }
            .smoothEnter()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    stringResource(R.string.cg_back), color = k.gold, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                    modifier = Modifier.sfxClickable { onClose() }
                )
                Column {
                    Text(stringResource(R.string.cg_view_title, p.label.ifBlank { "—" }), color = k.text, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text(stringResource(R.string.cg_view_readonly), color = k.muted, fontSize = 12.sp)
                }
            }

            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val d = data
                when {
                    failed -> item { KCard { Text(stringResource(R.string.cg_view_error), color = k.text, modifier = Modifier.padding(16.dp)) } }
                    d == null -> items(3) { SkeletonCard(3) }
                    d.meds.isEmpty() && d.history.isEmpty() ->
                        item { KCard { Text(stringResource(R.string.cg_view_empty), color = k.muted, modifier = Modifier.padding(16.dp)) } }
                    else -> {
                        if (d.meds.isNotEmpty()) {
                            item { Text(stringResource(R.string.cg_view_meds), color = k.text, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                            items(d.meds.size) { i ->
                                val m = d.meds[i]
                                Staggered(i.coerceAtMost(6), stag) {
                                    KCard {
                                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Text("${m.name} ${m.dose}".trim(), color = k.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                            val extra = buildList {
                                                if (m.slot >= 0) add(stringResource(R.string.cg_med_slot, m.slot + 1))
                                                add(stringResource(R.string.cg_med_left, m.pillsLeft))
                                            }.joinToString("  •  ")
                                            Text(extra, color = k.muted, fontSize = 13.sp)
                                        }
                                    }
                                }
                            }
                        }
                        if (d.history.isNotEmpty()) {
                            item { Text(stringResource(R.string.cg_view_history), color = k.text, fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                            val shown = d.history.take(60)
                            items(shown.size) { i ->
                                val h = shown[i]
                                KCard {
                                    Row(
                                        Modifier.fillMaxWidth().padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("${h.date}  ${h.time}  •  " + stringResource(R.string.cg_dose_n, h.dose), color = k.text, fontSize = 14.sp)
                                        Text(
                                            stringResource(if (h.taken) R.string.cg_taken else R.string.cg_missed),
                                            color = if (h.taken) k.text else danger, fontWeight = FontWeight.Bold, fontSize = 14.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
