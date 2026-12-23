package com.example.medicinebox

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.app.NotificationManager
import androidx.compose.runtime.mutableIntStateOf
import androidx.core.app.ActivityCompat
import android.provider.Settings
import android.content.Intent
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import android.widget.Toast
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.runtime.key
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
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

class MainActivity : androidx.fragment.app.FragmentActivity() {

    // اللغة اللي المستخدم اختارها (عربي أو English) بتتطبق على الشاشة كلها،
    // واتجاه الشاشة (يمين/شمال) بيتغير معاها لوحده
    override fun attachBaseContext(newBase: Context) {
        val wrapped = LangStore.wrap(newBase)

        // لو المستخدم اختار نهاري/ليلي من الإعدادات، موارد الألوان (خلفية البداية)
        // تتبعه هو مش وضع الموبايل، عشان ما يظهرش الوضع التاني ثانية في الأول
        val mode = ThemeStore.saved(newBase)
        if (mode == ThemeMode.SYSTEM) {
            super.attachBaseContext(wrapped)
        } else {
            val cfg = Configuration(wrapped.resources.configuration)
            val night = if (mode == ThemeMode.DARK) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            cfg.uiMode = (cfg.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            super.attachBaseContext(wrapped.createConfigurationContext(cfg))
        }
    }

    // اسم الأيقونة على الشاشة الرئيسية بيتبدّل لما المستخدم يسيب التطبيق،
    // مش وهو مفتوح (تغيير الأيقونة والتطبيق شغال ممكن يقفله)
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            LangStore.syncLauncherName(applicationContext)
            AppLock.onBackground()
        }
    }

    private val resumeTick = mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        AppLock.onForeground()
        resumeTick.intValue++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // شاشة النظام الأولى بلون وشعار البراند (مفيش خلفية رمادي)، وبعدها
        // بتتسلّم لشاشة اللوجو المتحركة جوه التطبيق من غير ما يبان فرق
        installSplashScreen()
        super.onCreate(savedInstanceState)
        TravelMode.init(this)
        AutoBackup.ensure(this)
        CrashReports.apply(this)

        enableEdgeToEdge()
        ThemeStore.load(this)
        LangStore.applySystemLocale(this)
        AuthStore.load(this)
        SeniorStore.load(this)
        OnboardStore.load(this)
        Sfx.load(this)
        Sfx.preload(this)
        AppLock.load(this)
        EmergencyStore.refresh(this)
        AuthRepo.refresh(this)
        CloudSync.init(this)

        // نحمّل قاعدة الأدوية والتداخلات في الخلفية من أول فتح التطبيق،
        // عشان شاشة "أدويتي" والبحث يلاقوها جاهزة على الموبايلات البطيئة
        val appCtx = applicationContext
        Thread {
            runCatching { DrugDb.load(appCtx); Interactions.load(appCtx) }
        }.apply { priority = Thread.MIN_PRIORITY; isDaemon = true }.start()

        setContent {
            KhafagyTheme {
                val k = LocalKhafagy.current

                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = k.bg,
                    contentColor = k.text
                ) {
                    var booted by rememberSaveable { mutableStateOf(false) }
                    LaunchedEffect(Unit) {
                        if (!booted) {
                            delay(1800)
                            booted = true
                        }
                    }

                    val ctx = LocalContext.current
                    // فيديو البداية بيظهر أول مرة تتفتح فيها التطبيق بس
                    var introDone by rememberSaveable { mutableStateOf(IntroStore.seen(ctx)) }

                    Box(Modifier.fillMaxSize()) {
                        App(startReady = introDone, resumeTick = resumeTick.intValue)
                        StartupLoader(visible = !booted && introDone)
                        IntroVideo(
                            visible = !introDone,
                            onFinished = {
                                IntroStore.markSeen(ctx)
                                introDone = true
                            }
                        )
                        // تسجيل الدخول اختياري: بيظهر بعد الافتتاحية لو Firebase متفعّل
                        // والمستخدم لسه ما دخلش ولا داس Skip
                        if (introDone && booted && AuthRepo.available(ctx) && OnboardStore.done &&
                            !AuthRepo.signedIn && !AuthStore.skipped
                        ) {
                            LoginScreen(onDone = {})
                        }
                        // شاشات التعريف: أول مرة بس، بعد الفيديو
                        if (introDone && booted && !OnboardStore.done) {
                            OnboardingScreen(onDone = { OnboardStore.finish(ctx); Sfx.startup(ctx) })
                        }
                        // المزامنة: بتبدأ لما المستخدم يكون داخل، وبتسأله عن الموافقة أول مرة
                        LaunchedEffect(AuthRepo.signedIn) {
                            if (AuthRepo.signedIn) CloudSync.start(ctx)
                        }
                        if (introDone && booted) SyncDialogs()
                        CelebrateOverlay()
                        // مقدّم الرعاية: الشغل الخلفي للتنبيهات + شاشة متابعة المريض
                        LaunchedEffect(AuthRepo.signedIn) {
                            if (AuthRepo.signedIn) CaregiverWatcher.ensure(ctx) else CaregiverWatcher.cancel(ctx)
                        }
                        if (introDone && booted && AuthRepo.signedIn) {
                            CaregiverUi.viewing?.let { pv ->
                                PatientViewScreen(pv, onClose = { CaregiverUi.viewing = null })
                            }
                        }
                        // قفل التطبيق (فوق كل حاجة)
                        if (introDone && AppLock.locked) LockScreen()
                    }
                }
            }
        }
    }
}

