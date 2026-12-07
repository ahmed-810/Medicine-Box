package com.example.medicinebox

import android.content.Context
import android.net.Uri
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView

/** بيفتكر لو فيديو البداية اتعرض قبل كده (بيظهر أول مرة بس). */
object IntroStore {
    private const val PREFS = "khafagy_ui"
    private const val KEY = "intro_seen"

    fun seen(context: Context): Boolean =
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY, false)

    fun markSeen(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, true)
            .apply()
    }
}

/**
 * فيديو البداية بالصوت. بيتقفل لوحده لما يخلص، أو لو لمست الشاشة (تخطّي).
 * [onFinished] بيتنادى مرة واحدة بس.
 */
@Composable
fun IntroVideo(visible: Boolean, onFinished: () -> Unit, modifier: Modifier = Modifier) {
    var finished by remember { mutableStateOf(false) }

    fun finish() {
        if (!finished) {
            finished = true
            onFinished()
        }
    }

    val k = LocalKhafagy.current
    val videoRes = if (k.isDark) R.raw.khafagy_intro_dark else R.raw.khafagy_intro_light

    AnimatedVisibility(
        visible = visible,
        exit = fadeOut(tween(400)),
        modifier = modifier
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(if (k.isDark) Color.Black else k.bg)
                .clipToBounds()
                .pointerInput(Unit) { detectTapGestures { finish() } },
            contentAlignment = Alignment.Center
        ) {
            // الفيديو طولي 9:16. بنملّا الشاشة بيه، وأي زيادة بسيطة بتتقص من الأطراف
            val w = maxOf(maxWidth, maxHeight * 9f / 16f)

            AndroidView(
                modifier = Modifier.requiredSize(w, w * 16f / 9f),
                factory = { c ->
                    VideoView(c).apply {
                        setVideoURI(Uri.parse("android.resource://${c.packageName}/$videoRes"))
                        setOnPreparedListener { mp ->
                            mp.isLooping = false
                            start()
                        }
                        setOnCompletionListener { finish() }
                        setOnErrorListener { _, _, _ ->
                            finish()
                            true
                        }
                    }
                },
                onRelease = { it.stopPlayback() }
            )
        }
    }
}
