package com.example.medicinebox

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

// ======================= منبّه الجرعة (احتياطي من الموبايل + تأجيل + تكرار) =======================
//
// الصندوق هو اللي بيحدد موعد الجرعة وبيبلّغ التطبيق، بس لو الاتصال مقطوع الموعد كان بيعدّي من غير
// ما حد يعرف. فبنحفظ مواعيد الجرعات عند الموبايل ونضبط منبّهات دقيقة تشتغل حتى لو التطبيق مقفول
// أو الاتصال فاصل. لما الصندوق يكون متصل بنسيب له هو الإشعار (عشان ما يتكررش).

object DoseAlarms {
    private const val PREFS = "khafagy_alarms"
    private const val KEY_COUNT = "count"
    private const val KEY_SLOTS = "slots"          // "8:0,14:30,..."
    private const val KEY_SNOOZE = "snooze_min"
    private const val KEY_REPEAT_EVERY = "repeat_every_min"
    private const val KEY_REPEAT_MAX = "repeat_max"

    const val ACTION_DAILY = "com.example.medicinebox.DOSE_DAILY"
    const val ACTION_REPEAT = "com.example.medicinebox.DOSE_REPEAT"
    const val ACTION_TAKEN = "com.example.medicinebox.DOSE_TAKEN"
    const val ACTION_SNOOZE = "com.example.medicinebox.DOSE_SNOOZE"
    const val ACTION_SNOOZE_LONG = "com.example.medicinebox.DOSE_SNOOZE_LONG"
    const val MAX_SNOOZES = 3
    const val ACTION_INTERVAL = "com.example.medicinebox.DOSE_INTERVAL"

    const val EXTRA_INDEX = "index"
    const val EXTRA_TIME = "time"
    const val EXTRA_REPEAT_NO = "repeat_no"

    private const val RC_DAILY = 200
    private const val RC_REPEAT = 300
    private const val RC_INTERVAL = 400

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------- الإعدادات (القيم الافتراضية، وشاشة الإعدادات هتتضاف في الخطوة 1.8) ----------

    fun snoozeMinutes(ctx: Context) = prefs(ctx).getInt(KEY_SNOOZE, 10)
    fun repeatEveryMinutes(ctx: Context) = prefs(ctx).getInt(KEY_REPEAT_EVERY, 5)
    fun repeatMax(ctx: Context) = prefs(ctx).getInt(KEY_REPEAT_MAX, 3)

    fun setSnoozeMinutes(ctx: Context, v: Int) = prefs(ctx).edit().putInt(KEY_SNOOZE, v).apply()
    fun setRepeatEveryMinutes(ctx: Context, v: Int) = prefs(ctx).edit().putInt(KEY_REPEAT_EVERY, v).apply()
    fun setRepeatMax(ctx: Context, v: Int) = prefs(ctx).edit().putInt(KEY_REPEAT_MAX, v).apply()

    /** هل نقدر نضبط منبّه دقيق؟ (أندرويد 12+ ممكن يحتاج إذن من المستخدم) */
    fun canScheduleExact(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()

    // ---------- مواعيد الجرعات ----------

    /** بيتنادى لما الصندوق يبعت مواعيده (STATUS). لو اتغيّرت بنعيد ضبط المنبّهات. */
    fun update(ctx: Context, count: Int, slots: List<DoseSlot>) {
        val encoded = slots.take(count).joinToString(",") { "${it.hour}:${it.minute}" }
        val p = prefs(ctx)

        if (p.getInt(KEY_COUNT, -1) == count && p.getString(KEY_SLOTS, null) == encoded) return

        p.edit().putInt(KEY_COUNT, count).putString(KEY_SLOTS, encoded).apply()
        scheduleAll(ctx)
    }

    /** عدد الجرعات المحفوظ من آخر مرة اتصلنا فيها بالصندوق (0 لو لسه ما اتصلناش). */
    fun savedCount(ctx: Context): Int = prefs(ctx).getInt(KEY_COUNT, 0).coerceAtLeast(0)

    /** ميعاد الجرعة (0..3) المحفوظ عند الموبايل: ساعة ودقيقة */
    fun slotTime(ctx: Context, slot: Int): Pair<Int, Int>? = savedSlots(ctx).getOrNull(slot)

    private fun savedSlots(ctx: Context): List<Pair<Int, Int>> {
        val s = prefs(ctx).getString(KEY_SLOTS, null).orEmpty()
        if (s.isBlank()) return emptyList()

        return s.split(",").mapNotNull {
            val a = it.split(":")
            val h = a.getOrNull(0)?.toIntOrNull()
            val m = a.getOrNull(1)?.toIntOrNull()
            if (h != null && m != null) h to m else null
        }
    }

    /** يضبط (أو يعيد ضبط) منبّه كل جرعة لأقرب ميعاد جاي. */
    fun scheduleAll(ctx: Context) {
        FoodAlerts.scheduleAll(ctx)

        IntervalDoses.rescheduleAlarms(ctx)

        val slots = savedSlots(ctx)

        for (i in 0 until 4) {
            val slot = slots.getOrNull(i)
            if (slot == null) cancel(ctx, ACTION_DAILY, RC_DAILY + i, i) else scheduleDaily(ctx, i, slot.first, slot.second)
        }
    }

    fun scheduleDaily(ctx: Context, index: Int, hour: Int, minute: Int) {
        val c = TravelMode.calendar(ctx).apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 1000) add(Calendar.DAY_OF_YEAR, 1)
        }