fun missingPermissions(context: Context): List<String> {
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

// أرقام إنجليزي دايمًا (08:00) في اللغتين
fun formatTime(hour: Int, minute: Int): String =
    String.format(java.util.Locale.US, "%02d:%02d", hour, minute)

private const val PageCount = 5

@Composable
private fun pageTitles(): List<String> = listOf(
    stringResource(R.string.tab_home),
    stringResource(R.string.tab_schedule),
    stringResource(R.string.tab_history),
    stringResource(R.string.tab_settings),
    stringResource(R.string.tab_profile)
)

@Composable
fun App(startReady: Boolean = true, resumeTick: Int = 0, vm: MainViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val k = LocalKhafagy.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { PageCount })

    var hasPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
        )
    }

    // لو المستخدم رفض الإذن مرتين، أندرويد بيبطّل يعرض الرسالة. ساعتها الزرار يفتح الإعدادات.
    var blocked by rememberSaveable { mutableStateOf(false) }
    var autoAsked by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val btGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        hasPermission = btGranted
        if (btGranted) {
            blocked = false
            vm.loadDevices()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val act = context as? Activity
            blocked = act == null || !ActivityCompat.shouldShowRequestPermissionRationale(
                act, Manifest.permission.BLUETOOTH_CONNECT
            )
        }
    }

    val openAppSettings = {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", context.packageName, null)
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    val requestPermission = {
        if (blocked) {
            openAppSettings()
        } else {
            val missing = missingPermissions(context)
            if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
        }
    }

    // نطلب الأذونات مرة واحدة بس عند أول فتح (وبعد فيديو أول مرة مش وهو شغال).
    // لو الشاشة اتعمّلها إعادة رسم (تغيير اللغة مثلًا) مانطلبهاش تاني من نفسنا.
    LaunchedEffect(startReady) {
        if (startReady && !autoAsked) {
            autoAsked = true
            requestPermission()
        }
    }

    // لما يرجع من الإعدادات: نتأكد من الإذن من جديد
    LaunchedEffect(resumeTick) {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        hasPermission = granted
        if (granted) blocked = false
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

    val titles = pageTitles()
    var showMeds by rememberSaveable { mutableStateOf(false) }
    var showToday by rememberSaveable { mutableStateOf(false) }
    val navFade = remember { androidx.compose.animation.core.Animatable(1f) }

    val navItems = listOf(
        NavItem(titles[0], R.drawable.ic_home, badge = pendingCount),
        NavItem(titles[1], R.drawable.ic_clock),
        NavItem(titles[2], R.drawable.ic_history),
        NavItem(titles[3], R.drawable.ic_settings),
        NavItem(titles[4], R.drawable.ic_user)
    )

    Box(Modifier.fillMaxSize().background(k.bg)) {
        Column(Modifier.fillMaxSize()) {
            AppHeader(page = pagerState.currentPage, titles = titles)

            HorizontalPager(
                state = pagerState,
                modifier = Modifier.weight(1f).graphicsLayer { alpha = navFade.value },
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
                        0 -> HomeScreen(state, hasPermission, blocked, { requestPermission() }, vm, bottomPad, { showMeds = true }, { showToday = true })
                        1 -> ScheduleScreen(state, vm, bottomPad)
                        2 -> HistoryScreen(state, vm, bottomPad)
                        3 -> SettingsScreen(bottomPad, resumeTick)
                        else -> ProfileScreen(state, vm, bottomPad) { scope.launch { pagerState.animateScrollToPage(3) } }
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
            onSelect = { i ->
                scope.launch {
                    val from = pagerState.currentPage
                    if (kotlin.math.abs(i - from) <= 1) {
                        // صفحة جنب الحالية: انزلاق عادي
                        pagerState.animateScrollToPage(i)
                    } else {
                        // قفزة بعيدة: تخفّي سريع وانتقال مباشر عشان ما نعدّيش على الصفحات اللي في النص
                        navFade.animateTo(0f, tween(90))
                        pagerState.scrollToPage(i)
                        navFade.animateTo(1f, tween(160))
                    }
                }
            },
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

        if (showMeds) {
            MedsScreen(onClose = { showMeds = false })
        }
        if (showToday) {
            TodayScreen(state, vm, onClose = { showToday = false })
        }

        // شاشة اللوجو: بتظهر وقت الاتصال وتحميل بيانات الصندوق
        LoaderHost(loading = state.connecting || state.loading)
    }
}

// ======================= الهيدر =======================

@Composable
fun AppHeader(page: Int, titles: List<String>) {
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
                    text = titles[page],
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
                contentDescription = stringResource(
                    if (k.isDark) R.string.cd_mode_light else R.string.cd_mode_dark
                ),
                tint = k.ink2,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

// ======================= عناصر مشتركة =======================

@Composable
fun KCard(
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
fun KIcon(res: Int, tint: Color, size: Dp = 20.dp) {
    Icon(
        painter = painterResource(res),
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(size)
    )
}

@Composable
fun IconBadge(res: Int, background: Color, tint: Color) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).background(background),
        contentAlignment = Alignment.Center
    ) {
        KIcon(res, tint, 22.dp)
    }
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    gold: Boolean = false,
    sound: Boolean = true
) {
    val k = LocalKhafagy.current
    val sfxCtx = LocalContext.current

    Button(
        onClick = { if (sound) Sfx.click(sfxCtx); onClick() },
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
    val sfxCtx = LocalContext.current

    OutlinedButton(
        onClick = { onClick() },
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
    permissionBlocked: Boolean,
    onRequestPermission: () -> Unit,
    vm: MainViewModel,
    bottomPad: Dp,
    onOpenMeds: () -> Unit = {},
    onOpenToday: () -> Unit = {}
) {
    val k = LocalKhafagy.current

    val stag = remember { StaggerState() }
    val sfxCtx = LocalContext.current
    LaunchedEffect(state.connected) { Sfx.onConnection(sfxCtx, state.connected) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = pagePadding(bottomPad),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
 Staggered(0, stag) {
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
                            .background(if (state.connected) k.gold else if (state.reconnecting) k.accent else k.muted)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (state.connected) {
                            stringResource(R.string.status_connected, state.deviceName ?: "") +
                                (state.batteryPercent?.let { "  •  " + stringResource(R.string.status_battery, it.toString()) } ?: "")
                        } else if (state.reconnecting) {
                            stringResource(
                                R.string.status_reconnecting,
                                state.deviceName ?: "",
                                state.reconnectAttempt.coerceAtLeast(1).toString()
                            )
                        } else {
                            stringResource(R.string.status_disconnected)
                        },
                        color = k.muted,
                        fontSize = 13.sp
                    )
                }

                if (state.connected) {
                    KTextButton(onClick = { vm.disconnect() }) {
                        Text(stringResource(R.string.action_disconnect), color = k.accent, fontSize = 13.sp)
                    }
                }
            }
        }
}

        item {
            Staggered(1, stag) {
                KCard(Modifier.sfxClickable { onOpenMeds() }) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconBadge(R.drawable.ic_pill, k.accentSoft, k.accent)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.meds_title),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = k.text
                            )
                            Text(
                                stringResource(R.string.meds_count, MedStore.items.size.toString()),
                                fontSize = 13.sp,
                                color = k.muted
                            )
                        }
                    }
                }
            }
        }

        item {
            Staggered(2, stag) {
                KCard(Modifier.sfxClickable { onOpenToday() }) {
                    Row(
                        Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconBadge(R.drawable.ic_clock, k.accentSoft, k.accent)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.today_title), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = k.text)
                            Text(stringResource(R.string.today_card_hint), fontSize = 13.sp, color = k.muted)
                        }
                    }
                }
            }
        }

        item {
            Staggered(3, stag) { HomeExtras(state, vm) }
        }

        if (!state.connected) {
            item {
 Staggered(1, stag) {
                ConnectCard(state, hasPermission, permissionBlocked, onRequestPermission, vm)
            }
}
        } else {
            item {
 Staggered(2, stag) {
                Text(
                    stringResource(R.string.doses_today),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.text
                )
            }
}

            items(state.doseCount) { i ->
 val hapticCtx = LocalContext.current
 var dgText by remember { mutableStateOf<String?>(null) }
 Staggered(3 + i, stag) {
                DoseCard(
                    index = i,
                    slot = state.slots[i],
                    pending = state.pending[i],
                    onConfirm = {
                        val times = state.slots.take(4).map { it.hour to it.minute }
                        val conflict = DoseGuard.check(hapticCtx, i, times)
                        if (conflict != null) {
                            dgText = DoseGuard.describe(hapticCtx, conflict)
                        } else {
                            vm.confirm(i); Celebrate.onConfirmed(hapticCtx)
                        }
                    }
                )
            }
 dgText?.let { txt ->
     androidx.compose.material3.AlertDialog(
         onDismissRequest = { dgText = null },
         title = { Text(stringResource(R.string.dg_title), color = k.text, fontWeight = FontWeight.Bold) },
         text = { Text(txt, color = k.ink2) },
         confirmButton = {
             KTextButton(onClick = { dgText = null; vm.confirm(i); Celebrate.onConfirmed(hapticCtx) }) {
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
        }
    }
}

@Composable
fun ConnectCard(
    state: UiState,
    hasPermission: Boolean,
    permissionBlocked: Boolean,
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
                stringResource(R.string.connect_title),
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = k.text
            )

            when {
                !hasPermission -> {
                    Text(
                        stringResource(
                            if (permissionBlocked) R.string.connect_permission_blocked
                            else R.string.connect_need_permission
                        ),
                        color = k.muted
                    )
                    PrimaryButton(
                        text = stringResource(
                            if (permissionBlocked) R.string.action_open_settings
                            else R.string.action_allow_bluetooth
                        ),
                        onClick = onRequestPermission,
                        icon = R.drawable.ic_bluetooth,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                state.connecting -> {
                    Text(stringResource(R.string.connecting), color = k.muted)
                }

                state.devices.isEmpty() -> {
                    EmptyState(R.drawable.ic_bluetooth, stringResource(R.string.connect_no_devices), stringResource(R.string.x_empty_devices_hint))
                    SecondaryButton(
                        text = stringResource(R.string.action_refresh),
                        onClick = { vm.loadDevices() },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                else -> {
                    Text(stringResource(R.string.choose_device), color = k.muted)
                    state.devices.forEach { device ->
                        PrimaryButton(
                            text = "${device.name}  (${device.address})",
                            onClick = { vm.connect(device) },
                            icon = R.drawable.ic_bluetooth,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    KTextButton(onClick = { vm.loadDevices() }) {
                        Text(stringResource(R.string.action_refresh_list), color = k.accent)
                    }
                }
            }
        }
    }
}

@Composable
fun DoseCard(index: Int, slot: DoseSlot, pending: Boolean, onConfirm: () -> Unit) {
    val medNames = MedStore.namesForSlot(index)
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
                        stringResource(R.string.dose_n, (index + 1).toString()),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = k.text
                    )
                    if (medNames.isNotEmpty()) {
                        Text(medNames, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = k.ink2)
                    }
                    Text(
                        stringResource(
                            if (pending) R.string.dose_pending else R.string.dose_none_pending
                        ),
                        fontSize = 13.sp,
                        color = k.muted
                    )
                }

                // لو الخانة بنظام "كل X ساعات" بنعرض ميعاد الجرعة الجاية الفعلي
                val ivCtx = androidx.compose.ui.platform.LocalContext.current
                val next = if (pending) null else IntervalDoses.nextDueTime(ivCtx, index)
                Text(
                    if (next != null) formatTime(next.first, next.second) else formatTime(slot.hour, slot.minute),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.accent
                )
            }

            if (pending) {
                Spacer(Modifier.height(12.dp))
                PrimaryButton(
                    text = stringResource(R.string.action_confirm_dose),
                    onClick = onConfirm,
                    sound = false,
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
        NotConnected(stringResource(R.string.not_connected_hint))
        return
    }

    val stag = remember { StaggerState() }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = pagePadding(bottomPad),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
 Staggered(0, stag) {
            KCard {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        stringResource(R.string.box_clock),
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
                        stringResource(R.string.box_clock_hint),
                        fontSize = 13.sp,
                        color = k.muted
                    )

                    PrimaryButton(
                        text = stringResource(R.string.action_sync_clock),
                        onClick = { vm.syncClock() },
                        icon = R.drawable.ic_refresh,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
}

        item {
 Staggered(1, stag) {
            KCard {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        stringResource(R.string.doses_per_day),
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
                                    .sfxClickable { vm.setCount(n) },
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
}

        items(state.doseCount) { i ->
 Staggered(2 + i, stag) {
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
                                stringResource(R.string.dose_n, (i + 1).toString()),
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
                        text = stringResource(R.string.action_edit_time),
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
}

// ======================= السجل =======================

private const val HISTORY_SECTION_INDEX = 3

@Composable
fun HistoryScreen(state: UiState, vm: MainViewModel, bottomPad: Dp) {
    val k = LocalKhafagy.current
    val scope = rememberCoroutineScope()

    if (!state.connected) {
        NotConnected(stringResource(R.string.not_connected_hint))
        return
    }

    val dates = remember(state.history) { state.history.map { it.date }.distinct().sortedDescending() }
    var selectedDate by rememberSaveable { mutableStateOf<String?>(null) }
    val date = if (selectedDate in dates) selectedDate else dates.firstOrNull()
    var expanded by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val dayItems = remember(state.history, date) {
        state.history.filter { it.date == date }.sortedBy { it.time }
    }
    val points = remember(dayItems) {
        var req = 0
        var tak = 0
        dayItems.map {
            req++
            if (it.taken) tak++
            ChartPoint(it.time, req, tak)
        }
    }
    val total = dayItems.size
    val takenCount = dayItems.count { it.taken }
    val missed = total - takenCount
    val missedRatio = if (total == 0) 0f else missed.toFloat() / total
    val lineColor = scoreColor(missedRatio, k.isDark)
    val percent = if (total == 0) 0 else takenCount * 100 / total
    val quality = stringResource(
        when {
            missed == 0 -> R.string.score_excellent
            missedRatio <= 0.25f -> R.string.score_good
            missedRatio <= 0.5f -> R.string.score_fair
            else -> R.string.score_poor
        }
    )

    val detailStag = remember(selectedDate, expanded) { StaggerState() }
    val stag = remember { StaggerState() }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = pagePadding(bottomPad),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
 Staggered(0, stag) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    stringResource(R.string.last_7_days),
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = k.text
                )

                KTextButton(onClick = { vm.refreshHistory() }) {
                    KIcon(R.drawable.ic_refresh, k.accent, 18.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.action_refresh), color = k.accent)
                }
            }
        }
}

        if (dates.isEmpty()) {
            item {
 Staggered(1, stag) { EmptyState(R.drawable.ic_history, stringResource(R.string.history_empty), stringResource(R.string.x_empty_history_hint)) }
}
            return@LazyColumn
        }

        item {
            Staggered(1, stag) {
                val rctx = LocalContext.current
                var rbusy by remember { mutableStateOf(false) }
                val rfail = stringResource(R.string.pdf_failed)
                Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(7 to R.string.x_report_week, 30 to R.string.x_report_month).forEach { (days, label) ->
                        SecondaryButton(
                            text = stringResource(label),
                            onClick = {
                                if (!rbusy) {
                                    rbusy = true
                                    scope.launch {
                                        val uri = runCatching {
                                            withContext(Dispatchers.IO) { PdfExport.createRange(rctx, days, state.history) }
                                        }.getOrNull()
                                        if (uri == null) Toast.makeText(rctx, rfail, Toast.LENGTH_SHORT).show()
                                        else PdfExport.share(rctx, uri)
                                        rbusy = false
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                SecondaryButton(
                    text = stringResource(R.string.dr_btn),
                    onClick = {
                        if (!rbusy) {
                            rbusy = true
                            scope.launch {
                                val uri = runCatching {
                                    withContext(Dispatchers.IO) { PdfExport.createDoctorReport(rctx, state.history) }
                                }.getOrNull()
                                if (uri == null) Toast.makeText(rctx, rfail, Toast.LENGTH_SHORT).show()
                                else PdfExport.share(rctx, uri)
                                rbusy = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                )
                }
            }
        }

        item {
 Staggered(2, stag) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(dates) { d ->
                    val on = d == date
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (on) k.accent else k.surface2)
                            .sfxClickable { selectedDate = d }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            d.takeLast(5),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (on) k.onAccent else k.ink2
                        )
                    }
                }
            }
        }
}

        // ---- الدالة (فوق في الصفحة) ----
        item {
 Staggered(3, stag) {
            KCard {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.history_chart_title),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = k.text,
                            modifier = Modifier.weight(1f)
                        )
                        Text(quality, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = lineColor)
                    }

                    Spacer(Modifier.height(4.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        LegendDot(k.ink2, stringResource(R.string.legend_required))
                        LegendDot(lineColor, stringResource(R.string.legend_taken))
                    }

                    Spacer(Modifier.height(10.dp))

                    AdherenceChart(
                        points = points,
                        lineColor = lineColor,
                        description = stringResource(R.string.chart_cd, takenCount.toString(), total.toString())
                    )

                    Text(
                        stringResource(R.string.axis_time),
                        fontSize = 12.sp,
                        color = k.muted,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )

                    Spacer(Modifier.height(12.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatBox(
                            "$percent%",
                            stringResource(R.string.stat_adherence),
                            lineColor,
                            Modifier.weight(1f)
                        )
                        StatBox(
                            missed.toString(),
                            stringResource(R.string.stat_missed),
                            if (missed == 0) k.ink2 else scoreColor(1f, k.isDark),
                            Modifier.weight(1f)
                        )
                    }
                }
            }
        }
}

        // ---- التفاصيل (اختيارية تحت الدالة) ----
        item {
 Staggered(4, stag) {
            KCard(Modifier.sfxClickable {
                scope.launch {
                    if (!expanded) {
                        expanded = true
                        withFrameNanos { }
                        withFrameNanos { }
                        withFrameNanos { }
                        listState.animateScrollToItem(HISTORY_SECTION_INDEX)
                    } else {
                        listState.animateScrollToItem(0)
                        expanded = false
                    }
                }
            }) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.details_title),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = k.text
                        )
                        Text(
                            stringResource(R.string.details_summary, takenCount.toString(), missed.toString()),
                            fontSize = 13.sp,
                            color = k.muted
                        )
                    }

                    val rot by animateFloatAsState(if (expanded) 180f else 0f, label = "chev")
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_down),
                        contentDescription = null,
                        tint = k.ink2,
                        modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = rot }
                    )
                }
            }
        }
}

        if (expanded) {
            item {
 Staggered(0, detailStag) {
                val ctx = LocalContext.current
                var pdfUri by remember(date, dayItems) { mutableStateOf<Uri?>(null) }
                var busy by remember { mutableStateOf(false) }
                val failMsg = stringResource(R.string.pdf_failed)

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(
                        text = stringResource(if (pdfUri == null) R.string.pdf_export else R.string.pdf_ready),
                        onClick = {
                            val d = date
                            if (!busy && d != null) {
                                busy = true
                                scope.launch {
                                    pdfUri = runCatching {
                                        withContext(Dispatchers.IO) { PdfExport.create(ctx, d, dayItems) }
                                    }.getOrNull()
                                    if (pdfUri == null) Toast.makeText(ctx, failMsg, Toast.LENGTH_SHORT).show()
                                    busy = false
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        icon = R.drawable.ic_check
                    )

                    if (pdfUri != null) {
                        PrimaryButton(
                            text = stringResource(R.string.pdf_share),
                            onClick = { pdfUri?.let { PdfExport.share(ctx, it) } },
                            modifier = Modifier.fillMaxWidth(),
                            gold = true
                        )
                    }
                }
            }
}

            itemsIndexed(dayItems) { n, h ->
              Staggered(n + 1, detailStag) {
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
                                stringResource(R.string.dose_n, h.dose.toString()),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = k.text
                            )
                            Text(
                                stringResource(
                                    if (h.taken) R.string.history_taken else R.string.history_missed
                                ),
                                fontSize = 13.sp,
                                color = k.muted
                            )
                        }

                        Text(h.time, fontSize = 13.sp, color = k.muted)
                    }
                }
              }
            }

            // مساحة تحت عشان الدالة تقدر تطلع لفوق بالكامل
            item { Spacer(Modifier.fillParentMaxHeight(0.6f)) }
        }
    }
}

