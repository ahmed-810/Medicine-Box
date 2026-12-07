package com.example.medicinebox

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

private const val TAU = 6.2831855f
private const val DEG_TO_RAD = 0.017453292f

/** لمعة ذهبية هادية للوضع الليلي (نفس حركة النهاري). */
private val DarkGoldShine = Color(0xFFFFC21F)

private val GoldBar = Brush.horizontalGradient(
    listOf(Color(0xFFB88F3A), Color(0xFFECCA7C), Color(0xFFB88F3A))
)
private val GoldLogo = Brush.linearGradient(
    listOf(Color(0xFFB88F3A), Color(0xFFECCA7C), Color(0xFFB88F3A), Color(0xFFD9B25E))
)

/** لو المستخدم قفل الأنيميشن من إعدادات الموبايل، الحركة بتقف. */
@Composable
fun rememberAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    return remember {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
        scale != 0f
    }
}

// ======================= طبقة قناع بلون وتدرج ولمعة =======================

private fun sheenBrush(w: Float, h: Float, p: Float, color: Color, halfFrac: Float = 0.22f): Brush {
    val cx = (-0.5f + 2f * p) * w
    val half = halfFrac * w
    return Brush.linearGradient(
        colorStops = arrayOf(
            0f to color.copy(alpha = 0f),
            0.5f to color,
            1f to color.copy(alpha = 0f)
        ),
        start = Offset(cx - half, 0f),
        end = Offset(cx + half, h * 0.35f)
    )
}

/** هالة دهبية بتتمدد حوالين شكل الحروف نفسه (مش مستطيل) وبتنبض مع اللمعة. */
@Composable
private fun GlowHalo(resId: Int, sheen: (() -> Float)?, modifier: Modifier = Modifier) {
    val s = sheen ?: return
    for ((sc, peak) in listOf(1.14f to 0.18f, 1.08f to 0.30f, 1.03f to 0.5f)) {
        Image(
            painter = painterResource(resId),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            colorFilter = ColorFilter.tint(Color(0xFFFFC94D)),
            modifier = modifier.graphicsLayer {
                val p = s()
                alpha = if (p > 0f && p < 1f) sin(p * 3.1415927f) * peak else 0f
                scaleX = sc
                scaleY = sc
            }
        )
    }
}

/**
 * يرسم صورة PNG (سودا + شفافية) كقناع، ويلوّنها بالـ brush،
 * وفوقها لمعة بتعدّي لما [sheen] يرجّع قيمة بين 0 و 1.
 */
@Composable
private fun MaskLayer(
    resId: Int,
    brush: Brush,
    modifier: Modifier = Modifier,
    sheenColor: Color = Color.White,
    sheen: (() -> Float)? = null,
    glow: Boolean = false
) {
    Image(
        painter = painterResource(resId),
        contentDescription = null,
        contentScale = ContentScale.FillBounds,
        modifier = modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(brush = brush, blendMode = BlendMode.SrcAtop)
                val p = sheen?.invoke()
                if (p != null && p > 0f && p < 1f) {
                    if (glow) {
                        // وضع ليلي: الذهب بيسطع فعلاً (إضافة ضوء) بدل شريط مسطّح
                        val pulse = sin(p * 3.1415927f)
                        drawRect(
                            brush = sheenBrush(size.width, size.height, p, Color(0xFFFFC94D).copy(alpha = 0.8f * pulse)),
                            blendMode = BlendMode.SrcAtop
                        )
                        drawRect(
                            brush = sheenBrush(size.width, size.height, p, Color(0xFFFFF4C8).copy(alpha = 0.95f * pulse)),
                            blendMode = BlendMode.SrcAtop
                        )
                        drawRect(
                            color = Color(0xFFFFB92E).copy(alpha = 0.40f * pulse),
                            blendMode = BlendMode.SrcAtop
                        )
                    } else {
                        drawRect(
                            brush = sheenBrush(
                            size.width, size.height, p, sheenColor,
                            if (sheenColor == DarkGoldShine) 0.34f else 0.22f
                        ),
                            blendMode = BlendMode.SrcAtop
                        )
                    }
                }
            }
    )
}

