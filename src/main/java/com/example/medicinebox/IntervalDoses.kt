package com.example.medicinebox

import android.content.Context

/**
 * "كل X ساعات": أول ما الجرعة تتاخد، الجرعة اللي بعدها بتتحسب بعد المدة دي (من وقت الأخذ الفعلي).
 *
 * - الموبايل هو اللي بيحسب الميعاد الجاي وبيحفظه، وبيبعت للصندوق أمر SETIN,خانة,دقايق
 *   (الصندوق بيفتح الدرج بعد المدة دي مرة واحدة).
 * - لو الصندوق مش متصل: منبّه الموبايل بينبّهك في الميعاد، والصندوق بياخد الميعاد أول ما يتصل.
 * - أول جرعة في اليوم بتفضل في ميعاد الخانة العادي (من الصندوق).
 */
object IntervalDoses {

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("khafagy_interval", Context.MODE_PRIVATE)

    /** مدة الجرعات (بالساعات) لخانة 0..3، أو 0 لو مفيش دواء بنظام "كل X ساعات" مطلوب النهارده فيها */
    fun hoursFor(slot: Int): Int {
        val today = MedStore.epochDay()
        return MedStore.forSlot(slot)
            .filter { it.schedType == SCHED_EVERY_HOURS && it.isActiveOn(today) }
            .minOfOrNull { it.intervalHours.coerceAtLeast(1) } ?: 0
    }

    fun nextDue(ctx: Context, slot: Int): Long = prefs(ctx).getLong("next_$slot", 0L)

    /** ميعاد الجرعة الجاية (ساعة ودقيقة) لو محسوب ولسه ما جاش، غير كده null */
    fun nextDueTime(ctx: Context, slot: Int): Pair<Int, Int>? {
        val at = nextDue(ctx, slot)
        if (at <= System.currentTimeMillis() || hoursFor(slot) <= 0) return null

        val c = java.util.Calendar.getInstance().apply { timeInMillis = at }
        return c.get(java.util.Calendar.HOUR_OF_DAY) to c.get(java.util.Calendar.MINUTE)
    }

    /** بيتنادى لما جرعة خانة (0..3) تتاخد */
    fun onTaken(ctx: Context, slot: Int) {
        if (slot !in 0..3) return
        DoseGuard.record(ctx, slot)
        MedStore.init(ctx)

        val h = hoursFor(slot)
        if (h <= 0) {
            clear(ctx, slot)
            return
        }

        val next = System.currentTimeMillis() + h * 3_600_000L
        prefs(ctx).edit().putLong("next_$slot", next).apply()

        DoseAlarms.scheduleInterval(ctx, slot, next)
        sendToBox(ctx, slot)
    }

    private fun sendToBox(ctx: Context, slot: Int) {
        val remaining = nextDue(ctx, slot) - System.currentTimeMillis()
        if (remaining <= 0) return

        val minutes = Math.ceil(remaining / 60_000.0).toInt().coerceIn(1, 1440)
        BoxRepository.sendSetIn(slot, minutes)
    }

    private fun clear(ctx: Context, slot: Int) {
        if (nextDue(ctx, slot) <= 0L) return

        prefs(ctx).edit().remove("next_$slot").apply()
        DoseAlarms.cancelInterval(ctx, slot)
        BoxRepository.sendSetIn(slot, 0)
    }

    /** بعد تعديل أو حذف أي دواء: نلغي الميعاد الجاي لأي خانة مبقاش فيها دواء "كل X ساعات" */
    fun refresh(ctx: Context) {
        MedStore.init(ctx)
        for (slot in 0..3) if (hoursFor(slot) <= 0) clear(ctx, slot)
    }

    /** أول ما الصندوق يتصل: نبعتله المواعيد الجاية المحفوظة (عشان لو اتفصل أو اتطفى) */
    fun syncAll(ctx: Context) {
        MedStore.init(ctx)

        for (slot in 0..3) {
            if (hoursFor(slot) <= 0) {
                clear(ctx, slot)
            } else if (nextDue(ctx, slot) > System.currentTimeMillis()) {
                sendToBox(ctx, slot)
            }
        }
    }

    /** بعد إعادة تشغيل الموبايل: نرجّع منبّهات الموبايل */
    fun rescheduleAlarms(ctx: Context) {
        MedStore.init(ctx)

        for (slot in 0..3) {
            val at = nextDue(ctx, slot)
            if (hoursFor(slot) > 0 && at > System.currentTimeMillis()) DoseAlarms.scheduleInterval(ctx, slot, at)
        }
    }
}