@Composable
private fun LegendDot(color: Color, label: String) {
    val k = LocalKhafagy.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, fontSize = 12.sp, color = k.muted)
    }
}

@Composable
private fun StatBox(value: String, label: String, color: Color, modifier: Modifier = Modifier) {
    val k = LocalKhafagy.current
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(k.surface2)
            .padding(vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = color)
        Text(label, fontSize = 12.sp, color = k.muted)
    }
}

// ======================= الإعدادات =======================

@Composable
fun SettingsScreen(bottomPad: Dp, resumeTick: Int = 0) {
    val k = LocalKhafagy.current
    val context = LocalContext.current
    val mode = ThemeStore.mode
    val lang = remember { LangStore.current(context) }

    // الصفحة المفتوحة: "" = القايمة الرئيسية، غير كده اسم القسم
    var page by rememberSaveable { mutableStateOf("") }
    BackHandler(enabled = page.isNotEmpty()) { page = "" }
    val stag = remember(page) { StaggerState() }

    LazyColumn(
        modifier = Modifier.fillMaxSize().smoothEnter(),
        contentPadding = pagePadding(bottomPad),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (page.isNotEmpty()) {
            val titleRes = when (page) {
                "display" -> R.string.set_p_display
                "alarm" -> R.string.set_p_alarm
                "caregiver" -> R.string.cg_title
                "security" -> R.string.set_p_security
                "emergency" -> R.string.x_em_title
                else -> R.string.x_bk_title
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        stringResource(R.string.cg_back), color = k.gold, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        modifier = Modifier.sfxClickable { page = "" }
                    )
                    Text(stringResource(titleRes), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = k.text)
                }
            }
        }

        when (page) {
            // ---------------- القايمة الرئيسية ----------------
            "" -> {
                // الوضع الليلي أول حاجة
                item {
                    Staggered(0, stag) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.appearance), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = k.text)
                            Text(stringResource(R.string.appearance_hint), fontSize = 13.sp, color = k.muted)
                        }
                    }
                }
                item {
                    Staggered(1, stag) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ThemeOption(ThemeMode.SYSTEM, stringResource(R.string.theme_auto), mode == ThemeMode.SYSTEM, Modifier.weight(1f)) { ThemeStore.set(context, ThemeMode.SYSTEM) }
                            ThemeOption(ThemeMode.LIGHT, stringResource(R.string.theme_light), mode == ThemeMode.LIGHT, Modifier.weight(1f)) { ThemeStore.set(context, ThemeMode.LIGHT) }
                            ThemeOption(ThemeMode.DARK, stringResource(R.string.theme_dark), mode == ThemeMode.DARK, Modifier.weight(1f)) { ThemeStore.set(context, ThemeMode.DARK) }
                        }
                    }
                }
                // الحساب (التعريف) تاني حاجة
                if (AuthRepo.available(context)) {
                    item { Staggered(2, stag) { AccountCard(onSignIn = {}) } }
                }
                // باقي الأقسام: داس عليها يظهر محتواها
                item {
                    Staggered(3, stag) {
                        KCard {
                            Column(Modifier.padding(vertical = 6.dp)) {
                                SettingsRow(R.drawable.ic_globe, stringResource(R.string.set_p_display), stringResource(R.string.set_p_display_hint), true) { page = "display" }
                                SettingsRow(R.drawable.ic_bell, stringResource(R.string.set_p_alarm), stringResource(R.string.set_p_alarm_hint), false) { page = "alarm" }
                                if (AuthRepo.available(context) && AuthRepo.signedIn) {
                                    SettingsRow(R.drawable.ic_users, stringResource(R.string.cg_title), stringResource(R.string.set_p_caregiver_hint), true) { page = "caregiver" }
                                }
                                SettingsRow(R.drawable.ic_shield, stringResource(R.string.set_p_security), stringResource(R.string.set_p_security_hint), false) { page = "security" }
                                SettingsRow(R.drawable.ic_heart_pulse, stringResource(R.string.x_em_title), stringResource(R.string.set_p_emergency_hint), true) { page = "emergency" }
                                SettingsRow(R.drawable.ic_cloud_up, stringResource(R.string.x_bk_title), stringResource(R.string.set_p_backup_hint), false) { page = "backup" }
                            }
                        }
                    }
                }
                item {
                    Staggered(4, stag) {
                        Column(
                            Modifier.fillMaxWidth().padding(top = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Wordmark(width = 130.dp)
                            Text(stringResource(R.string.app_tagline), fontSize = 13.sp, color = k.muted)
                        }
                    }
                }
            }

            // ---------------- اللغة والعرض ----------------
            "display" -> {
                item {
                    Staggered(0, stag) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.language), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = k.text)
                            Text(stringResource(R.string.language_hint), fontSize = 13.sp, color = k.muted)
                        }
                    }
                }
                item {
                    Staggered(1, stag) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            // أسماء اللغات بتتكتب بلغتها هي، في أي لغة تانية
                            LangOption("العربية", lang == AppLang.AR, Modifier.weight(1f)) { (context as? Activity)?.let { LangStore.set(it, AppLang.AR) } }
                            LangOption("English", lang == AppLang.EN, Modifier.weight(1f)) { (context as? Activity)?.let { LangStore.set(it, AppLang.EN) } }
                        }
                    }
                }
                item { Staggered(2, stag) { ExtrasSettings("display") } }
            }

            // ---------------- التنبيهات والمنبّه ----------------
            "alarm" -> {
                item {
                    Staggered(0, stag) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.alarm_section), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = k.text)
                            Text(stringResource(R.string.alarm_hint), fontSize = 13.sp, color = k.muted)
                        }
                    }
                }
                item {
                    Staggered(1, stag) {
                        var snooze by remember { mutableIntStateOf(DoseAlarms.snoozeMinutes(context)) }
                        var every by remember { mutableIntStateOf(DoseAlarms.repeatEveryMinutes(context)) }
                        var times by remember { mutableIntStateOf(DoseAlarms.repeatMax(context)) }

                        KCard {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                ChoiceRow(
                                    title = stringResource(R.string.alarm_snooze),
                                    options = listOf(5, 10, 15, 30),
                                    selected = snooze,
                                    label = { stringResource(R.string.unit_min, it.toString()) }
                                ) { snooze = it; DoseAlarms.setSnoozeMinutes(context, it) }

                                ChoiceRow(
                                    title = stringResource(R.string.alarm_repeat_every),
                                    options = listOf(3, 5, 10),
                                    selected = every,
                                    label = { stringResource(R.string.unit_min, it.toString()) }
                                ) { every = it; DoseAlarms.setRepeatEveryMinutes(context, it) }

                                ChoiceRow(
                                    title = stringResource(R.string.alarm_repeat_times),
                                    options = listOf(0, 1, 3, 5),
                                    selected = times,
                                    label = { if (it == 0) stringResource(R.string.repeat_none) else it.toString() }
                                ) { times = it; DoseAlarms.setRepeatMax(context, it) }
                            }
                        }
                    }
                }
                item {
                    Staggered(2, stag) {
                        var altMin by remember { mutableIntStateOf(BoxRepository.alertAfterMinutes(context)) }
                        KCard {
                            Column(Modifier.padding(14.dp)) {
                                ChoiceRow(
                                    title = stringResource(R.string.alert_disc_after),
                                    options = listOf(1, 3, 5, 10),
                                    selected = altMin,
                                    label = { stringResource(R.string.unit_min, it.toString()) }
                                ) { altMin = it; BoxRepository.setAlertAfterMinutes(context, it) }
                            }
                        }
                    }
                }
                item {
                    Staggered(2, stag) {
                        var qOn by remember { mutableStateOf(QuietHours.on(context)) }
                        var qTick by remember { mutableIntStateOf(0) }
                        KCard {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(stringResource(R.string.quiet_title), color = k.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Text(stringResource(R.string.quiet_hint), color = k.muted, fontSize = 12.sp)
                                    }
                                    androidx.compose.material3.Switch(
                                        checked = qOn,
                                        onCheckedChange = { qOn = it; QuietHours.setOn(context, it) },
                                        colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = k.gold, checkedThumbColor = k.onGold)
                                    )
                                }
                                if (qOn) {
                                    key(qTick) {
                                        val sMin = QuietHours.startMin(context)
                                        val eMin = QuietHours.endMin(context)
                                        Row(
                                            Modifier.fillMaxWidth().sfxClickable {
                                                android.app.TimePickerDialog(context, { _, h, m ->
                                                    QuietHours.setStart(context, h * 60 + m); qTick++
                                                }, sMin / 60, sMin % 60, true).show()
                                            },
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(stringResource(R.string.quiet_from), color = k.text, fontSize = 14.sp)
                                            Text("%02d:%02d".format(sMin / 60, sMin % 60), color = k.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        }
                                        Row(
                                            Modifier.fillMaxWidth().sfxClickable {
                                                android.app.TimePickerDialog(context, { _, h, m ->
                                                    QuietHours.setEnd(context, h * 60 + m); qTick++
                                                }, eMin / 60, eMin % 60, true).show()
                                            },
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(stringResource(R.string.quiet_to), color = k.text, fontSize = 14.sp)
                                            Text("%02d:%02d".format(eMin / 60, eMin % 60), color = k.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    Staggered(2, stag) {
                        var on by remember { mutableStateOf(MealPlan.enabled(context)) }
                        var tick by remember { mutableIntStateOf(0) }
                        val slotCount = DoseAlarms.savedCount(context).let { if (it <= 0) 4 else it.coerceAtMost(4) }
                        val mealNames = listOf(R.string.meal_breakfast, R.string.meal_lunch, R.string.meal_dinner)
                        KCard {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(stringResource(R.string.meal_title), color = k.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Text(stringResource(R.string.meal_hint), color = k.muted, fontSize = 12.sp)
                                    }
                                    androidx.compose.material3.Switch(
                                        checked = on,
                                        onCheckedChange = { on = it; MealPlan.setEnabled(context, it) },
                                        colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = k.gold, checkedThumbColor = k.onGold)
                                    )
                                }
                                if (on) {
                                    key(tick) {
                                        for (meal in 0..2) {
                                            val mins = MealPlan.mealMinutes(context, meal)
                                            Row(
                                                Modifier.fillMaxWidth().sfxClickable {
                                                    android.app.TimePickerDialog(context, { _, h, m ->
                                                        MealPlan.setMeal(context, meal, h * 60 + m); tick++
                                                    }, mins / 60, mins % 60, true).show()
                                                },
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(stringResource(mealNames[meal]), color = k.text, fontSize = 14.sp)
                                                Text("%02d:%02d".format(mins / 60, mins % 60), color = k.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                            }
                                        }
                                        for (slot in 0 until slotCount) {
                                            ChoiceRow(
                                                title = stringResource(R.string.meal_dose_link, (slot + 1).toString()),
                                                options = listOf(-1, 0, 1, 2),
                                                selected = MealPlan.link(context, slot),
                                                label = { if (it < 0) stringResource(R.string.meal_fixed) else stringResource(mealNames[it]) }
                                            ) { MealPlan.setLink(context, slot, it); tick++ }
                                            if (MealPlan.link(context, slot) >= 0) {
                                                ChoiceRow(
                                                    title = stringResource(R.string.meal_offset),
                                                    options = listOf(-30, 0, 30, 60),
                                                    selected = MealPlan.offset(context, slot),
                                                    label = {
                                                        if (it < 0) stringResource(R.string.meal_before, (-it).toString())
                                                        else if (it == 0) stringResource(R.string.meal_with)
                                                        else stringResource(R.string.meal_after, it.toString())
                                                    }
                                                ) { MealPlan.setOffset(context, slot, it); tick++ }
                                                MealPlan.slotMinutes(context, slot)?.let { m ->
                                                    Text(stringResource(R.string.meal_result, (slot + 1).toString(), "%02d:%02d".format(m / 60, m % 60)), color = k.muted, fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    Staggered(2, stag) {
                        var keep by remember { mutableStateOf(TravelMode.keepHome(context)) }
                        var ask by remember { mutableStateOf(TravelMode.askOnChange(context)) }
                        KCard {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(stringResource(R.string.tv_title), color = k.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                                        Text(stringResource(R.string.tv_hint), color = k.muted, fontSize = 12.sp)
                                    }
                                    androidx.compose.material3.Switch(
                                        checked = keep,
                                        onCheckedChange = { keep = it; TravelMode.setKeepHome(context, it) },
                                        colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = k.gold, checkedThumbColor = k.onGold)
                                    )
                                }
                                if (keep) {
                                    Text(
                                        stringResource(R.string.tv_home, TravelMode.homeZoneId(context) ?: java.util.TimeZone.getDefault().id),
                                        color = k.muted, fontSize = 12.sp
                                    )
                                }
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(stringResource(R.string.tv_ask), color = k.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                    androidx.compose.material3.Switch(
                                        checked = ask,
                                        onCheckedChange = { ask = it; TravelMode.setAskOnChange(context, it) },
                                        colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = k.gold, checkedThumbColor = k.onGold)
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    Staggered(2, stag) {
                        var voice by remember { mutableStateOf(Voice.enabled(context)) }
                        KCard {
                            Row(
                                Modifier.fillMaxWidth().padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.x_voice), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = k.text)
                                    Text(stringResource(R.string.x_voice_hint), fontSize = 12.sp, color = k.muted)
                                }
                                androidx.compose.material3.Switch(
                                    checked = voice,
                                    onCheckedChange = { voice = it; Voice.set(context, it); Sfx.toggle(context) },
                                    colors = androidx.compose.material3.SwitchDefaults.colors(checkedTrackColor = k.gold, checkedThumbColor = k.onGold)
                                )
                            }
                        }
                    }
                }
                // إذن المنبّه الدقيق (أندرويد 12+)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    item {
                        Staggered(3, stag) {
                            val allowed = remember(resumeTick) { DoseAlarms.canScheduleExact(context) }
                            PermissionRow(
                                title = stringResource(R.string.perm_exact_title),
                                status = stringResource(if (allowed) R.string.perm_on else R.string.perm_exact_off),
                                ok = allowed
                            ) {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + context.packageName))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                    }
                }
                // إذن إشعار ملء الشاشة (أندرويد 14+)
                if (Build.VERSION.SDK_INT >= 34) {
                    item {
                        Staggered(4, stag) {
                            val allowed = remember(resumeTick) {
                                context.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()
                            }
                            PermissionRow(
                                title = stringResource(R.string.perm_fullscreen_title),
                                status = stringResource(if (allowed) R.string.perm_on else R.string.perm_fullscreen_off),
                                ok = allowed
                            ) {
                                context.startActivity(
                                    Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + context.packageName))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                            }
                        }
                    }
                }
            }

            "caregiver" -> item { Staggered(0, stag) { CaregiverCard() } }
            "security" -> item { Staggered(0, stag) { ExtrasSettings("security") } }
            "emergency" -> item { Staggered(0, stag) { ExtrasSettings("emergency") } }
            "backup" -> item { Staggered(0, stag) { ExtrasSettings("backup") } }
        }
    }
}

/** صف في قايمة الإعدادات: أيقونة ملوّنة وعنوان ووصف قصير */
@Composable
private fun SettingsRow(icon: Int, title: String, subtitle: String, gold: Boolean, onClick: () -> Unit) {
    val k = LocalKhafagy.current
    Row(
        Modifier.fillMaxWidth().sfxClickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Box(
            Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(k.accent),
            contentAlignment = Alignment.Center
        ) { KIcon(icon, k.onAccent, 22.dp) }
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = k.text)
            Text(subtitle, fontSize = 13.sp, color = k.muted)
        }
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    options: List<Int>,
    selected: Int,
    label: @Composable (Int) -> String,
    onSelect: (Int) -> Unit
) {
    val k = LocalKhafagy.current

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = k.text)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { v ->
                val on = v == selected
                Box(
                    Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (on) k.accent else k.surface2)
                        .sfxClickable { onSelect(v) }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        label(v),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (on) k.onAccent else k.ink2
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    status: String,
    ok: Boolean,
    onEnable: () -> Unit
) {
    val k = LocalKhafagy.current

    KCard {
        Row(
            Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = k.text)
                Text(status, fontSize = 13.sp, color = if (ok) k.muted else k.gold)
            }

            if (ok) {
                KIcon(R.drawable.ic_check, k.accent, 20.dp)
            } else {
                KTextButton(onClick = onEnable) {
                    Text(stringResource(R.string.action_enable), color = k.accent)
                }
            }
        }
    }
}

