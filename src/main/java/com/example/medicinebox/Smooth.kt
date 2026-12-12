package com.example.medicinebox

import androidx.compose.animation.core.Animatable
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