        val time = "%02d:%02d".format(hour, minute)
        setAlarm(ctx, c.timeInMillis, pending(ctx, ACTION_DAILY, RC_DAILY + index, index, time, 0))
    }

    // ---------- "كل X ساعات": منبّه الجرعة الجاية ----------

    fun scheduleInterval(ctx: Context, index: Int, atMillis: Long) {
        val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(atMillis))
        setAlarm(ctx, atMillis, pending(ctx, ACTION_INTERVAL, RC_INTERVAL + index, index, time, 0))
    }

    fun cancelInterval(ctx: Context, index: Int) = cancel(ctx, ACTION_INTERVAL, RC_INTERVAL + index, index)

    // ---------- التأجيل والتكرار ----------

    /** كام مرة اتأجّلت الجرعة دي النهارده؟ (بيتصفّر مع كل يوم جديد أو لما الجرعة تتاخد) */
    private fun snoozeCount(ctx: Context, index: Int): Int {
        val p = prefs(ctx)
        return if (p.getLong("snz_day_$index", -1L) == MedStore.epochDay()) p.getInt("snz_cnt_$index", 0) else 0
    }

    fun canSnooze(ctx: Context, index: Int) = snoozeCount(ctx, index) < MAX_SNOOZES

    fun resetSnooze(ctx: Context, index: Int) = prefs(ctx).edit().remove("snz_cnt_$index").remove("snz_day_$index").apply()

    fun scheduleSnooze(ctx: Context, index: Int, time: String, minutes: Int = snoozeMinutes(ctx)) {
        prefs(ctx).edit()
            .putLong("snz_day_$index", MedStore.epochDay())
            .putInt("snz_cnt_$index", snoozeCount(ctx, index) + 1)
            .apply()
        val at = System.currentTimeMillis() + minutes * 60_000L
        setAlarm(ctx, at, pending(ctx, ACTION_REPEAT, RC_REPEAT + index, index, time, 0))
    }

    /** تكرار التنبيه لو الجرعة لسه ما اتاخدتش. repeatNo = رقم التكرار الجاي (من 1). */
    fun scheduleRepeat(ctx: Context, index: Int, time: String, repeatNo: Int) {
        if (repeatNo > repeatMax(ctx)) return

        val at = System.currentTimeMillis() + repeatEveryMinutes(ctx) * 60_000L
        setAlarm(ctx, at, pending(ctx, ACTION_REPEAT, RC_REPEAT + index, index, time, repeatNo))
    }

    fun cancelRepeat(ctx: Context, index: Int) = cancel(ctx, ACTION_REPEAT, RC_REPEAT + index, index)

    // ---------- أدوات ----------

    private fun pending(
        ctx: Context, action: String, requestCode: Int, index: Int, time: String, repeatNo: Int
    ): PendingIntent {
        val intent = Intent(ctx, DoseAlarmReceiver::class.java)
            .setAction(action)
            .putExtra(EXTRA_INDEX, index)
            .putExtra(EXTRA_TIME, time)
            .putExtra(EXTRA_REPEAT_NO, repeatNo)

        return PendingIntent.getBroadcast(
            ctx, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun cancel(ctx: Context, action: String, requestCode: Int, index: Int) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pending(ctx, action, requestCode, index, "", 0))
    }

    private fun setAlarm(ctx: Context, atMillis: Long, pi: PendingIntent) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                // مفيش إذن للمنبّه الدقيق: بنستخدم أقرب حاجة له (ممكن يتأخر دقايق)
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            }
        } catch (_: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
        }
    }
}

