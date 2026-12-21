package com.example.medicinebox

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import androidx.compose.foundation.clickable
import androidx.compose.ui.composed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * أصوات البراند (6.5): خشخشة علبة الدوا ونغمات جرس.
 * مؤثرات واجهة بس (تأكيد، حفظ، حذف، نجاح، خطأ، اتصال، سويتش، نقرة).
 * منبّه الجرعة وتنبيه مقدّم الرعاية والصندوق بيستخدموا ملفاتهم من قنوات الإشعارات (BoxRepository).
 * الصوت مش بديل عن الشاشة: كل حدث ليه رسالة مرئية كمان.
 * الأصوات بتتبع وضع الصامت في الموبايل.
 */
object Sfx {
    private const val PREFS = "khafagy_ui"
    private const val KEY = "sfx"

    var enabled by mutableStateOf(true)
        private set

    fun load(ctx: Context) {
        enabled = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)
    }

    fun set(ctx: Context, v: Boolean) {
        enabled = v
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, v).apply()
    }

    private var pool: SoundPool? = null
    private val ids = HashMap<Int, Int>()
    private val ready = HashSet<Int>()
    private var wasConnected = false

    private fun ensure(ctx: Context): SoundPool {
        pool?.let { return it }
        val p = SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            ).build()
        p.setOnLoadCompleteListener { _, sampleId, status -> if (status == 0) ready.add(sampleId) }
        pool = p
        return p
    }

    private fun play(ctx: Context, res: Int) {
        if (!enabled) return
        runCatching {
            val app = ctx.applicationContext
            val p = ensure(app)
            val id = ids.getOrPut(res) { p.load(app, res, 1) }
            if (id in ready) p.play(id, 1f, 1f, 1, 0, 1f)
        }
    }

    /** بيحمّل الأصوات من بدري عشان أول تشغيل ما يتأخرش */
    fun preload(ctx: Context) {
        runCatching {
            val app = ctx.applicationContext
            val p = ensure(app)
            listOf(
                R.raw.sfx_confirm, R.raw.sfx_startup, R.raw.sfx_connected, R.raw.sfx_save, R.raw.sfx_delete,
                R.raw.sfx_success, R.raw.sfx_error, R.raw.sfx_toggle, R.raw.sfx_click
            ).forEach { r -> ids.getOrPut(r) { p.load(app, r, 1) } }
        }
    }

    fun confirm(ctx: Context) = play(ctx, R.raw.sfx_confirm)
    fun startup(ctx: Context) = play(ctx, R.raw.sfx_startup)
    fun saved(ctx: Context) = play(ctx, R.raw.sfx_save)
    fun deleted(ctx: Context) = play(ctx, R.raw.sfx_delete)
    fun success(ctx: Context) = play(ctx, R.raw.sfx_success)
    fun error(ctx: Context) = play(ctx, R.raw.sfx_error)
    fun toggle(ctx: Context) = play(ctx, R.raw.sfx_toggle)
    fun click(ctx: Context) = play(ctx, R.raw.sfx_click)

    /** بيشغّل صوت الاتصال لما الصندوق يتوصل (مرة لكل اتصال، مش كل مرة تفتح الشاشة) */
    fun onConnection(ctx: Context, connected: Boolean) {
        if (connected && !wasConnected) play(ctx, R.raw.sfx_connected)
        wasConnected = connected
    }
}

// ===== تغطية الصوت على كل الشاشات (قاعدة: أي ميزة جديدة تتطبق على كل حاجة بتنفع) =====

/** بديل لـ clickable: بيشغّل صوت النقر (بيحترم مفتاح الأصوات في الإعدادات) */
fun androidx.compose.ui.Modifier.sfxClickable(
    enabled: Boolean = true,
    role: androidx.compose.ui.semantics.Role? = null,
    onClick: () -> Unit
): androidx.compose.ui.Modifier = this.composed {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    this.clickable(enabled = enabled, role = role) { Sfx.click(ctx); onClick() }
}

/** بديل لـ TextButton بصوت نقر */
@androidx.compose.runtime.Composable
fun KTextButton(
    onClick: () -> Unit,
    modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier,
    enabled: Boolean = true,
    content: @androidx.compose.runtime.Composable androidx.compose.foundation.layout.RowScope.() -> Unit
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.material3.TextButton(
        onClick = { Sfx.click(ctx); onClick() },
        modifier = modifier,
        enabled = enabled,
        content = content
    )
}
