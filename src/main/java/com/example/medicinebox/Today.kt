package com.example.medicinebox

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/** 7.7 — شاشة "النهارده": خط زمني واحد لكل جرعات اليوم، وتأكيد الجرعة بالسحب. */

private enum class TStatus { TAKEN, MISSED, PENDING, UPCOMING }

@Composable
fun TodayScreen(state: UiState, vm: MainViewModel, onClose: () -> Unit) {
    val k = LocalKhafagy.current
    val ctx = LocalContext.current
    val stag = remember { StaggerState() }
    var dgText by remember { mutableStateOf<String?>(null) }
    var dgIndex by remember { mutableStateOf(0) }
    var sxFor by remember { mutableStateOf<Int?>(null) }

    BackHandler { onClose() }
    MedStore.init(ctx)

    val today = remember { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) }
    val todays = state.history.filter { it.date == today }
    val times = state.slots.take(4).map { it.hour to it.minute }
    val order = (0 until state.doseCount.coerceAtMost(state.slots.size)).sortedBy { state.slots[it].hour * 60 + state.slots[it].minute }
    val nowMin = remember(state.boxTime, state.pending) {
        val c = TravelMode.calendar(ctx)
        c.get(java.util.Calendar.HOUR_OF_DAY) * 60 + c.get(java.util.Calendar.MINUTE)
    }

    fun statusOf(i: Int): TStatus {
        val h = todays.firstOrNull { it.dose == i + 1 }
        return when {
            h != null && h.taken -> TStatus.TAKEN
            h != null -> TStatus.MISSED
            state.pending.getOrElse(i) { false } -> TStatus.PENDING
            else -> TStatus.UPCOMING
        }
    }

    fun tryConfirm(i: Int) {
        val conflict = DoseGuard.check(ctx, i, times)
        if (conflict != null) {
            dgIndex = i
            dgText = DoseGuard.describe(ctx, conflict)
        } else {
            vm.confirm(i); Celebrate.onConfirmed(ctx)
        }
    }

    Box(Modifier.fillMaxSize().background(k.bg).statusBarsPadding().smoothEnter()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.today_title), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = k.text)
                    Text(stringResource(R.string.today_hint), fontSize = 13.sp, color = k.muted)
                }
                KTextButton(onClick = onClose) { Text(stringResource(R.string.action_close), color = k.accent) }
            }

            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)
            ) {
                itemsIndexed(order) { pos, i ->
                    val st = statusOf(i)
                    val slot = state.slots[i]
                    val dot = when (st) {
                        TStatus.TAKEN -> k.gold
                        TStatus.MISSED -> Color(0xFFC0392B)
                        TStatus.PENDING -> k.accent
                        TStatus.UPCOMING -> k.line
                    }
                    Staggered(pos, stag) {
                        Row(Modifier.fillMaxWidth()) {
                            // العمود الزمني: نقطة + خط
                            Column(Modifier.width(28.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                                Spacer(Modifier.height(18.dp))
                                Box(Modifier.size(14.dp).clip(CircleShape).background(dot))
                                if (pos < order.size - 1) {
                                    Box(Modifier.width(2.dp).height(110.dp).background(k.line))
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            KCard(Modifier.weight(1f).padding(bottom = 12.dp)) {
                                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon24(R.drawable.ic_clock, k.accent)
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            "%02d:%02d".format(slot.hour, slot.minute),
                                            fontSize = 20.sp, fontWeight = FontWeight.Bold, color = k.text,
                                            modifier = Modifier.weight(1f)
                                        )
                                        val (label, col) = when (st) {
                                            TStatus.TAKEN -> R.string.today_taken to k.gold
                                            TStatus.MISSED -> R.string.today_missed to Color(0xFFC0392B)
                                            TStatus.PENDING -> R.string.today_pending to k.accent
                                            TStatus.UPCOMING ->
                                                (if (slot.hour * 60 + slot.minute < nowMin) R.string.today_nodata else R.string.today_upcoming) to k.muted
                                        }
                                        Text(stringResource(label), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = col)
                                    }
                                    val names = MedStore.namesForSlot(i)
                                    Text(
                                        if (names.isBlank()) stringResource(R.string.today_no_meds) else names,
                                        fontSize = 14.sp, color = k.ink2
                                    )
                                    if (st == TStatus.TAKEN) {
                                        KTextButton(onClick = { sxFor = i }) {
                                            Text(stringResource(R.string.sx_btn), color = k.accent, fontSize = 13.sp)
                                        }
                                    }
                                    if (st == TStatus.PENDING) {
                                        SwipeToConfirm(stringResource(R.string.today_swipe)) { tryConfirm(i) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    sxFor?.let { i ->
        SymptomDialog(MedStore.namesForSlot(i)) { sxFor = null }
    }

    dgText?.let { txt ->
        AlertDialog(
            onDismissRequest = { dgText = null },
            title = { Text(stringResource(R.string.dg_title), color = k.text, fontWeight = FontWeight.Bold) },
            text = { Text(txt, color = k.ink2) },
            confirmButton = {
                KTextButton(onClick = { dgText = null; vm.confirm(dgIndex); Celebrate.onConfirmed(ctx) }) {
                    Text(stringResource(R.string.dg_take_anyway), color = k.gold)
                }
            },
            dismissButton = {
                KTextButton(onClick = { dgText = null }) { Text(stringResource(R.string.dg_cancel), color = k.accent) }
            },
            containerColor = k.surface
        )
    }
}

@Composable
private fun Icon24(res: Int, tint: Color) {
    androidx.compose.material3.Icon(painterResource(res), null, tint = tint, modifier = Modifier.size(20.dp))
}

/** شريط سحب: اسحب المقبض لحد الآخر (٧٥٪ على الأقل) عشان تأكد الجرعة. بيراعي اتجاه RTL. */
@Composable
private fun SwipeToConfirm(label: String, onConfirmed: () -> Unit) {
    val k = LocalKhafagy.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var widthPx by remember { mutableStateOf(0) }
    var dragPx by remember { mutableStateOf(0f) }
    val thumb = 48.dp
    val thumbPx = with(androidx.compose.ui.platform.LocalDensity.current) { thumb.toPx() }
    val maxDrag = (widthPx - thumbPx).coerceAtLeast(1f)

    Box(
        Modifier
            .fillMaxWidth()
            .height(thumb)
            .clip(RoundedCornerShape(24.dp))
            .background(k.accentSoft)
            .onSizeChanged { widthPx = it.width }
    ) {
        Text(
            label, color = k.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.align(Alignment.Center)
        )
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset { IntOffset(dragPx.roundToInt(), 0) }
                .size(thumb)
                .clip(CircleShape)
                .background(k.accent)
                .pointerInput(rtl, maxDrag) {
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            if (dragPx >= maxDrag * 0.75f) onConfirmed()
                            dragPx = 0f
                        },
                        onDragCancel = { dragPx = 0f }
                    ) { change, delta ->
                        change.consume()
                        // في RTL الـ offset الموجب بيروح يمين، والبداية على اليمين: السحب لليسار = تقدّم
                        val d = if (rtl) -delta else delta
                        dragPx = (dragPx + d).coerceIn(0f, maxDrag)
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            androidx.compose.material3.Icon(painterResource(R.drawable.ic_check), null, tint = k.onAccent, modifier = Modifier.size(22.dp))
        }
    }
}
