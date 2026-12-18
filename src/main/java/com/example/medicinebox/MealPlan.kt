package com.example.medicinebox

import android.content.Context

/**
 * مواعيد مرنة مع الوجبات: بتحدد ميعاد الفطار والغدا والعشا، وتربط كل جرعة بوجبة (قبلها أو بعدها بـ X دقيقة).
 * لما تغيّر ميعاد وجبة، ميعاد الجرعة بيتحسب ويتبعت للصندوق (SETTIME). لو الصندوق مش متصل بيتبعت أول ما يتصل.
 */
object MealPlan {
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("khafagy_meals", Context.MODE_PRIVATE)

    private val DEFAULT_MEALS = intArrayOf(8 * 60, 14 * 60, 20 * 60)

    fun enabled(ctx: Context) = prefs(ctx).getBoolean("on", false)
    fun setEnabled(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean("on", v).apply(); if (v) apply(ctx) }

    /** ميعاد الوجبة (0 فطار، 1 غدا، 2 عشا) بالدقايق من نص الليل */
    fun mealMinutes(ctx: Context, meal: Int): Int = prefs(ctx).getInt("meal_$meal", DEFAULT_MEALS[meal.coerceIn(0, 2)])
    fun setMeal(ctx: Context, meal: Int, minutes: Int) { prefs(ctx).edit().putInt("meal_$meal", minutes).apply(); apply(ctx) }

    /** الوجبة المربوطة بالجرعة (0..3): -1 = ثابتة، غير كده 0..2 */
    fun link(ctx: Context, slot: Int): Int = prefs(ctx).getInt("link_$slot", -1)
    fun setLink(ctx: Context, slot: Int, meal: Int) { prefs(ctx).edit().putInt("link_$slot", meal).apply(); apply(ctx) }

    /** الفرق بالدقايق عن الوجبة (سالب = قبلها) */
    fun offset(ctx: Context, slot: Int): Int = prefs(ctx).getInt("off_$slot", 30)
    fun setOffset(ctx: Context, slot: Int, minutes: Int) { prefs(ctx).edit().putInt("off_$slot", minutes).apply(); apply(ctx) }

    /** ميعاد الجرعة المحسوب بالدقايق، أو null لو مش مربوطة */
    fun slotMinutes(ctx: Context, slot: Int): Int? {
        val l = link(ctx, slot)
        if (!enabled(ctx) || l !in 0..2) return null
        return ((mealMinutes(ctx, l) + offset(ctx, slot)) % 1440 + 1440) % 1440
    }

    /** يبعت مواعيد الجرعات المربوطة للصندوق (أو يأجّلها لحد الاتصال). */
    fun apply(ctx: Context) {
        if (!enabled(ctx)) return
        if (!BoxRepository.isConnectedNow()) { prefs(ctx).edit().putBoolean("dirty", true).apply(); return }
        for (slot in 0..3) {
            val m = slotMinutes(ctx, slot) ?: continue
            BoxRepository.setTime(slot + 1, m / 60, m % 60)
        }
        prefs(ctx).edit().putBoolean("dirty", false).apply()
    }

    /** بيتنادى لما الصندوق يتصل ويبعت STATUS */
    fun onStatus(ctx: Context) {
        if (prefs(ctx).getBoolean("dirty", false)) apply(ctx)
    }
}
