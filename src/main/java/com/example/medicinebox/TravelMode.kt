package com.example.medicinebox

import android.content.Context
import java.util.Calendar
import java.util.TimeZone

/**
 * وضع السفر: مواعيد الجرعات بتفضل بتوقيت بلدك (الافتراضي بيتبع توقيت الموبايل).
 * لما المنطقة الزمنية تتغير، بنسألك مرة واحدة تختار.
 */
object TravelMode {
    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences("khafagy_travel", Context.MODE_PRIVATE)

    /** true = مواعيد الجرعات بتوقيت بلدك مهما سافرت */
    fun keepHome(ctx: Context) = prefs(ctx).getBoolean("keep_home", false)
    fun setKeepHome(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean("keep_home", v).apply()
        if (v && homeZoneId(ctx).isNullOrBlank()) prefs(ctx).edit().putString("home_tz", TimeZone.getDefault().id).apply()
        DoseAlarms.scheduleAll(ctx)
    }

    fun homeZoneId(ctx: Context): String? = prefs(ctx).getString("home_tz", null)

    /** المنطقة اللي بنحسب بيها ميعاد الجرعة */
    fun zone(ctx: Context): TimeZone =
        if (keepHome(ctx)) homeZoneId(ctx)?.let { TimeZone.getTimeZone(it) } ?: TimeZone.getDefault() else TimeZone.getDefault()

    fun calendar(ctx: Context): Calendar = Calendar.getInstance(zone(ctx))

    fun askOnChange(ctx: Context) = prefs(ctx).getBoolean("ask", true)
    fun setAskOnChange(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("ask", v).apply()

    /** بيتنادى لما المنطقة الزمنية تتغير (TIMEZONE_CHANGED) */
    fun onZoneChanged(ctx: Context) {
        val p = prefs(ctx)
        val now = TimeZone.getDefault().id
        val last = p.getString("last_tz", null)
        p.edit().putString("last_tz", now).apply()
        if (last == null || last == now) return

        if (p.getString("home_tz", null).isNullOrBlank()) p.edit().putString("home_tz", last).apply()
        if (askOnChange(ctx) && Notifier.canNotify(ctx)) {
            Notifier.notifyInfo(ctx, 3201, ctx.tr(R.string.tv_notif_title), ctx.tr(R.string.tv_notif_text))
        }
    }

    /** بيسجّل المنطقة الحالية أول مرة */
    fun init(ctx: Context) {
        val p = prefs(ctx)
        if (p.getString("last_tz", null) == null) p.edit().putString("last_tz", TimeZone.getDefault().id).apply()
    }
}