@Composable
private fun LangOption(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit
) {
    val k = LocalKhafagy.current
    val shape = RoundedCornerShape(20.dp)

    Row(
        modifier = modifier
            .height(56.dp)
            .clip(shape)
            .background(k.surface)
            .border(2.dp, if (selected) k.accent else Color.Transparent, shape)
            .sfxClickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = k.text)

        if (selected) {
            Spacer(Modifier.width(6.dp))
            KIcon(R.drawable.ic_check, k.accent, 16.dp)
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
            .sfxClickable(onClick = onClick)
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


/** بيفتكر مين ظهر قبل كده، عشان الحركة تشتغل مرة واحدة أول ما الصفحة تتفتح بس */
class StaggerState {
    private val start = System.nanoTime()
    private val seen = HashSet<Int>()
    fun take(index: Int): Boolean {
        if (!seen.add(index)) return false
        return System.nanoTime() - start < 800_000_000L
    }
}

/** ظهور الكروت واحد ورا التاني (فوق لتحت) أول ما الصفحة تتفتح، من غير ما تتكرر مع السكرول */
@Composable
fun Staggered(index: Int, stag: StaggerState, content: @Composable () -> Unit) {
    val animate = remember { stag.take(index) }
    val progress = remember { androidx.compose.animation.core.Animatable(if (animate) 0f else 1f) }
    if (animate) {
        LaunchedEffect(Unit) {
            delay(index * 70L)
            progress.animateTo(1f, tween(420))
        }
    }
    Box(
        Modifier.graphicsLayer {
            alpha = progress.value
            translationY = (1f - progress.value) * 36.dp.toPx()
        }
    ) { content() }
}
