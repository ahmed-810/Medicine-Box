package com.example.medicinebox

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

/**
 * تنبيهات الأكل:
 * - دواء "قبل الأكل بـ N دقيقة": قبل ميعاده بربع ساعة نقول "ما تاكلش دلوقتي"، ولما تاخده نقول "استنى N دقيقة"،
 *   وبعد N دقيقة نقول "تقدر تاكل".
 * - دواء "بعد الأكل بـ N دقيقة": قبل ميعاده بـ N دقيقة نقول "كُل دلوقتي".
 */
object FoodAlerts {

    private const val ACTION = "com.example.medicinebox.FOOD_ALERT"
    private const val EXTRA_KIND = "kind"
    private const val EXTRA_NAME = "name"
    private const val EXTRA_TIME = "time"
    private const val EXTRA_MIN = "min"

    private const val KIND_DONT_EAT = 0
    private const val KIND_EAT_NOW = 1
    private const val KIND_CAN_EAT = 2
    private const val KIND_WAIT = 3

    /** قبل ميعاد الدواء بقد إيه نحذّر من الأكل */
    const val WARN_LEAD_MIN = 15

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("khafagy_food", Context.MODE_PRIVATE)

    private fun code(med: Medicine, kind: Int) = 20000 + (med.id % 1000).toInt() * 4 + kind

    private fun pending(ctx: Context, rc: Int, kind: Int, name: String, time: String, min: Int): PendingIntent {
        val i = Intent(ctx, FoodAlertReceiver::class.java).apply {
            action = ACTION
            putExtra(EXTRA_KIND, kind)
            putExtra(EXTRA_NAME, name)
            putExtra(EXTRA_TIME, time)
            putExtra(EXTRA_MIN, min)
        }
        return PendingIntent.getBroadcast(
            ctx, rc, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun setAlarm(ctx: Context, at: Long, pi: PendingIntent) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            }
        }
    }

    /** أقرب ميعاد تنبيه في يوم الدواء فيه مطلوب (حسب الجدول والكورس)، أو null لو مفيش خلال شهرين. */
    private fun nextAt(ctx: Context, hour: Int, minute: Int, offsetMin: Int, m: Medicine): Long? {
        val c = TravelMode.calendar(ctx).apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.MINUTE, -offsetMin)
            if (timeInMillis <= System.currentTimeMillis() + 1000) add(Calendar.DAY_OF_YEAR, 1)
        }

        repeat(62) {
            // اليوم المهم هو يوم الجرعة نفسها مش يوم التنبيه
            val doseDay = MedStore.epochDay(c.timeInMillis + offsetMin * 60_000L)
            if (m.isActiveOn(doseDay)) return c.timeInMillis
            c.add(Calendar.DAY_OF_YEAR, 1)
        }

        return null
    }

    /** يلغي كل التنبيهات القديمة ويضبط الجديدة حسب الأدوية ومواعيد الجرعات الحالية. */
    fun scheduleAll(ctx: Context) {
        MedStore.init(ctx)

        val p = prefs(ctx)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        // نلغي اللي اتضبط قبل كده (حتى لو الدواء اتمسح)
        p.getStringSet("codes", emptySet())?.forEach { s ->
            val rc = s.toIntOrNull() ?: return@forEach
            val pi = PendingIntent.getBroadcast(
                ctx, rc, Intent(ctx, FoodAlertReceiver::class.java).setAction(ACTION),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            )
            if (pi != null) {
                am.cancel(pi)
                pi.cancel()
            }
        }

        val used = mutableSetOf<String>()

        MedStore.items.forEach { m ->
            if (m.slot < 0 || m.instruction == 0) return@forEach
            val (h, mi) = DoseAlarms.slotTime(ctx, m.slot) ?: return@forEach
            val time = "%02d:%02d".format(h, mi)

            if (m.instruction == 1) {
                val rc = code(m, KIND_DONT_EAT)
                nextAt(ctx, h, mi, WARN_LEAD_MIN, m)?.let { at ->
                    setAlarm(ctx, at, pending(ctx, rc, KIND_DONT_EAT, m.name, time, m.foodMin))
                    used.add(rc.toString())
                }
            } else {
                val rc = code(m, KIND_EAT_NOW)
                nextAt(ctx, h, mi, m.foodMin, m)?.let { at ->
                    setAlarm(ctx, at, pending(ctx, rc, KIND_EAT_NOW, m.name, time, m.foodMin))
                    used.add(rc.toString())
                }
            }
        }

        p.edit().putStringSet("codes", used).apply()
    }

    /** لما جرعة تتاخد: الأدوية "قبل الأكل" في الخانة دي تبدأ فترة الانتظار. */
    fun onTaken(ctx: Context, doseNumber: Int) {
        val today = MedStore.epochDay()
        MedStore.forSlot(doseNumber - 1).filter { it.instruction == 1 && it.isActiveOn(today) }.forEach { m ->
            val readyAt = System.currentTimeMillis() + m.foodMin * 60_000L
            val readyTime = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(readyAt)

            val rcWait = code(m, KIND_WAIT)
            val rcCan = code(m, KIND_CAN_EAT)

            Notifier.notifyAlert(
                ctx, 5000 + (m.id % 300).toInt() * 4 + KIND_WAIT,
                ctx.tr(R.string.food_wait_title),
                ctx.tr(R.string.food_wait_text, m.name, m.foodMin.toString(), readyTime)
            )

            setAlarm(ctx, readyAt, pending(ctx, rcCan, KIND_CAN_EAT, m.name, readyTime, m.foodMin))

            val p = prefs(ctx)
            val set = (p.getStringSet("codes", emptySet()) ?: emptySet()).toMutableSet()
            set.add(rcCan.toString()); set.add(rcWait.toString())
            p.edit().putStringSet("codes", set).apply()
        }
    }

    internal fun handle(ctx: Context, intent: Intent) {
        val kind = intent.getIntExtra(EXTRA_KIND, -1)
        val name = intent.getStringExtra(EXTRA_NAME) ?: return
        val time = intent.getStringExtra(EXTRA_TIME) ?: ""
        val min = intent.getIntExtra(EXTRA_MIN, 30)
        val nid = 5000 + (name.hashCode() and 0xFF) * 4 + kind

        when (kind) {
            KIND_DONT_EAT -> Notifier.notifyAlert(
                ctx, nid,
                ctx.tr(R.string.food_dont_eat_title),
                ctx.tr(R.string.food_dont_eat_text, name, time, min.toString())
            )
            KIND_EAT_NOW -> Notifier.notifyAlert(
                ctx, nid,
                ctx.tr(R.string.food_eat_now_title),
                ctx.tr(R.string.food_eat_now_text, name, time, min.toString())
            )
            KIND_CAN_EAT -> Notifier.notifyAlert(
                ctx, nid,
                ctx.tr(R.string.food_can_eat_title),
                ctx.tr(R.string.food_can_eat_text, name, min.toString())
            )
        }

        // التنبيهات اليومية بتتجدد لبكرة
        if (kind == KIND_DONT_EAT || kind == KIND_EAT_NOW) scheduleAll(ctx)
    }
}

class FoodAlertReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Notifier.createChannels(context)
        FoodAlerts.handle(context, intent)
    }
}
