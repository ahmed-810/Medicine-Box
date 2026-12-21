package com.example.medicinebox

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.RemoteViews
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** بيفتح بطاقة الطوارئ فوق شاشة القفل (من الإشعار أو الويدجت). */
class EmergencyActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LangStore.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ThemeStore.load(this)
        setContent {
            KhafagyTheme { EmergencyCardScreen(onClose = { finish() }) }
        }
    }

    companion object {
        fun pending(ctx: Context): PendingIntent {
            val i = Intent(ctx, EmergencyActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(ctx, 7, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}

@Composable
private fun EmergencyCardScreen(onClose: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current

    fun line(res: Int, key: String): String? =
        EmergencyStore.get(ctx, key).takeIf { it.isNotBlank() }?.let { ctx.getString(res, it) }

    val lines = listOfNotNull(
        line(R.string.x_em_l_name, "name"),
        line(R.string.x_em_l_blood, "blood"),
        line(R.string.x_em_l_allergy, "allergies"),
        line(R.string.x_em_l_cond, "conditions")
    )
    val cname = EmergencyStore.get(ctx, "cname")
    val cphone = EmergencyStore.get(ctx, "cphone")

    Box(
        Modifier.fillMaxSize().background(Color(0x99000000)).sfxClickable { onClose() },
        contentAlignment = Alignment.Center
    ) {
        KCard(Modifier.padding(24.dp).clickable(enabled = false) {}) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.x_em_title), color = k.gold, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                if (lines.isEmpty() && cphone.isBlank()) {
                    Text(stringResource(R.string.x_em_empty), color = k.muted, fontSize = 14.sp)
                }
                lines.forEach { Text(it, color = k.text, fontSize = 16.sp) }
                if (cname.isNotBlank() || cphone.isNotBlank()) {
                    Text(ctx.getString(R.string.x_em_l_contact, "$cname $cphone".trim()), color = k.text, fontSize = 16.sp)
                }
                if (cphone.isNotBlank()) {
                    Text(
                        stringResource(R.string.x_em_call), color = k.gold, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                        modifier = Modifier.sfxClickable {
                            ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + cphone.filter { it.isDigit() || it == '+' }))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    )
                }
                Text(
                    stringResource(R.string.x_em_open_app), color = k.muted, fontSize = 13.sp,
                    modifier = Modifier.sfxClickable {
                        ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                        onClose()
                    }
                )
            }
        }
    }
}

/** ويدجت صغير للطوارئ (شاشة رئيسية، ولو الموبايل بيدعم ويدجت شاشة القفل يظهر هناك كمان). */
class EmergencyWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        appWidgetIds.forEach { appWidgetManager.updateAppWidget(it, views(context)) }
    }

    companion object {
        private fun views(ctx: Context): RemoteViews {
            val v = RemoteViews(ctx.packageName, R.layout.widget_emergency)
            v.setTextViewText(R.id.w_title, ctx.tr(R.string.x_em_title))
            val name = EmergencyStore.get(ctx, "name")
            v.setTextViewText(R.id.w_sub, if (name.isBlank()) ctx.tr(R.string.x_em_widget_tap) else ctx.tr(R.string.x_em_widget_tap_name, name))
            v.setOnClickPendingIntent(R.id.w_root, EmergencyActivity.pending(ctx))

            // لو المستخدم اختار نهاري أو ليلي من إعدادات التطبيق، الودجت تتبعه. "تلقائي" بيتبع الموبايل (من الموارد).
            val forced = when (ThemeStore.saved(ctx)) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> null
            }
            if (forced != null) {
                v.setInt(R.id.w_root, "setBackgroundResource", if (forced) R.drawable.widget_emg_blue else R.drawable.widget_bg_light)
                v.setTextColor(R.id.w_title, if (forced) 0xFFE2BD6A.toInt() else 0xFF0C1A38.toInt())
                v.setTextColor(R.id.w_sub, if (forced) 0xFFF3DFA6.toInt() else 0xFF0D2A5E.toInt())
            }
            return v
        }

        fun updateAll(ctx: Context) {
            runCatching {
                val c = ctx.applicationContext
                val mgr = AppWidgetManager.getInstance(c)
                val ids = mgr.getAppWidgetIds(ComponentName(c, EmergencyWidget::class.java))
                ids.forEach { mgr.updateAppWidget(it, views(c)) }
            }
        }
    }
}
