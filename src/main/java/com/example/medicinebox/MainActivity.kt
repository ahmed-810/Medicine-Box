package com.example.medicinebox

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()
        ThemeStore.load(this)

        setContent {
            KhafagyTheme {
                // واجهة عربية من اليمين لليسار
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    val k = LocalKhafagy.current

                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = k.bg,
                        contentColor = k.text
                    ) {
                        App()
                    }
                }
            }
        }
    }
}

fun missingPermissions(context: android.content.Context): List<String> {
    val needed = mutableListOf<String>()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        needed += Manifest.permission.BLUETOOTH_CONNECT
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        needed += Manifest.permission.POST_NOTIFICATIONS
    }

    return needed.filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }
}

fun formatTime(hour: Int, minute: Int): String = "%02d:%02d".format(hour, minute)

private val PageTitles = listOf("الرئيسية", "المواعيد", "السجل", "الإعدادات")

@Composable
fun App(vm: MainViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val k = LocalKhafagy.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { PageTitles.size })

    var hasPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val btGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            result[Manifest.permission.BLUETOOTH_CONNECT] == true
        hasPermission = btGranted
        if (btGranted) vm.loadDevices()
    }

    val requestPermission = {
        val missing = missingPermissions(context)
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }

    // نطلب إذن البلوتوث وإذن الإشعارات مرة واحدة عند فتح التطبيق
    LaunchedEffect(Unit) {
        requestPermission()
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) vm.loadDevices()
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.clearMessage()
        }
    }

    // لون أيقونات شريط الحالة حسب الوضع اللي المستخدم اختاره
    val view = LocalView.current
    val dark = k.isDark
    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    val bottomPad = 112.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val pendingCount = state.pending.take(state.doseCount).count { it }

    val navItems = listOf(
        NavItem(PageTitles[0], R.drawable.ic_home, badge = pendingCount),
        NavItem(PageTitles[1], R.drawable.ic_clock),
        NavItem(PageTitles[2], R.drawable.ic_history),
        NavItem(PageTitles[3], R.drawable.ic_settings)
    )

    Box(Modifier.fillMaxSize().background(k.bg)) {
        Column(Modifier.fillMaxSize()) {
            AppHeader(page = pagerState.currentPage)

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f),
                pageSpacing = 12.dp
            ) { page ->
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            // الصفحة اللي بتطلع بتخفت وتصغر شوية، والداخلة بتكبر
                            val offset = ((pagerState.currentPage - page) +
                                pagerState.currentPageOffsetFraction).absoluteValue
                            val f = offset.coerceIn(0f, 1f)
                            alpha = 1f - 0.5f * f
                            val sc = 1f - 0.04f * f
                            scaleX = sc
                            scaleY = sc
                        }
                ) {
                    when (page) {
                        0 -> HomeScreen(state, hasPermission, { requestPermission() }, vm, bottomPad)
                        1 -> ScheduleScreen(state, vm, bottomPad)
                        2 -> HistoryScreen(state, vm, bottomPad)
                        else -> SettingsScreen(bottomPad)
                    }
                }
            }
        }

        // تدرّج خفيف تحت الشريط عشان المحتوى ما يتقطعش فجأة
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(120.dp)
                .background(
                    Brush.verticalGradient(listOf(k.bg.copy(alpha = 0f), k.bg))
                )
        )

        FloatingNavBar(
            items = navItems,
            position = { pagerState.currentPage + pagerState.currentPageOffsetFraction },
            onSelect = { i -> scope.launch { pagerState.animateScrollToPage(i) } },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 88.dp)
        )

        // شاشة اللوجو: بتظهر وقت الاتصال وتحميل بيانات الصندوق
        LoaderHost(loading = state.connecting || state.loading)
    }
}

// ======================= الهيدر =======================

