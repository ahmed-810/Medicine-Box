package com.example.medicinebox

import android.content.Context

/** تحذير الجرعة المزدوجة: نفس الدواء (أو نفس المادة الفعالة) اتاخد في جرعة تانية من وقت قصير. */
object DoseGuard {

    class Conflict(val medName: String, val otherName: String, val minutesAgo: Int, val windowHours: Int)

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("khafagy_taken", Context.MODE_PRIVATE)

    /** بيتنادى لما أي جرعة (0..3) تتاخد */
    fun record(ctx: Context, slot: Int) {
        if (slot !in 0..3) return
        prefs(ctx).edit().putLong("last_$slot", System.currentTimeMillis()).apply()
    }

    private fun lastTaken(ctx: Context, slot: Int) = prefs(ctx).getLong("last_$slot", 0L)

    private fun keyOf(m: Medicine): String =
        (m.ingredient.ifBlank { m.name }).trim().lowercase()

    /**
     * الفاصل المجدول بين جرعات نفس الدواء بالساعات (من مواعيد الخانات اللي فيها الدواء).
     * لو الدواء في خانة واحدة بس، الفاصل 24 ساعة.
     */
    private fun spacingHours(m: Medicine, slotTimes: List<Pair<Int, Int>>): Int {
        if (m.schedType == SCHED_EVERY_HOURS) return m.intervalHours.coerceIn(1, 24)
        val key = keyOf(m)
        val mins = MedStore.items.filter { it.slot in 0..3 && keyOf(it) == key }
            .map { it.slot }.distinct()
            .mapNotNull { slotTimes.getOrNull(it)?.let { t -> t.first * 60 + t.second } }
            .sorted()
        if (mins.size < 2) return 24
        var gap = 24 * 60 - mins.last() + mins.first()
        for (i in 1 until mins.size) gap = minOf(gap, mins[i] - mins[i - 1])
        return (gap / 60).coerceIn(1, 24)
    }

    /**
     * هل تأكيد جرعة الخانة [slot] دلوقتي ممكن يبقى جرعة مزدوجة؟
     * القاعدة: نفس الدواء/المادة الفعالة اتاخد في خانة تانية من أقل من نص الفاصل المجدول بين جرعاته.
     * ده تنبيه فقط، والقرار النهائي للمستخدم (والدكتور هو المرجع في المواعيد).
     */
    fun check(ctx: Context, slot: Int, slots: List<Pair<Int, Int>>): Conflict? {
        MedStore.init(ctx)
        val today = MedStore.epochDay()
        val mine = MedStore.forSlot(slot).filter { it.isActiveOn(today) }
        if (mine.isEmpty()) return null
        val now = System.currentTimeMillis()

        for (other in 0..3) {
            if (other == slot) continue
            val t = lastTaken(ctx, other)
            if (t <= 0L) continue
            val minutesAgo = ((now - t) / 60000L).toInt()
            if (minutesAgo < 0) continue
            val theirs = MedStore.forSlot(other).filter { it.isActiveOn(today) }
            for (a in mine) for (b in theirs) {
                if (keyOf(a) != keyOf(b)) continue
                val window = (spacingHours(a, slots) / 2).coerceAtLeast(1)
                if (minutesAgo < window * 60) return Conflict(a.name, b.name, minutesAgo, window)
            }
        }
        return null
    }

    fun describe(ctx: Context, c: Conflict): String {
        val ago = if (c.minutesAgo >= 60) ctx.tr(R.string.dg_ago_h, (c.minutesAgo / 60).toString(), (c.minutesAgo % 60).toString())
                  else ctx.tr(R.string.dg_ago_m, c.minutesAgo.toString())
        return ctx.tr(R.string.dg_text, c.medName, ago)
    }
}
