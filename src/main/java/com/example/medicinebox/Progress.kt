package com.example.medicinebox

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// =====================================================================
// المرحلة 8: تحفيز لطيف + تذكير ذكي + أمان — ملف واحد للمنطق والكروت
// =====================================================================

/** حسابات من سجل الجرعات (من الصندوق/السحابة). مفيش لوم: الأيام اللي مفيها بيانات بس هي اللي بتتحسب. */
object Insights {
    private val df = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    private fun dayKey(back: Int): String {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, -back)
        return df.format(c.time)
    }

    class Week(val pct: Int?, val taken: Int, val total: Int)

    /** التزام آخر 7 أيام (back=0) أو الـ7 اللي قبلهم (back=7) */
    fun week(history: List<HistoryItem>, back: Int): Week {
        val days = (back until back + 7).map { dayKey(it) }.toSet()
        val items = history.filter { it.date in days }
        val taken = items.count { it.taken }
        val total = items.size
        return Week(if (total == 0) null else Math.round(taken * 100f / total), taken, total)
    }

    /**
     * سلسلة الأيام الكاملة (كل الجرعات اتاخدت). التسامح: يوم واحد "استثناء" مسموح لكل 7 أيام،
     * بيعدّي من غير ما يقطع السلسلة ومن غير ما يتعدّ. الأيام من غير بيانات محايدة.
     */
    fun streak(history: List<HistoryItem>): Int {
        val byDay = history.groupBy { it.date }
        var streak = 0
        var lastGrace = -100
        for (back in 0 until 90) {
            val items = byDay[dayKey(back)].orEmpty()
            if (items.isEmpty()) continue
            val missed = items.count { !it.taken }
            if (missed == 0) {
                streak++
            } else if (back - lastGrace >= 7) {
                lastGrace = back
            } else break
        }
        return streak
    }

    private val timeRx = Regex("(\\d{1,2}):(\\d{2})")

    /** متوسط التأخير (بالدقايق) لكل خانة آخر 14 يوم، أو null لو العينة قليلة أو مش ثابتة */
    fun lateness(history: List<HistoryItem>, slots: List<DoseSlot>, slot: Int): Int? {
        val s = slots.getOrNull(slot) ?: return null
        val days = (0 until 14).map { dayKey(it) }.toSet()
        val delays = history.filter { it.dose == slot + 1 && it.taken && it.date in days }.mapNotNull {
            val m = timeRx.find(it.time) ?: return@mapNotNull null
            val taken = m.groupValues[1].toInt() * 60 + m.groupValues[2].toInt()
            val d = taken - (s.hour * 60 + s.minute)
            if (d in -30..300) d else null
        }
        if (delays.size < 5) return null
        val sorted = delays.sorted()
        val median = sorted[sorted.size / 2]
        // ثابتة؟ تلت العينة على الأقل قريبة من الوسيط
        val close = sorted.count { Math.abs(it - median) <= 30 }
        return if (median >= 30 && close * 3 >= sorted.size * 2) median else null
    }

    fun summaryText(ctx: Context, history: List<HistoryItem>): String {
        val w = week(history, 0)
        return ctx.getString(R.string.pr_share_text, (w.pct ?: 0).toString(), w.taken.toString(), w.total.toString(), streak(history).toString())
    }
}

// ---------- الاحتفال بعد التأكيد (8.6) ----------

object Celebrate {
    private const val PREFS = "khafagy_ui"
    private const val KEY = "celebrate"
    var tick by mutableStateOf(0)
        private set

    fun enabled(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun set(ctx: Context, v: Boolean) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, v).apply()

    /** يتنادى بعد أي تأكيد جرعة من التطبيق: اهتزاز + صوت + (لو مفعّل) احتفال خفيف */
    fun onConfirmed(ctx: Context) {
        Haptics.tick(ctx)
        if (enabled(ctx)) { tick++; Sfx.success(ctx) } else Sfx.confirm(ctx)
    }
}