@Composable
fun AppHeader(page: Int) {
    val k = LocalKhafagy.current
    val context = LocalContext.current

    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .height(60.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Crossfade(targetState = page == 0, label = "headerTitle") { home ->
            if (home) {
                Wordmark()
            } else {
                Text(
                    text = PageTitles[page],
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.text
                )
            }
        }

        IconButton(
            onClick = {
                ThemeStore.set(context, if (k.isDark) ThemeMode.LIGHT else ThemeMode.DARK)
            }
        ) {
            Icon(
                painter = painterResource(if (k.isDark) R.drawable.ic_sun else R.drawable.ic_moon),
                contentDescription = if (k.isDark) "الوضع النهاري" else "الوضع الليلي",
                tint = k.ink2,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

// ======================= عناصر مشتركة =======================

@Composable
private fun KCard(
    modifier: Modifier = Modifier,
    container: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val k = LocalKhafagy.current

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = container ?: k.surface),
        border = BorderStroke(1.dp, k.line),
        content = content
    )
}

@Composable
private fun KIcon(res: Int, tint: Color, size: Dp = 20.dp) {
    Icon(
        painter = painterResource(res),
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(size)
    )
}

@Composable
private fun IconBadge(res: Int, background: Color, tint: Color) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(background),
        contentAlignment = Alignment.Center
    ) {
        KIcon(res, tint, 22.dp)
    }
}

@Composable
private fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    gold: Boolean = false
) {
    val k = LocalKhafagy.current

    Button(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (gold) k.gold else k.accent,
            contentColor = if (gold) k.onGold else k.onAccent
        )
    ) {
        if (icon != null) {
            KIcon(icon, if (gold) k.onGold else k.onAccent, 18.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val k = LocalKhafagy.current

    OutlinedButton(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, k.accent),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = k.accent)
    ) {
        Text(text, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun NotConnected(text: String) {
    val k = LocalKhafagy.current

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            LogoMark(size = 120.dp)
            Spacer(Modifier.height(12.dp))
            Text(text, color = k.muted, fontSize = 15.sp)
        }
    }
}

private fun pagePadding(bottom: Dp) = PaddingValues(start = 16.dp, top = 8.dp, end = 16.dp, bottom = bottom)

// ======================= الرئيسية =======================

@Composable
fun HomeScreen(
    state: UiState,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    vm: MainViewModel,
    bottomPad: Dp
) {
    val k = LocalKhafagy.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = pagePadding(bottomPad),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (state.connected) k.gold else k.muted)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (state.connected) "متصل: ${state.deviceName ?: ""}" else "غير متصل",
                        color = k.muted,
                        fontSize = 13.sp
                    )
                }

                if (state.connected) {
                    TextButton(onClick = { vm.disconnect() }) {
                        Text("قطع الاتصال", color = k.accent, fontSize = 13.sp)
                    }
                }
            }
        }

        if (!state.connected) {
            item {
                ConnectCard(state, hasPermission, onRequestPermission, vm)
            }
        } else {
            item {
                Text(
                    "الجرعات اليوم",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.text
                )
            }

            items(state.doseCount) { i ->
                DoseCard(
                    index = i,
                    slot = state.slots[i],
                    pending = state.pending[i],
                    onConfirm = { vm.confirm(i) }
                )
            }
        }
    }
}

