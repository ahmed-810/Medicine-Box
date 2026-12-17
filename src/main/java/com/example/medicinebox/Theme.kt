package com.example.medicinebox

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// ======================= اختيار الوضع (تلقائي / نهاري / ليلي) =======================

enum class ThemeMode(val key: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark")
}

/** يحفظ اختيار المستخدم ويرجعه عند فتح التطبيق. */
object ThemeStore {
    private const val PREFS = "khafagy_ui"
    private const val KEY = "theme_mode"

    var mode by mutableStateOf(ThemeMode.SYSTEM)
        private set

    /** الوضع المحفوظ من غير ما نغيّر الحالة (بنحتاجه بدري قبل ما الشاشة تتبني). */
    fun saved(context: Context): ThemeMode {
        val v = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
        return ThemeMode.entries.firstOrNull { it.key == v } ?: ThemeMode.SYSTEM
    }

    fun load(context: Context) {
        val saved = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
        mode = ThemeMode.entries.firstOrNull { it.key == saved } ?: ThemeMode.SYSTEM
    }

    fun set(context: Context, value: ThemeMode) {
        mode = value
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, value.key)
            .apply()

        // الويدجت تتبع نفس الوضع (نهاري / ليلي)
        KhafagyWidgets.updateAll(context)
        EmergencyWidget.updateAll(context)
    }
}

// ======================= ألوان خفاجي (كحلي + دهبي) =======================

@Immutable
class KhafagyColors(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val text: Color,
    val ink2: Color,
    val muted: Color,
    val line: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val gold: Color,
    val onGold: Color,
    val pendingBg: Color,
    val nav: Color,
    val veil: Color,
    val wordInk: Color,
    val wordInk2: Color,
    val shine: Color,
    val navyA: Color,
    val navyB: Color,
    val logoWord: Color
)

val LightPalette = KhafagyColors(
    isDark = false,
    bg = Color(0xFFF4F6FB),
    surface = Color(0xFFFFFFFF),
    surface2 = Color(0xFFE8ECF5),
    text = Color(0xFF0C1A38),
    ink2 = Color(0xFF38466A),
    muted = Color(0xFF5A6684),
    line = Color(0xFFDDE3EF),
    accent = Color(0xFF0D2A5E),
    accentSoft = Color(0x170D2A5E),
    onAccent = Color(0xFFFFFFFF),
    gold = Color(0xFFC9A24A),
    onGold = Color(0xFF0C1A38),
    pendingBg = Color(0xFFFBF1D8),
    nav = Color(0xFFFFFFFF),
    veil = Color(0xEBF4F6FB),
    wordInk = Color(0xFF0D2A5E),
    wordInk2 = Color(0xFF1B4392),
    shine = Color(0xF2FFFFFF),
    navyA = Color(0xFF17408C),
    navyB = Color(0xFF0D2A5E),
    logoWord = Color(0xFF0D2A5E)
)

val DarkPalette = KhafagyColors(
    isDark = true,
    bg = Color(0xFF0A1226),
    surface = Color(0xFF111B34),
    surface2 = Color(0xFF17233F),
    text = Color(0xFFEAF0FB),
    ink2 = Color(0xFFC1CCE3),
    muted = Color(0xFF8F9CBA),
    line = Color(0xFF1C2849),
    accent = Color(0xFFE2BD6A),
    accentSoft = Color(0x24E2BD6A),
    onAccent = Color(0xFF14233F),
    gold = Color(0xFFD4AF5A),
    onGold = Color(0xFF0C1A38),
    pendingBg = Color(0xFF2B2718),
    nav = Color(0xFF111B34),
    veil = Color(0xEB0A1226),
    wordInk = Color(0xFFCFDCF8),
    wordInk2 = Color(0xFFEEF3FF),
    shine = Color(0xF2FFDE8C),
    navyA = Color(0xFF3A70CC),
    navyB = Color(0xFF234A9A),
    logoWord = Color(0xFFD4DEF6)
)

val LocalKhafagy = staticCompositionLocalOf { LightPalette }

private val LightScheme = lightColorScheme(
    primary = Color(0xFF0D2A5E),
    onPrimary = Color.White,
    secondary = Color(0xFFC9A24A),
    onSecondary = Color(0xFF0C1A38),
    background = Color(0xFFF4F6FB),
    onBackground = Color(0xFF0C1A38),
    surface = Color.White,
    onSurface = Color(0xFF0C1A38),
    surfaceVariant = Color(0xFFE8ECF5),
    onSurfaceVariant = Color(0xFF38466A),
    primaryContainer = Color(0xFFFBF1D8),
    onPrimaryContainer = Color(0xFF0C1A38),
    outline = Color(0xFFDDE3EF),
    outlineVariant = Color(0xFFDDE3EF)
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFE2BD6A),
    onPrimary = Color(0xFF14233F),
    secondary = Color(0xFFD4AF5A),
    onSecondary = Color(0xFF0C1A38),
    background = Color(0xFF0A1226),
    onBackground = Color(0xFFEAF0FB),
    surface = Color(0xFF111B34),
    onSurface = Color(0xFFEAF0FB),
    surfaceVariant = Color(0xFF17233F),
    onSurfaceVariant = Color(0xFFC1CCE3),
    primaryContainer = Color(0xFF2B2718),
    onPrimaryContainer = Color(0xFFF1D98A),
    outline = Color(0xFF1C2849),
    outlineVariant = Color(0xFF1C2849)
)

@Composable
fun KhafagyTheme(content: @Composable () -> Unit) {
    val dark = when (ThemeStore.mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val base = androidx.compose.ui.platform.LocalDensity.current
    val density = if (SeniorStore.on) androidx.compose.ui.unit.Density(base.density, base.fontScale * 1.3f) else base

    CompositionLocalProvider(
        LocalKhafagy provides (if (dark) DarkPalette else LightPalette),
        androidx.compose.ui.platform.LocalDensity provides density
    ) {
        MaterialTheme(
            colorScheme = if (dark) DarkScheme else LightScheme,
            content = content
        )
    }
}
