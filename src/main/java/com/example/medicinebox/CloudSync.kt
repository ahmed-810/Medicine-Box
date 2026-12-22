package com.example.medicinebox

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.Blob
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/**
 * مزامنة الأدوية وصورها وسجل الجرعات مع Firestore، عشان تترجع على أي موبايل جديد.
 * كل حاجة تحت users/{uid}/ (sync/meds، photos/{id}، history/{id}) وقواعد Firestore
 * بتسمح لصاحب الحساب بس (شوف firestore.rules). المزامنة مش بتشتغل غير بعد موافقة المستخدم.
 *
 * القاعدة: النسخة الأحدث بتكسب. لو الموبايل ده أول مرة يتصل بالحساب وعليه أدوية والسحابة
 * فيها أدوية مختلفة، بنسأل المستخدم يختار.
 */
object CloudSync {

    enum class Status { OFF, SYNCING, OK, ERROR }

    class Conflict(val json: String, val updatedAt: Long)

    var status by mutableStateOf(Status.OFF)
        private set
    var lastSyncMs by mutableStateOf(0L)
        private set
    var enabled by mutableStateOf(false)
        private set
    var consentNeeded by mutableStateOf(false)
        private set
    var conflict by mutableStateOf<Conflict?>(null)
        private set

    private const val PREFS = "khafagy_sync"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pushJob: Job? = null
    private val historyKnown = HashMap<String, Boolean>()

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun db() = FirebaseFirestore.getInstance()
    private fun uid(c: Context): String? =
        if (!AuthRepo.available(c)) null
        else runCatching { FirebaseAuth.getInstance().currentUser?.uid }.getOrNull()

    // ---------------- التحكم ----------------

    /** بيتنادى لما المستخدم يكون داخل (عند فتح التطبيق أو بعد الدخول) */
    fun start(ctx: Context) {
        val c = ctx.applicationContext
        val u = uid(c) ?: return
        when (p(c).getString("consent_$u", null)) {
            "yes" -> { enabled = true; scope.launch { sync(c, u) } }
            "no" -> { enabled = false; status = Status.OFF }
            else -> consentNeeded = true
        }
    }

    fun onSignedOut() {
        pushJob?.cancel()
        enabled = false
        consentNeeded = false
        conflict = null
        status = Status.OFF
        synchronized(historyKnown) { historyKnown.clear() }
    }

    fun setConsent(ctx: Context, yes: Boolean) {
        val c = ctx.applicationContext
        val u = uid(c) ?: return
        p(c).edit().putString("consent_$u", if (yes) "yes" else "no").apply()
        ConsentLog.record(c, ConsentLog.SYNC, yes)
        consentNeeded = false
        enabled = yes
        if (yes) scope.launch { sync(c, u) } else status = Status.OFF
    }

    fun syncNow(ctx: Context) {
        val c = ctx.applicationContext
        val u = uid(c) ?: return
        if (enabled) scope.launch { sync(c, u) }
    }

