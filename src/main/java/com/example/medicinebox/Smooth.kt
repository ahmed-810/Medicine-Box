package com.example.medicinebox

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * قاعدة المشروع: أي شاشة أو صفحة جديدة لازم تدخل بنعومة.
 *  1) حط `.smoothEnter()` على الجذر بتاع الشاشة (دخول بتلاشي + رفعة خفيفة).
 *  2) لف كروت الشاشة بـ `Staggered(index, stag)` عشان تظهر واحد ورا التاني
 *     (`val stag = remember { StaggerState() }`).
 */
@Composable
fun Modifier.smoothEnter(): Modifier {
    val p = remember { Animatable(0f) }
    LaunchedEffect(Unit) { p.animateTo(1f, tween(300)) }

    return this.graphicsLayer {
        alpha = p.value
        translationY = (1f - p.value) * 18.dp.toPx()
    }
}

/** كارت هيكلي (Skeleton) بيظهر مكان المحتوى وهو بيتحمّل، بدل شاشة فاضية أو نص "جاري التحميل" */
@Composable
fun SkeletonCard(lines: Int = 3) {
    val k = LocalKhafagy.current
    val pulse = rememberInfiniteTransition(label = "skeleton")
    val a by pulse.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            androidx.compose.animation.core.tween(900, easing = LinearEasing),
            RepeatMode.Reverse
        ),
        label = "skeletonAlpha"
    )

    KCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(lines) { i ->
                Box(
                    Modifier
                        .fillMaxWidth(if (i == 0) 0.45f else if (i == lines - 1) 0.7f else 1f)
                        .height(if (i == 0) 16.dp else 12.dp)
                        .background(k.line.copy(alpha = a), RoundedCornerShape(8.dp))
                )
            }
        }
    }
}
