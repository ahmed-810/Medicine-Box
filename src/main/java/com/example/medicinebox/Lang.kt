package com.example.medicinebox

import android.app.Activity
import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.annotation.StringRes
import java.util.Locale

// ======================= لغة التطبيق (عربي / English) =======================

enum class AppLang(val key: String, val tag: String) {
    AR("ar", "ar"),
    EN("en", "en")
}

/**
 * يحفظ لغة التطبيق اللي المستخدم اختارها (الافتراضي عربي).
 * اللغة بتتطبق على الشاشات والإشعارات ورسائل التطبيق، وكمان بتبدّل
 * اسم التطبيق اللي على الشاشة الرئيسية للموبايل.
 */
object LangStore {
    private const val PREFS = "khafagy_ui"
    private const val KEY = "app_lang"
    private const val PENDING = "launcher_name_pending"

    // أسماء الـ activity-alias في AndroidManifest.xml (كل واحد باسم تطبيق مختلف)
    private const val ALIAS_AR = "com.example.medicinebox.LauncherAr"
    private const val ALIAS_EN = "com.example.medicinebox.LauncherEn"

    private var cached: AppLang? = null

    fun current(context: Context): AppLang {
        cached?.let { return it }

        val saved = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)

        val lang = AppLang.entries.firstOrNull { it.key == saved } ?: AppLang.AR
        cached = lang
        return lang
    }

    /** يرجّع Context بلغة التطبيق المختارة (للـ Activity والإشعارات). */
    fun wrap(base: Context): Context {
        val locale = Locale.forLanguageTag(current(base).tag)
        Locale.setDefault(locale)

        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)

        return base.createConfigurationContext(config)
    }

    /**
     * يغيّر اللغة ويعيد رسم الشاشة فورًا. اسم الأيقونة مابيتبدّلش هنا،
     * لأن تعطيل أيقونة التشغيل والتطبيق مفتوح ممكن يقفله. بيتبدّل لما
     * المستخدم يسيب التطبيق (شوف [syncLauncherName]).
     */
    fun set(activity: Activity, lang: AppLang) {
        if (current(activity) == lang) return

        val app = activity.applicationContext

        app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, lang.key)
            .putBoolean(PENDING, true)
            .apply()

        cached = lang

        Notifier.createChannels(app)   // يحدّث أسماء قنوات الإشعارات باللغة الجديدة
        KhafagyWidgets.updateAll(app)  // والويدجت بنفس اللغة

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // أندرويد 13+: نبلّغ النظام بلغة التطبيق (بتتعمل منه إعادة رسم تلقائية)
            // عشان رسائل النظام زي الأذونات تعرض اسم التطبيق بنفس اللغة
            applySystemLocale(activity)
        } else {
            activity.recreate()
        }
    }

    /** أندرويد 13+: يخلّي لغة التطبيق عند النظام = اللغة المختارة هنا. */
    fun applySystemLocale(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        runCatching {
            val lm = context.getSystemService(LocaleManager::class.java)
            val want = current(context).tag
            if (lm.applicationLocales.toLanguageTags() != want) {
                lm.applicationLocales = LocaleList.forLanguageTags(want)
            }
        }
    }

    /**
     * بيتنادى لما التطبيق يروح للخلفية: لو اللغة اتغيّرت، يبدّل اسم الأيقونة
     * على الشاشة الرئيسية. الموبايل ممكن ياخد كام ثانية عشان يحدّث الاسم.
     */
    fun syncLauncherName(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(PENDING, false)) return

        applyLauncherName(app, current(app))
        prefs.edit().putBoolean(PENDING, false).apply()
    }

    /** بيفعّل الـ alias اللي اسمه باللغة المطلوبة (من الـ manifest) ويقفل التاني. */
    private fun applyLauncherName(context: Context, lang: AppLang) {
        val pm = context.packageManager
        val ar = ComponentName(context.packageName, ALIAS_AR)
        val en = ComponentName(context.packageName, ALIAS_EN)

        val on = if (lang == AppLang.AR) ar else en
        val off = if (lang == AppLang.AR) en else ar

        runCatching {
            pm.setComponentEnabledSetting(
                on,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP
            )
            pm.setComponentEnabledSetting(
                off,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.DONT_KILL_APP
            )
        }
    }
}

/** نص من الـ strings بلغة التطبيق المختارة (للأماكن اللي برّه Compose). */
fun Context.tr(@StringRes id: Int, vararg args: Any): String =
    LangStore.wrap(this).getString(id, *args)