/** علامة صح دهبية بتكبر وتختفي في حوالي ثانية. بتتحط مرة واحدة على مستوى التطبيق. */
@Composable
fun CelebrateOverlay() {
    val k = LocalKhafagy.current
    val progress = remember { Animatable(0f) }
    val t = Celebrate.tick
    LaunchedEffect(t) {
        if (t == 0) return@LaunchedEffect
        progress.snapTo(0f)
        progress.animateTo(1f, androidx.compose.animation.core.tween(900))
    }
    val p = progress.value
    if (p > 0f && p < 1f) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val a = if (p < 0.2f) p / 0.2f else if (p > 0.7f) (1f - p) / 0.3f else 1f
            Box(
                Modifier.size(96.dp).scale(0.6f + 0.5f * minOf(1f, p / 0.35f)).alpha(a)
                    .clip(CircleShape).background(k.gold),
                contentAlignment = Alignment.Center
            ) { KIcon(R.drawable.ic_check, k.onGold, 52.dp) }
        }
    }
}

// ---------- ساعات الهدوء (8.8) ----------

object QuietHours {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("khafagy_quiet", Context.MODE_PRIVATE)
    fun on(ctx: Context) = p(ctx).getBoolean("on", false)
    fun startMin(ctx: Context) = p(ctx).getInt("start", 23 * 60)
    fun endMin(ctx: Context) = p(ctx).getInt("end", 6 * 60)
    fun setOn(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("on", v).apply()
    fun setStart(ctx: Context, m: Int) = p(ctx).edit().putInt("start", m).apply()
    fun setEnd(ctx: Context, m: Int) = p(ctx).edit().putInt("end", m).apply()

    /** هل دلوقتي جوه ساعات الهدوء؟ (بتدعم المدى اللي بيعدّي نص الليل) */
    fun active(ctx: Context): Boolean {
        if (!on(ctx)) return false
        val c = TravelMode.calendar(ctx)
        val now = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE)
        val s = startMin(ctx); val e = endMin(ctx)
        return if (s == e) false else if (s < e) now in s until e else (now >= s || now < e)
    }
}

// ---------- كروت الرئيسية ----------

private fun share(ctx: Context, text: String) {
    runCatching {
        val i = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

@Composable
private fun LinkText(text: String, onClick: () -> Unit) {
    val k = LocalKhafagy.current
    Text(
        text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = k.accent,
        modifier = Modifier.padding(top = 2.dp).sfxClickable { onClick() }
    )
}

/** سلسلة الالتزام + ملخص الأسبوع (8.4، 8.5، 8.11) */
@Composable
fun ProgressCard(history: List<HistoryItem>) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    val now = remember(history) { Insights.week(history, 0) }
    if (now.pct == null) return
    val prev = remember(history) { Insights.week(history, 7) }
    val streak = remember(history) { Insights.streak(history) }

    KCard {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(R.drawable.ic_heart_pulse, k.accentSoft, k.accent)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.pr_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = k.text)
                    Text(stringResource(R.string.pr_week, now.pct.toString()), fontSize = 14.sp, color = k.gold, fontWeight = FontWeight.Bold)
                }
                if (streak >= 2) Text(stringResource(R.string.pr_streak, streak.toString()), fontSize = 13.sp, color = k.accent, fontWeight = FontWeight.Bold)
            }
            val msg = when {
                prev.pct == null -> R.string.pr_first
                (now.pct ?: 0) > (prev.pct ?: 0) -> R.string.pr_better
                now.pct == prev.pct -> R.string.pr_same
                else -> R.string.pr_calm
            }
            Text(stringResource(msg), fontSize = 13.sp, color = k.muted)
            if (streak >= 2) Text(stringResource(R.string.pr_grace), fontSize = 11.sp, color = k.muted)
            LinkText(stringResource(R.string.pr_share)) { share(ctx, Insights.summaryText(ctx, history)) }
        }
    }
}

/** اقتراح تغيير الميعاد لو بتتأخر دايمًا (8.9). اقتراح بس، والقرار ليك. */
@Composable
fun SuggestTimeCard(state: UiState, vm: MainViewModel) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    if (!state.connected) return
    val prefs = remember { ctx.applicationContext.getSharedPreferences("khafagy_suggest", Context.MODE_PRIVATE) }
    val today = MedStore.epochDay()
    var refresh by remember { mutableStateOf(0) }

    val found = remember(state.history, state.slots, refresh) {
        (0 until state.doseCount.coerceAtMost(state.slots.size)).firstNotNullOfOrNull { i ->
            if (prefs.getLong("dismiss_$i", 0L) > today) return@firstNotNullOfOrNull null
            Insights.lateness(state.history, state.slots, i)?.let { i to it }
        }
    } ?: return

    val (slot, late) = found
    val s = state.slots[slot]
    val rounded = ((late + 2) / 5) * 5
    val target = (s.hour * 60 + s.minute + rounded).coerceIn(0, 23 * 60 + 59)
    val hh = target / 60; val mm = target % 60

    KCard {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(R.drawable.ic_clock, k.accentSoft, k.accent)
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(R.string.sg_text, (slot + 1).toString(), late.toString(), "%02d:%02d".format(hh, mm)),
                    fontSize = 14.sp, color = k.text, modifier = Modifier.weight(1f)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                LinkText(stringResource(R.string.sg_change)) { vm.setTime(slot + 1, hh, mm); Sfx.saved(ctx); refresh++ }
                LinkText(stringResource(R.string.sg_no)) {
                    prefs.edit().putLong("dismiss_$slot", today + 14).apply(); refresh++
                }
            }
        }
    }
}