@Composable
fun ConnectCard(
    state: UiState,
    hasPermission: Boolean,
    onRequestPermission: () -> Unit,
    vm: MainViewModel
) {
    val k = LocalKhafagy.current

    KCard {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                LogoMark(size = 120.dp)
            }

            Text(
                "الاتصال بالصندوق",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = k.text
            )

            when {
                !hasPermission -> {
                    Text("محتاج إذن البلوتوث عشان نقدر نتصل بالصندوق.", color = k.muted)
                    PrimaryButton(
                        text = "السماح بالبلوتوث",
                        onClick = onRequestPermission,
                        icon = R.drawable.ic_bluetooth,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                state.connecting -> {
                    Text("جاري الاتصال...", color = k.muted)
                }

                state.devices.isEmpty() -> {
                    Text(
                        "مفيش أجهزة مقترنة. اقرن HC-05 من إعدادات بلوتوث الموبايل (الباسورد غالبًا 1234 أو 0000) ثم اضغط تحديث.",
                        color = k.muted
                    )
                    SecondaryButton(
                        text = "تحديث",
                        onClick = { vm.loadDevices() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                else -> {
                    Text("اختار الجهاز:", color = k.muted)
                    state.devices.forEach { device ->
                        PrimaryButton(
                            text = "${device.name}  (${device.address})",
                            onClick = { vm.connect(device) },
                            icon = R.drawable.ic_bluetooth,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    TextButton(onClick = { vm.loadDevices() }) {
                        Text("تحديث القائمة", color = k.accent)
                    }
                }
            }
        }
    }
}

@Composable
fun DoseCard(index: Int, slot: DoseSlot, pending: Boolean, onConfirm: () -> Unit) {
    val k = LocalKhafagy.current

    KCard(container = if (pending) k.pendingBg else k.surface) {
        Column(Modifier.padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconBadge(
                    res = R.drawable.ic_pill,
                    background = if (pending) k.gold else k.accentSoft,
                    tint = if (pending) k.onGold else k.accent
                )

                Spacer(Modifier.width(12.dp))

                Column(Modifier.weight(1f)) {
                    Text(
                        "الجرعة ${index + 1}",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = k.text
                    )
                    Text(
                        if (pending) "حان الموعد، في انتظار التأكيد" else "لا توجد جرعة معلقة",
                        fontSize = 13.sp,
                        color = k.muted
                    )
                }

                Text(
                    formatTime(slot.hour, slot.minute),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.accent
                )
            }

            if (pending) {
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    text = "تأكيد أخذ الجرعة",
                    onClick = onConfirm,
                    icon = R.drawable.ic_check,
                    gold = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

// ======================= المواعيد =======================

@Composable
fun ScheduleScreen(state: UiState, vm: MainViewModel, bottomPad: Dp) {
    val context = LocalContext.current
    val k = LocalKhafagy.current

    if (!state.connected) {
        NotConnected("اتصل بالصندوق أولًا من تاب الرئيسية")
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = pagePadding(bottomPad),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            KCard {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        "ساعة الصندوق",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = k.text
                    )

                    Text(
                        state.boxTime ?: "—",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = k.accent
                    )

                    Text(
                        "لو الساعة مش مظبوطة، اضغط الزر وهتتضبط على وقت موبايلك.",
                        fontSize = 13.sp,
                        color = k.muted
                    )

                    PrimaryButton(
                        text = "ضبط ساعة الصندوق على وقت الموبايل",
                        onClick = { vm.syncClock() },
                        icon = R.drawable.ic_refresh,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            KCard {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "عدد الجرعات يوميًا",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        color = k.text
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (1..4).forEach { n ->
                            val selected = state.doseCount == n

                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (selected) k.accent else k.surface2)
                                    .clickable { vm.setCount(n) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    "$n",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (selected) k.onAccent else k.text
                                )
                            }
                        }
                    }
                }
            }
        }

        items(state.doseCount) { i ->
            val slot = state.slots[i]

            KCard {
                Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconBadge(R.drawable.ic_pill, k.accentSoft, k.accent)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                "الجرعة ${i + 1}",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = k.text
                            )
                            Text(
                                formatTime(slot.hour, slot.minute),
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = k.accent
                            )
                        }
                    }

                    SecondaryButton(
                        text = "تعديل الوقت",
                        onClick = {
                            TimePickerDialog(
                                context,
                                { _, hour, minute -> vm.setTime(i + 1, hour, minute) },
                                slot.hour,
                                slot.minute,
                                true
                            ).show()
                        }
                    )
                }
            }
        }
    }
}

// ======================= السجل =======================

