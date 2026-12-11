package com.example.medicinebox

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import androidx.compose.ui.graphics.toArgb
import java.util.Calendar
import java.util.Locale

// ======================= ويدجت الشاشة الرئيسية =======================
//
// ويدجت صغير: الجرعة الجاية ووقتها (وزرار "تم" لو في جرعة معلّقة).
// ويدجت متوسط: جرعات النهارده وحالة كل واحدة، وزرار "تم" جنب الجرعة المعلّقة.
// الألوان من نفس لوحة التطبيق (نهاري / ليلي حسب اختيارك في الإعدادات).

/** لقطة من حالة الصندوق محفوظة، عشان الويدجت تفضل شغالة حتى لو التطبيق مقفول. */
object WidgetData {

    const val TAKEN = 0
    const val MISSED = 1
    const val PENDING = 2
    const val UPCOMING = 3
    const val UNKNOWN = 4

    class Row(
        val dose: Int,          // 1..4
        val time: String,       // HH:mm
        val minutes: Int,       // دقايق من بداية اليوم
        val status: Int,
        val meds: String
    )

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("khafagy_widget", Context.MODE_PRIVATE)

    private fun today(): String =
        java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())

    /** من رسالة STATUS: أي جرعات معلّقة دلوقتي. */
    fun savePending(ctx: Context, pending: List<Boolean>) {
        var mask = 0
        pending.forEachIndexed { i, b -> if (b) mask = mask or (1 shl i) }
        prefs(ctx).edit().putInt("pending", mask).apply()
    }

    /** بعد وصول السجل: اللي اتاخد واللي فات النهارده. */
    fun saveToday(ctx: Context, history: List<HistoryItem>) {
        val t = today()
        var taken = 0
        var missed = 0

        history.filter { it.date == t && it.dose in 1..4 }.forEach { h ->
            val bit = 1 shl (h.dose - 1)
            if (h.taken) taken = taken or bit else missed = missed or bit
        }

        prefs(ctx).edit().putString("date", t).putInt("taken", taken).putInt("missed", missed).apply()
    }

    /** من رسالة EVENT (TAKEN / MISSED) عشان الويدجت تتحدّث فورًا قبل ما السجل يوصل. */
    fun onEvent(ctx: Context, kind: String, n: Int) {
        if (n !in 1..4 || (kind != "TAKEN" && kind != "MISSED")) return

        val p = prefs(ctx)
        val t = today()
        val same = p.getString("date", "") == t
        var taken = if (same) p.getInt("taken", 0) else 0
        var missed = if (same) p.getInt("missed", 0) else 0
        var pending = p.getInt("pending", 0)
        val bit = 1 shl (n - 1)

        if (kind == "TAKEN") {
            taken = taken or bit
            pending = pending and bit.inv()
        } else {
            missed = missed or bit
        }

        p.edit().putString("date", t).putInt("taken", taken).putInt("missed", missed)
            .putInt("pending", pending).apply()
    }

    /** صفوف جرعات النهارده (حسب المواعيد المحفوظة من الصندوق). فاضية لو لسه ما اتصلناش. */
    fun rows(ctx: Context): List<Row> {
        MedStore.init(ctx)

        val count = DoseAlarms.savedCount(ctx).coerceIn(0, 4)
        val p = prefs(ctx)
        val same = p.getString("date", "") == today()
        val taken = if (same) p.getInt("taken", 0) else 0
        val missed = if (same) p.getInt("missed", 0) else 0
        val pending = p.getInt("pending", 0)

        val now = Calendar.getInstance()
        val nowMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)

        return (0 until count).mapNotNull { i ->
            val (h, m) = DoseAlarms.slotTime(ctx, i) ?: return@mapNotNull null
            val bit = 1 shl i
            val minutes = h * 60 + m

            val status = when {
                (taken and bit) != 0 -> TAKEN
                (pending and bit) != 0 -> PENDING
                (missed and bit) != 0 -> MISSED
                minutes > nowMin -> UPCOMING
                else -> UNKNOWN
            }

            Row(i + 1, String.format(Locale.US, "%02d:%02d", h, m), minutes, status, MedStore.namesForSlot(i))
        }
    }
}

object KhafagyWidgets {

    const val ACTION_TAKE = "com.example.medicinebox.WIDGET_TAKE"
    const val EXTRA_INDEX = "index"

