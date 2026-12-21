package com.example.medicinebox

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import kotlin.math.abs
import kotlin.math.roundToInt

data class NavItem(
    val label: String,
    val icon: Int,
    val badge: Int = 0
)

/**
 * شريط تنقّل عايم بأيقونات خطية.
 * [position] هو مكان الصفحة الحالية كرقم عشري (يعني بيتحرك مع السحب)،
 * فالكبسولة بتتحرك مع إصبعك مش بس بعد ما تسيب.
 */
@Composable
fun FloatingNavBar(
    items: List<NavItem>,
    position: () -> Float,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val k = LocalKhafagy.current
    val gap = 2.dp
    val current = position()

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = k.nav,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, k.line)
    ) {
        BoxWithConstraints(Modifier.padding(6.dp)) {
            val itemW = (maxWidth - gap * (items.size - 1)) / items.size

            // الكبسولة اللي تحت التبويب النشط
            Box(
                Modifier
                    .offset { IntOffset(((itemW + gap).toPx() * position()).roundToInt(), 0) }
                    .width(itemW)
                    .height(54.dp)
                    .background(k.accentSoft, RoundedCornerShape(22.dp))
            )

            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                items.forEachIndexed { i, item ->
                    NavTab(
                        item = item,
                        closeness = (1f - abs(current - i)).coerceIn(0f, 1f),
                        modifier = Modifier.weight(1f),
                        onClick = { onSelect(i) }
                    )
                }
            }
        }
    }
}

@Composable
private fun NavTab(
    item: NavItem,
    closeness: Float,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val k = LocalKhafagy.current
    val tint = lerp(k.ink2, k.accent, closeness)

    Column(
        modifier = modifier
            .height(54.dp)
            .clip(RoundedCornerShape(22.dp))
            .sfxClickable(role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(item.icon),
                contentDescription = null,
                tint = tint,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer {
                        val sc = 1f + 0.12f * closeness
                        scaleX = sc
                        scaleY = sc
                    }
            )

            if (item.badge > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 9.dp, y = (-6).dp)
                        .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                        .background(k.gold, CircleShape)
                        .border(2.dp, k.nav, CircleShape)
                        .padding(horizontal = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = item.badge.toString(),
                        color = k.onGold,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(Modifier.height(3.dp))

        Text(
            text = item.label,
            color = tint,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