// ======================= اسم Khafagy بخط اللوجو + لمعة كل شوية =======================

@Composable
fun Wordmark(modifier: Modifier = Modifier, width: Dp = 116.dp) {
    val k = LocalKhafagy.current
    val animate = rememberAnimationsEnabled()
    val transition = rememberInfiniteTransition(label = "wordmark")
    val cycle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(5200, easing = LinearEasing)),
        label = "wordmarkSheen"
    )
    // اللمعة بتعدّي في آخر 28% من الدورة، والباقي ثابت
    val sheen: () -> Float = {
        if (animate) ((cycle - (if (k.isDark) 0.64f else 0.72f)) / (if (k.isDark) 0.36f else 0.28f)).coerceIn(0f, 1f) else 0f
    }

    Box(modifier.width(width).aspectRatio(726f / 288f)) {
        MaskLayer(
            resId = R.drawable.wm_text,
            brush = Brush.verticalGradient(listOf(k.wordInk2, k.wordInk)),
            modifier = Modifier.fillMaxSize(),
            sheenColor = if (k.isDark) DarkGoldShine else k.shine,
            sheen = sheen
        )
        MaskLayer(
            resId = R.drawable.wm_swoosh,
            brush = GoldBar,
            modifier = Modifier.fillMaxSize(),
            sheenColor = if (k.isDark) DarkGoldShine else k.shine,
            sheen = sheen,
            glow = false
        )
    }
}

// ======================= اللوجو كامل (طبقات بتتلوّن حسب الوضع) =======================

@Composable
fun LogoMark(
    modifier: Modifier = Modifier,
    size: Dp = 160.dp,
    sheen: (() -> Float)? = null
) {
    val k = LocalKhafagy.current

    Box(modifier.size(size)) {
        MaskLayer(
            resId = R.drawable.lg_navy_top,
            brush = Brush.linearGradient(listOf(k.navyA, k.navyB)),
            modifier = Modifier.fillMaxSize()
        )
        MaskLayer(
            resId = R.drawable.lg_navy_bot,
            brush = SolidColor(k.logoWord),
            modifier = Modifier.fillMaxSize()
        )
        MaskLayer(
            resId = R.drawable.lg_gold,
            brush = GoldLogo,
            modifier = Modifier.fillMaxSize(),
            sheenColor = if (k.isDark) DarkGoldShine else Color(0xF2FFFAE1),
            sheen = sheen,
            glow = false
        )
    }
}

// ======================= شاشة التحميل =======================

private const val LOADER_SHOW_DELAY = 150L   // التحميل السريع ما يوميّضش
private const val LOADER_MIN_VISIBLE = 700L  // لو ظهرت، تفضل وقت كافي

/**
 * حطها مرة واحدة فوق الشاشة كلها. لما [loading] تبقى true بتظهر شاشة اللوجو،
 * وبتفضل تلف لحد ما [loading] ترجع false.
 */
@Composable
fun LoaderHost(loading: Boolean, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(false) }
    var shownAt by remember { mutableLongStateOf(0L) }

    LaunchedEffect(loading) {
        if (loading) {
            delay(LOADER_SHOW_DELAY)
            shownAt = SystemClock.elapsedRealtime()
            shown = true
        } else if (shown) {
            val left = LOADER_MIN_VISIBLE - (SystemClock.elapsedRealtime() - shownAt)
            if (left > 0) delay(left)
            shown = false
        }
    }

    AnimatedVisibility(
        visible = shown,
        enter = fadeIn(tween(250)),
        exit = fadeOut(tween(280)),
        modifier = modifier
    ) {
        LoaderOverlay()
    }
}

/** شاشة أول فتح: نفس شكل التحميل بالظبط، وبتختفي لما [visible] تبقى false. */
@Composable
fun StartupLoader(visible: Boolean, modifier: Modifier = Modifier) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(0)),
        exit = fadeOut(tween(350)),
        modifier = modifier
    ) {
        LoaderOverlay()
    }
}