    /** بيحدّث كل الويدجت الموجودة على الشاشة الرئيسية. */
    fun updateAll(ctx: Context) {
        val app = ctx.applicationContext

        runCatching {
            val mgr = AppWidgetManager.getInstance(app)

            val small = mgr.getAppWidgetIds(ComponentName(app, DoseWidgetSmall::class.java))
            if (small.isNotEmpty()) {
                val views = buildSmall(app)
                small.forEach { mgr.updateAppWidget(it, views) }
            }

            val medium = mgr.getAppWidgetIds(ComponentName(app, DoseWidgetMedium::class.java))
            if (medium.isNotEmpty()) {
                val views = buildMedium(app)
                medium.forEach { mgr.updateAppWidget(it, views) }
            }
        }
    }

    // ---------- أدوات ----------

    private fun isDark(ctx: Context): Boolean = when (ThemeStore.saved(ctx)) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM ->
            (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
    }

    private fun openApp(ctx: Context): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            ctx, 900, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun takeIntent(ctx: Context, index: Int): PendingIntent {
        val i = Intent(ctx, WidgetActionReceiver::class.java)
            .setAction(ACTION_TAKE)
            .putExtra(EXTRA_INDEX, index)
        return PendingIntent.getBroadcast(
            ctx, 910 + index, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun statusLabel(ctx: Context, status: Int): String = when (status) {
        WidgetData.TAKEN -> ctx.tr(R.string.widget_st_taken)
        WidgetData.MISSED -> ctx.tr(R.string.widget_st_missed)
        WidgetData.UPCOMING -> ctx.tr(R.string.widget_st_later)
        else -> "—"
    }

    // ---------- الصغير ----------

    private fun buildSmall(ctx: Context): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_small)
        val dark = isDark(ctx)
        val c = if (dark) DarkPalette else LightPalette
        val rtl = LangStore.current(ctx) == AppLang.AR

        rv.setInt(R.id.w_root, "setLayoutDirection", if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR)
        rv.setInt(R.id.w_root, "setBackgroundResource", if (dark) R.drawable.widget_bg_dark else R.drawable.widget_bg_light)
        rv.setOnClickPendingIntent(R.id.w_root, openApp(ctx))

        val rows = WidgetData.rows(ctx)
        val pending = rows.firstOrNull { it.status == WidgetData.PENDING }
        val upcoming = rows.filter { it.status == WidgetData.UPCOMING }.minByOrNull { it.minutes }
        val next = pending ?: upcoming

        val title: String
        val time: String
        val sub: String

        when {
            rows.isEmpty() -> {
                title = ctx.tr(R.string.widget_next)
                time = "--:--"
                sub = ctx.tr(R.string.widget_no_data)
            }
            next != null -> {
                title = if (pending != null) ctx.tr(R.string.widget_due_now) else ctx.tr(R.string.widget_next)
                time = next.time
                sub = listOf(ctx.tr(R.string.dose_n, next.dose.toString()), next.meds)
                    .filter { it.isNotBlank() }.joinToString(" • ")
            }
            else -> {
                val first = rows.minByOrNull { it.minutes }!!
                title = ctx.tr(R.string.widget_tomorrow)
                time = first.time
                sub = ctx.tr(R.string.widget_all_done)
            }
        }

        rv.setTextViewText(R.id.w_title, title)
        rv.setTextViewText(R.id.w_time, time)
        rv.setTextViewText(R.id.w_sub, sub)
        rv.setTextColor(R.id.w_title, if (pending != null) c.gold.toArgb() else c.muted.toArgb())
        rv.setTextColor(R.id.w_time, c.text.toArgb())
        rv.setTextColor(R.id.w_sub, c.ink2.toArgb())

        if (pending != null) {
            rv.setViewVisibility(R.id.w_btn, View.VISIBLE)
            rv.setTextViewText(R.id.w_btn, ctx.tr(R.string.widget_btn_taken))
            rv.setTextColor(R.id.w_btn, c.onGold.toArgb())
            rv.setOnClickPendingIntent(R.id.w_btn, takeIntent(ctx, pending.dose - 1))
        } else {
            rv.setViewVisibility(R.id.w_btn, View.GONE)
        }

        return rv
    }

    // ---------- المتوسط ----------