/** أدوية قربت تخلص + زرار طلب جاهز (8.15) */
@Composable
fun LowStockCard() {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    val low = MedStore.items.filter { it.pillsLeft > 0 && it.perDose > 0 && it.pillsLeft / it.perDose <= it.lowDays }
    if (low.isEmpty()) return
    KCard {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(R.drawable.ic_package, k.accentSoft, k.accent)
                Spacer(Modifier.width(12.dp))
                Text(stringResource(R.string.ls_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = k.text)
            }
            low.take(3).forEach { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.ls_line, m.name, (m.pillsLeft / m.perDose).toString()),
                        fontSize = 14.sp, color = k.ink2, modifier = Modifier.weight(1f)
                    )
                    LinkText(stringResource(R.string.reorder_btn)) {
                        share(ctx, ctx.getString(R.string.reorder_text, (m.name + if (m.dose.isNotBlank()) " " + m.dose else ""), m.pillsLeft.toString()))
                    }
                }
            }
        }
    }
}

/** طوارئ بضغطة: اتصال بجهة الطوارئ، الإسعاف 123، وإرسال الموقع مع بياناتك (8.10) */
@Composable
fun EmergencyActions() {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    val contactPhone = remember { EmergencyStore.get(ctx, "cphone").trim() }
    val contactName = remember { EmergencyStore.get(ctx, "cname").trim() }

    fun dial(num: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + num)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun sendHelp(loc: String?) {
        val b = StringBuilder(ctx.getString(R.string.em_help_text))
        val name = EmergencyStore.get(ctx, "name"); val blood = EmergencyStore.get(ctx, "blood")
        val all = EmergencyStore.get(ctx, "allergies"); val cond = EmergencyStore.get(ctx, "conditions")
        if (name.isNotBlank()) b.append("\n").append(ctx.getString(R.string.dr_name)).append(": ").append(name)
        if (blood.isNotBlank()) b.append("\n").append(ctx.getString(R.string.dr_blood)).append(": ").append(blood)
        if (all.isNotBlank()) b.append("\n").append(ctx.getString(R.string.dr_allergies)).append(": ").append(all)
        if (cond.isNotBlank()) b.append("\n").append(ctx.getString(R.string.dr_conditions)).append(": ").append(cond)
        if (loc != null) b.append("\n").append(ctx.getString(R.string.em_location)).append(": ").append(loc)
        share(ctx, b.toString())
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun lastLocation(): String? = runCatching {
        val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!granted) return@runCatching null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val best = lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }
        best?.let { "https://maps.google.com/?q=${it.latitude},${it.longitude}" }
    }.getOrNull()

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        sendHelp(lastLocation())
    }

    KCard {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconBadge(R.drawable.ic_phone, k.accentSoft, k.accent)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.em_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = k.text)
                    Text(stringResource(R.string.em_hint), fontSize = 12.sp, color = k.muted)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (contactPhone.isNotBlank()) {
                    PrimaryButton(
                        text = stringResource(R.string.em_call_contact, contactName.ifBlank { contactPhone }),
                        onClick = { dial(contactPhone) },
                        modifier = Modifier.weight(1f)
                    )
                }
                PrimaryButton(text = stringResource(R.string.em_ambulance), onClick = { dial("123") }, gold = true, modifier = Modifier.weight(1f))
            }
            PrimaryButton(
                text = stringResource(R.string.em_send),
                onClick = {
                    val has = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    if (has) sendHelp(lastLocation())
                    else permLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** كل كروت المرحلة 8 في الرئيسية */
@Composable
fun HomeExtras(state: UiState, vm: MainViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ProgressCard(state.history)
        SuggestTimeCard(state, vm)
        LowStockCard()
        EmergencyActions()
    }
}