@Composable
private fun LoaderOverlay() {
    val k = LocalKhafagy.current
    val animate = rememberAnimationsEnabled()
    val transition = rememberInfiniteTransition(label = "loader")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
        label = "phase"
    )
    val breathe by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(1200, easing = FastOutSlowInEasing),
            RepeatMode.Reverse
        ),
        label = "breathe"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(k.veil)
            .pointerInput(Unit) { detectTapGestures { } },   // يمنع اللمس وراها
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(300.dp), contentAlignment = Alignment.Center) {
            // هالة دهبية بتنبض
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                val gold = Color(0xFFE2BD6A)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            gold.copy(alpha = 0.30f * breathe),
                            gold.copy(alpha = 0f)
                        ),
                        center = center,
                        radius = r
                    ),
                    radius = r * (0.9f + 0.1f * breathe),
                    center = center
                )
            }

            Box(
                Modifier
                    .size(200.dp)
                    .graphicsLayer {
                        translationY = if (animate) sin(phase * TAU) * 4.dp.toPx() else 0f
                    }
            ) {
                LogoMark(
                    size = 200.dp,
                    sheen = {
                        if (animate) ((phase - 0.5f) / 0.5f).coerceIn(0f, 1f) else 0f
                    }
                )

                if (animate) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawOrbit(phase)
                        drawSparkle(phase)
                    }
                }
            }
        }
    }
}

/** لمعة دهبية بتلف على الحلقة حوالين الـ K، زي الفيديو. */
private fun DrawScope.drawOrbit(phase: Float) {
    val s = size.width / 512f
    val c = Offset(254f * s, 240f * s)
    val rx = 171f * s
    val ry = 51.6f * s
    val rot = -20f * DEG_TO_RAD
    val cr = cos(rot)
    val sr = sin(rot)

    fun pt(theta: Float): Offset {
        val x = rx * cos(theta)
        val y = ry * sin(theta)
        return Offset(c.x + x * cr - y * sr, c.y + x * sr + y * cr)
    }

    val head = phase * TAU
    val trail = 1.3f
    val steps = 28
    var prev = pt(head - trail)

    for (i in 1..steps) {
        val f = i / steps.toFloat()
        val cur = pt(head - trail * (1f - f))
        val a = f * f

        drawLine(
            color = Color(0xFFFFD978).copy(alpha = 0.22f * a),
            start = prev,
            end = cur,
            strokeWidth = (3f + 9f * f) * s,
            cap = StrokeCap.Round
        )
        drawLine(
            color = Color(0xFFFFE7A6).copy(alpha = 0.9f * a),
            start = prev,
            end = cur,
            strokeWidth = (1f + 3f * f) * s,
            cap = StrokeCap.Round
        )
        prev = cur
    }

    drawCircle(color = Color(0x55FFD978), radius = 7f * s, center = prev)
    drawCircle(color = Color(0xFFFFFBE8), radius = 3f * s, center = prev)
}

/** نجمة صغيرة بتلمع على التاج مرة كل دورة. */
private fun DrawScope.drawSparkle(phase: Float) {
    val t = (phase - 0.6f) / 0.3f
    if (t <= 0f || t >= 1f) return

    val s = size.width / 512f
    val amp = sin(t * 3.1415927f)
    val r = 17f * s * amp
    val a = r * 0.22f
    val c = Offset(310f * s, 55f * s)

    val star = Path().apply {
        moveTo(c.x, c.y - r)
        lineTo(c.x + a, c.y - a)
        lineTo(c.x + r, c.y)
        lineTo(c.x + a, c.y + a)
        lineTo(c.x, c.y + r)
        lineTo(c.x - a, c.y + a)
        lineTo(c.x - r, c.y)
        lineTo(c.x - a, c.y - a)
        close()
    }
    drawPath(path = star, color = Color(0xFFFFF8DC).copy(alpha = amp))
}