    private val rowIds = intArrayOf(R.id.w_row1, R.id.w_row2, R.id.w_row3, R.id.w_row4)
    private val doseIds = intArrayOf(R.id.w_d1, R.id.w_d2, R.id.w_d3, R.id.w_d4)
    private val timeIds = intArrayOf(R.id.w_t1, R.id.w_t2, R.id.w_t3, R.id.w_t4)
    private val medIds = intArrayOf(R.id.w_m1, R.id.w_m2, R.id.w_m3, R.id.w_m4)
    private val statusIds = intArrayOf(R.id.w_s1, R.id.w_s2, R.id.w_s3, R.id.w_s4)
    private val btnIds = intArrayOf(R.id.w_b1, R.id.w_b2, R.id.w_b3, R.id.w_b4)

    private fun buildMedium(ctx: Context): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.widget_medium)
        val dark = isDark(ctx)
        val c = if (dark) DarkPalette else LightPalette
        val rtl = LangStore.current(ctx) == AppLang.AR
        val green = 0xFF1FA855.toInt()
        val red = 0xFFE5383B.toInt()

        rv.setInt(R.id.w_root, "setLayoutDirection", if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR)
        rv.setInt(R.id.w_root, "setBackgroundResource", if (dark) R.drawable.widget_bg_dark else R.drawable.widget_bg_light)
        rv.setOnClickPendingIntent(R.id.w_root, openApp(ctx))

        val rows = WidgetData.rows(ctx)
        val done = rows.count { it.status == WidgetData.TAKEN }

        rv.setTextViewText(R.id.w_title, ctx.tr(R.string.widget_today))
        rv.setTextColor(R.id.w_title, c.text.toArgb())
        rv.setTextViewText(R.id.w_count, if (rows.isEmpty()) "" else "$done/${rows.size}")
        rv.setTextColor(R.id.w_count, c.gold.toArgb())

        rv.setTextViewText(R.id.w_empty, ctx.tr(R.string.widget_no_data))
        rv.setTextColor(R.id.w_empty, c.muted.toArgb())
        rv.setViewVisibility(R.id.w_empty, if (rows.isEmpty()) View.VISIBLE else View.GONE)

        for (i in 0 until 4) {
            val row = rows.getOrNull(i)

            if (row == null) {
                rv.setViewVisibility(rowIds[i], View.GONE)
                continue
            }

            rv.setViewVisibility(rowIds[i], View.VISIBLE)
            rv.setInt(rowIds[i], "setBackgroundResource", if (dark) R.drawable.widget_row_dark else R.drawable.widget_row_light)

            rv.setTextViewText(doseIds[i], row.dose.toString())
            rv.setTextColor(doseIds[i], c.gold.toArgb())

            rv.setTextViewText(timeIds[i], row.time)
            rv.setTextColor(timeIds[i], c.text.toArgb())

            rv.setTextViewText(medIds[i], row.meds)
            rv.setTextColor(medIds[i], c.muted.toArgb())

            if (row.status == WidgetData.PENDING) {
                rv.setViewVisibility(statusIds[i], View.GONE)
                rv.setViewVisibility(btnIds[i], View.VISIBLE)
                rv.setTextViewText(btnIds[i], ctx.tr(R.string.widget_btn_taken))
                rv.setTextColor(btnIds[i], c.onGold.toArgb())
                rv.setOnClickPendingIntent(btnIds[i], takeIntent(ctx, row.dose - 1))
            } else {
                rv.setViewVisibility(btnIds[i], View.GONE)
                rv.setViewVisibility(statusIds[i], View.VISIBLE)
                rv.setTextViewText(statusIds[i], statusLabel(ctx, row.status))
                rv.setTextColor(
                    statusIds[i],
                    when (row.status) {
                        WidgetData.TAKEN -> green
                        WidgetData.MISSED -> red
                        else -> c.muted.toArgb()
                    }
                )
            }
        }

        return rv
    }
}

class DoseWidgetSmall : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        KhafagyWidgets.updateAll(context)
    }
}

class DoseWidgetMedium : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        KhafagyWidgets.updateAll(context)
    }
}

/** زرار "تم" على الويدجت: بيأكّد الجرعة للصندوق لو متصل، وإلا بيقول للمستخدم يفتح التطبيق. */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != KhafagyWidgets.ACTION_TAKE) return

        val index = intent.getIntExtra(KhafagyWidgets.EXTRA_INDEX, -1)
        if (index !in 0..3) return

        if (BoxRepository.isConnectedNow()) {
            BoxRepository.confirm(index)
            Notifier.cancelDose(context, index + 1)
        } else {
            Toast.makeText(context, context.tr(R.string.widget_not_connected), Toast.LENGTH_LONG).show()
        }
    }
}