    /** المستخدم اختار في حوار التعارض */
    fun resolveConflict(ctx: Context, useCloud: Boolean) {
        val c = ctx.applicationContext
        val u = uid(c) ?: return
        val cf = conflict ?: return
        conflict = null
        scope.launch {
            try {
                status = Status.SYNCING
                if (useCloud) restore(c, u, cf.json, cf.updatedAt) else push(c, u)
                syncHistory(c, u)
                done()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { status = Status.ERROR }
        }
    }

    // ---------------- الأدوية ----------------

    /** أي تعديل محلي في الأدوية بيعدّي من هنا */
    fun markDirty(ctx: Context) {
        val c = ctx.applicationContext
        val u = uid(c) ?: return
        p(c).edit().putBoolean("dirty_$u", true).apply()
        if (!enabled) return
        pushJob?.cancel()
        pushJob = scope.launch {
            delay(2500)
            try {
                status = Status.SYNCING
                push(c, u)
                done()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { status = Status.ERROR }
        }
    }

    fun onDeleted(id: Long) {
        // صورة الدواء المحذوف تتمسح من السحابة (بأفضل جهد)
        val c = appContext ?: return
        val u = uid(c) ?: return
        if (!enabled) return
        scope.launch { runCatching { db().document("users/$u/photos/$id").delete().await() } }
    }

    @Volatile private var appContext: Context? = null
    fun init(ctx: Context) { appContext = ctx.applicationContext }

    private fun done() { lastSyncMs = System.currentTimeMillis(); status = Status.OK }

    private fun markSynced(c: Context, u: String, at: Long) {
        p(c).edit().putLong("ls_$u", at).putBoolean("dirty_$u", false).apply()
    }

    private suspend fun sync(c: Context, u: String) {
        try {
            status = Status.SYNCING
            val doc = db().document("users/$u/sync/meds").get().await()
            val ls = p(c).getLong("ls_$u", 0L)
            val dirty = p(c).getBoolean("dirty_$u", false)
            val localJson = MedStore.toJson()

            if (!doc.exists()) {
                if (MedStore.items.isNotEmpty()) push(c, u) else markSynced(c, u, System.currentTimeMillis())
            } else {
                val cloudJson = doc.getString("json") ?: "[]"
                val cu = doc.getLong("updatedAt") ?: 0L
                when {
                    cloudJson == localJson -> markSynced(c, u, cu)
                    // أول اتصال للموبايل ده بالحساب وعليه أدوية والسحابة فيها غيرها: نسأل المستخدم
                    ls == 0L && MedStore.items.isNotEmpty() -> conflict = Conflict(cloudJson, cu)
                    ls == 0L -> restore(c, u, cloudJson, cu)
                    cu > ls && !dirty -> restore(c, u, cloudJson, cu)
                    else -> push(c, u)
                }
            }
            if (conflict == null) syncHistory(c, u)
            done()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            status = Status.ERROR
        }
    }

    private suspend fun push(c: Context, u: String) {
        val now = System.currentTimeMillis()
        db().document("users/$u/sync/meds")
            .set(mapOf("json" to MedStore.toJson(), "updatedAt" to now)).await()

        for (m in MedStore.items.toList()) {
            if (m.photoRev <= 0) continue
            val key = "photoUp_${u}_${m.id}"
            if (p(c).getLong(key, -1L) == m.photoRev) continue
            val bytes = MedImages.syncBytes(c, m.id) ?: continue
            if (bytes.size > 900_000) continue   // حد المستند في Firestore حوالي 1MB
            db().document("users/$u/photos/${m.id}")
                .set(mapOf("rev" to m.photoRev, "data" to Blob.fromBytes(bytes))).await()
            p(c).edit().putLong(key, m.photoRev).apply()
        }
        markSynced(c, u, now)
    }

    private suspend fun restore(c: Context, u: String, json: String, cu: Long) {
        val list = MedStore.parse(json)

        // الصور الأول، عشان تكون جاهزة وقت ما القائمة تظهر
        for (m in list) {
            if (m.photoRev <= 0 || MedImages.exists(c, m.id)) continue
            val d = db().document("users/$u/photos/${m.id}").get().await()
            val bytes = d.getBlob("data")?.toBytes() ?: continue
            MedImages.saveBytes(c, m.id, bytes)
            p(c).edit().putLong("photoUp_${u}_${m.id}", m.photoRev).apply()
        }

        withContext(Dispatchers.Main) { MedStore.replaceAll(c, list) }
        markSynced(c, u, cu)
    }

    // ---------------- السجل ----------------

    private fun hid(h: HistoryItem) = "${h.date}_${h.time.replace(":", "")}_${h.dose}"

    private suspend fun syncHistory(c: Context, u: String) {
        val snap = db().collection("users/$u/history")
            .orderBy("date", Query.Direction.DESCENDING).limit(1500).get().await()

        val list = snap.documents.mapNotNull { d ->
            val dose = d.getLong("dose")?.toInt() ?: return@mapNotNull null
            val date = d.getString("date") ?: return@mapNotNull null
            HistoryItem(dose, d.getBoolean("taken") ?: false, date, d.getString("time") ?: "")
        }
        synchronized(historyKnown) { list.forEach { historyKnown[hid(it)] = it.taken } }
        BoxRepository.setCloudHistory(list)

        pushHistoryNow(c, u, BoxRepository.state.value.history)
    }

    /** بيتنادى لما الصندوق يبعت سجله */
    fun pushHistory(ctx: Context, items: List<HistoryItem>) {
        val c = ctx.applicationContext
        val u = uid(c) ?: return
        if (!enabled) return
        scope.launch { runCatching { pushHistoryNow(c, u, items) } }
    }

    private suspend fun pushHistoryNow(c: Context, u: String, items: List<HistoryItem>) {
        val fresh = synchronized(historyKnown) { items.filter { historyKnown[hid(it)] != it.taken } }
        for (chunk in fresh.chunked(400)) {
            val batch = db().batch()
            chunk.forEach {
                batch.set(
                    db().document("users/$u/history/${hid(it)}"),
                    mapOf("dose" to it.dose, "taken" to it.taken, "date" to it.date, "time" to it.time)
                )
            }
            batch.commit().await()
            synchronized(historyKnown) { chunk.forEach { historyKnown[hid(it)] = it.taken } }
        }
    }

    // ---------------- مسح بيانات السحابة (عند حذف الحساب) ----------------

    suspend fun wipe(ctx: Context) {
        val c = ctx.applicationContext
        val u = uid(c) ?: return
        pushJob?.cancel()
        // مقدّم الرعاية: نمسح الدعوات اللي عملناها، ونفك ارتباطنا كمتابِع بأي مريض
        runCatching {
            val d = db()
            d.collection("users/$u/myInvites").get().await().documents.forEach { runCatching { d.document("invites/${it.id}").delete().await() } }
            d.collection("users/$u/patients").get().await().documents.forEach {
                runCatching { d.document("users/${it.id}/caregivers/$u").delete().await() }
            }
        }
        CaregiverWatcher.cancel(c)
        for (col in listOf("sync", "photos", "history", "caregivers", "myInvites", "patients")) {
            while (true) {
                val snap = db().collection("users/$u/$col").limit(400).get().await()
                if (snap.isEmpty) break
                val batch = db().batch()
                snap.documents.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
        }
        val ed = p(c).edit()
        p(c).all.keys.filter { it.endsWith("_$u") || it.contains("_${u}_") }.forEach { ed.remove(it) }
        ed.apply()
        enabled = false
        status = Status.OFF
    }
}