/** بيستقبل المنبّهات: الميعاد اليومي والتكرار/التأجيل. */
class DoseAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val index = intent.getIntExtra(DoseAlarms.EXTRA_INDEX, -1)
        val time = intent.getStringExtra(DoseAlarms.EXTRA_TIME).orEmpty()
        val repeatNo = intent.getIntExtra(DoseAlarms.EXTRA_REPEAT_NO, 0)
        if (index !in 0..3) return

        when (intent.action) {
            DoseAlarms.ACTION_DAILY -> {
                // نضبط منبّه بكرة الأول عشان ما يتقطعش لو حصل أي حاجة بعد كده
                val parts = time.split(":")
                val h = parts.getOrNull(0)?.toIntOrNull()
                val m = parts.getOrNull(1)?.toIntOrNull()
                if (h != null && m != null) DoseAlarms.scheduleDaily(context, index, h, m)

                // فحص الصلاحية وانتهاء الكورس (بيتبلّغ مرة واحدة لكل حالة)
                MedStore.checkDaily(context)
                KhafagyWidgets.updateAll(context)

                // لو الصندوق متصل، هو اللي بيبلّغ بالجرعة، فمنكرّرش الإشعار
                if (BoxRepository.isConnectedNow()) return

                Notifier.notifyDose(context, index + 1, time)
                DoseAlarms.scheduleRepeat(context, index, time, 1)
            }

            DoseAlarms.ACTION_INTERVAL -> {
                // الجرعة الجاية بنظام "كل X ساعات": لو الصندوق متصل هو اللي بيبلّغ
                if (BoxRepository.isConnectedNow()) return

                Notifier.notifyDose(context, index + 1, time)
                DoseAlarms.scheduleRepeat(context, index, time, 1)
            }

            DoseAlarms.ACTION_REPEAT -> {
                // لو الصندوق متصل وقال إن الجرعة اتاخدت، نبطّل
                if (BoxRepository.isConnectedNow() && !BoxRepository.isPending(index)) return

                Notifier.notifyDose(context, index + 1, time)
                DoseAlarms.scheduleRepeat(context, index, time, repeatNo + 1)
            }
        }
    }
}

/** أزرار الإشعار: "تم" و"أجّل". */
class DoseActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val index = intent.getIntExtra(DoseAlarms.EXTRA_INDEX, -1)
        val time = intent.getStringExtra(DoseAlarms.EXTRA_TIME).orEmpty()
        if (index !in 0..3) return

        when (intent.action) {
            DoseAlarms.ACTION_TAKEN -> {
                // تحذير الجرعة المزدوجة: من الإشعار منأكدش لوحدنا، بنفتح التطبيق للتأكيد
                val slotTimes = (0 until 4).map { DoseAlarms.slotTime(context, it) ?: (0 to 0) }
                DoseGuard.check(context, index, slotTimes)?.let { c ->
                    Notifier.notifyInfo(context, 3200 + index, context.tr(R.string.dg_title), DoseGuard.describe(context, c))
                    return
                }
                // لو الصندوق متصل نأكّد له الجرعة، وفي كل الأحوال نوقف الإشعار والتكرار
                if (BoxRepository.isConnectedNow()) BoxRepository.confirm(index)
                else IntervalDoses.onTaken(context, index)
                DoseAlarms.cancelRepeat(context, index)
                DoseAlarms.resetSnooze(context, index)
                Notifier.cancelDose(context, index + 1)
            }

            DoseAlarms.ACTION_SNOOZE -> {
                Notifier.cancelDose(context, index + 1)
                DoseAlarms.scheduleSnooze(context, index, time)
            }

            DoseAlarms.ACTION_SNOOZE_LONG -> {
                Notifier.cancelDose(context, index + 1)
                DoseAlarms.scheduleSnooze(context, index, time, 30)
            }
        }
    }
}

/** بعد إعادة تشغيل الموبايل أو تحديث التطبيق أو تغيير الوقت: نرجّع المنبّهات. */
class DoseBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) TravelMode.onZoneChanged(context) else TravelMode.init(context)
        DoseAlarms.scheduleAll(context)
        MedStore.checkDaily(context)
        KhafagyWidgets.updateAll(context)
    }
}
