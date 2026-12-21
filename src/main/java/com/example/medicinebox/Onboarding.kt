package com.example.medicinebox

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// ======================= شاشات التعريف (6.1) =======================

object OnboardStore {
    private const val PREFS = "khafagy_ui"
    private const val KEY = "onboard_done"

    var done by mutableStateOf(true)   // true لحد ما نقرا القيمة، عشان ما تلمعش
        private set

    fun load(ctx: Context) {
        done = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    }

    fun finish(ctx: Context) {
        done = true
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, true).apply()
    }
}

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val k = LocalKhafagy.current
    var page by rememberSaveable { mutableStateOf(0) }
    val stag = remember(page) { StaggerState() }

    val pages = listOf(
        Triple(R.drawable.ic_pill, R.string.ob_1_title, R.string.ob_1_text),
        Triple(R.drawable.ic_bluetooth, R.string.ob_2_title, R.string.ob_2_text),
        Triple(R.drawable.ic_clock, R.string.ob_3_title, R.string.ob_3_text),
        Triple(R.drawable.ic_plus, R.string.ob_4_title, R.string.ob_4_text)
    )
    val last = page == pages.lastIndex
    BackHandler(enabled = page > 0) { page-- }

    Box(
        Modifier.fillMaxSize().background(k.bg)
            .pointerInput(Unit) { detectTapGestures { } }
            .smoothEnter()
            .statusBarsPadding().navigationBarsPadding()
    ) {
        Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (!last) Text(
                    stringResource(R.string.ob_skip), color = k.muted, fontSize = 14.sp,
                    modifier = Modifier.sfxClickable { onDone() }.padding(8.dp)
                )
            }
            Column(
                Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                val (icon, title, text) = pages[page]
                Staggered(0, stag) {
                    Box(Modifier.size(120.dp).clip(CircleShape).background(k.surface2), contentAlignment = Alignment.Center) {
                        KIcon(icon, k.gold, 56.dp)
                    }
                }
                Staggered(1, stag) {
                    Text(
                        stringResource(title), color = k.text, fontWeight = FontWeight.Bold, fontSize = 24.sp,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 28.dp, bottom = 12.dp)
                    )
                }
                Staggered(2, stag) {
                    Text(
                        stringResource(text), color = k.muted, fontSize = 16.sp, lineHeight = 24.sp,
                        textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 20.dp)) {
                repeat(pages.size) { i ->
                    Box(Modifier.size(if (i == page) 10.dp else 8.dp).clip(CircleShape).background(if (i == page) k.gold else k.line))
                }
            }
            PrimaryButton(
                text = stringResource(if (last) R.string.ob_start else R.string.ob_next),
                onClick = { if (last) onDone() else page++ },
                modifier = Modifier.fillMaxWidth(),
                gold = true
            )
        }
    }
}

// ======================= الحالات الفاضية (6.6) =======================

@Composable
fun EmptyState(icon: Int, title: String, hint: String? = null, modifier: Modifier = Modifier) {
    val k = LocalKhafagy.current
    Column(
        modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(Modifier.size(84.dp).clip(CircleShape).background(k.surface2), contentAlignment = Alignment.Center) {
            KIcon(icon, k.gold, 38.dp)
        }
        Text(title, color = k.text, fontWeight = FontWeight.Bold, fontSize = 16.sp, textAlign = TextAlign.Center)
        if (hint != null) Text(hint, color = k.muted, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

// ======================= قراءة صوتية للجرعة (6.3) =======================

object Voice {
    private const val PREFS = "khafagy_ui"
    private const val KEY = "voice"

    fun enabled(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun set(ctx: Context, v: Boolean) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, v).apply()
    }

    private var tts: TextToSpeech? = null

    /** بينطق الجملة بلغة التطبيق لو الموبايل عنده صوت للغة دي. لو مفيش، بيسكت. */
    fun say(ctx: Context, text: String) {
        if (!enabled(ctx)) return
        val app = ctx.applicationContext
        runCatching {
            var engine: TextToSpeech? = null
            engine = TextToSpeech(app) { status ->
                val e = engine
                if (status != TextToSpeech.SUCCESS || e == null) { e?.shutdown(); return@TextToSpeech }
                val loc = Locale.forLanguageTag(LangStore.current(app).tag)
                val r = e.setLanguage(loc)
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) { e.shutdown(); return@TextToSpeech }
                e.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) { e.shutdown() }
                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) { e.shutdown() }
                })
                e.speak(text, TextToSpeech.QUEUE_FLUSH, null, "khafagy_dose")
            }
            tts = engine
        }
    }
}