@Composable
fun HistoryScreen(state: UiState, vm: MainViewModel, bottomPad: Dp) {
    val k = LocalKhafagy.current

    if (!state.connected) {
        NotConnected("اتصل بالصندوق أولًا من تاب الرئيسية")
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = pagePadding(bottomPad),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "آخر 7 أيام",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.text
                )

                TextButton(onClick = { vm.refreshHistory() }) {
                    KIcon(R.drawable.ic_refresh, k.accent, 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("تحديث", color = k.accent)
                }
            }
        }

        if (state.history.isEmpty()) {
            item {
                Text("لا يوجد سجل لسه", color = k.muted)
            }
        } else {
            items(state.history) { h ->
                KCard {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconBadge(
                            res = if (h.taken) R.drawable.ic_check else R.drawable.ic_x,
                            background = if (h.taken) k.gold else k.surface2,
                            tint = if (h.taken) k.onGold else k.muted
                        )

                        Spacer(Modifier.width(12.dp))

                        Column(Modifier.weight(1f)) {
                            Text(
                                "الجرعة ${h.dose}",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = k.text
                            )
                            Text(
                                if (h.taken) "تم" else "فائتة",
                                fontSize = 13.sp,
                                color = k.muted
                            )
                        }

                        Text("${h.date}  ${h.time}", fontSize = 13.sp, color = k.muted)
                    }
                }
            }
        }
    }
}

// ======================= الإعدادات =======================

@Composable
fun SettingsScreen(bottomPad: Dp) {
    val k = LocalKhafagy.current
    val context = LocalContext.current
    val mode = ThemeStore.mode

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = pagePadding(bottomPad),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "المظهر",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.text
                )
                Text(
                    "اختار الوضع اللي يريّحك. «تلقائي» بيمشي مع إعداد جهازك.",
                    fontSize = 13.sp,
                    color = k.muted
                )
            }
        }

        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                ThemeOption(
                    mode = ThemeMode.SYSTEM,
                    label = "تلقائي",
                    selected = mode == ThemeMode.SYSTEM,
                    modifier = Modifier.weight(1f)
                ) { ThemeStore.set(context, ThemeMode.SYSTEM) }

                ThemeOption(
                    mode = ThemeMode.LIGHT,
                    label = "نهاري",
                    selected = mode == ThemeMode.LIGHT,
                    modifier = Modifier.weight(1f)
                ) { ThemeStore.set(context, ThemeMode.LIGHT) }

                ThemeOption(
                    mode = ThemeMode.DARK,
                    label = "ليلي",
                    selected = mode == ThemeMode.DARK,
                    modifier = Modifier.weight(1f)
                ) { ThemeStore.set(context, ThemeMode.DARK) }
            }
        }

        item {
            Column(
                Modifier.fillMaxWidth().padding(top = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Wordmark(width = 130.dp)
                Text("صندوق الدواء الذكي", fontSize = 13.sp, color = k.muted)
            }
        }
    }
}

@Composable
private fun ThemeOption(
    mode: ThemeMode,
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val k = LocalKhafagy.current
    val shape = RoundedCornerShape(20.dp)

    Column(
        modifier = modifier
            .clip(shape)
            .background(k.surface)
            .border(2.dp, if (selected) k.accent else Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val thumbShape = RoundedCornerShape(12.dp)

        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(thumbShape)
                .border(1.dp, k.line, thumbShape)
        ) {
            when (mode) {
                ThemeMode.LIGHT -> ThumbPreview(dark = false)
                ThemeMode.DARK -> ThumbPreview(dark = true)
                ThemeMode.SYSTEM -> {
                    ThumbPreview(dark = true)
                    Box(Modifier.fillMaxSize().clip(DiagonalHalf)) {
                        ThumbPreview(dark = false)
                    }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = k.text)
            if (selected) {
                Spacer(Modifier.width(4.dp))
                KIcon(R.drawable.ic_check, k.accent, 14.dp)
            }
        }
    }
}

private val DiagonalHalf = GenericShape { size, _ ->
    moveTo(0f, 0f)
    lineTo(size.width * 0.6f, 0f)
    lineTo(size.width * 0.4f, size.height)
    lineTo(0f, size.height)
    close()
}

@Composable
private fun ThumbPreview(dark: Boolean) {
    val bg = if (dark) Color(0xFF0A1226) else Color(0xFFF4F6FB)
    val strong = if (dark) Color(0xFFE2BD6A) else Color(0xFF0D2A5E)
    val soft = if (dark) Color(0xFF1C2849) else Color(0xFFDDE3EF)
    val card = if (dark) Color(0xFF111B34) else Color.White

    Box(Modifier.fillMaxSize().background(bg)) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(0.6f)
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(strong)
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(soft)
            )
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(soft)
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(14.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(card)
            )
        }
    }
}
