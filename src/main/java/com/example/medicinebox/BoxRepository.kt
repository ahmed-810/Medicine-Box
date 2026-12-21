package com.example.medicinebox

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ======================= الإشعارات =======================

object Notifier {
    const val CHANNEL_DOSE = "dose_alerts_v4"
    const val CHANNEL_DOSE_QUIET = "dose_quiet_v1"
    private const val CHANNEL_DOSE_V2 = "dose_alerts_v2"
    private const val CHANNEL_DOSE_V3 = "dose_alerts_v3"
    const val CHANNEL_CAREGIVER = "cg_alerts_v2"
    private const val CHANNEL_CAREGIVER_V1 = "cg_alerts_v1"
    private const val CHANNEL_ALERT_OLD = "box_alerts"
    const val CHANNEL_CONNECTION = "box_connection"
    const val CHANNEL_ALERT = "box_alerts_v2"
    private const val CHANNEL_DOSE_OLD = "dose_alerts"

    const val SERVICE_NOTIFICATION_ID = 1
    private const val DISCONNECTED_NOTIFICATION_ID = 2
    const val TAMPER_NOTIFICATION_ID = 3101
    const val BATTERY_NOTIFICATION_ID = 3102
    private const val DOSE_NOTIFICATION_BASE = 100

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val nm = ctx.getSystemService(NotificationManager::class.java)

        // قناة الجرعة: صوت منبّه (مش صوت إشعار عادي) واهتزاز طويل، وبتظهر على شاشة القفل
        // صوت منبّه خفاجي (خشخشة علبة دوا ولحن جرس)، ولو حصلت مشكلة بنرجع لصوت المنبّه العادي
        val alarmUri = android.net.Uri.parse("android.resource://" + ctx.packageName + "/" + R.raw.alarm_dose)

        val alarmAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        val dose = NotificationChannel(
            CHANNEL_DOSE,
            ctx.tr(R.string.ch_dose_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = ctx.tr(R.string.ch_dose_desc)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 600, 300, 600, 300, 900)
            setSound(alarmUri, alarmAttrs)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        // ساعات الهدوء (8.8): نفس التنبيه من غير صوت ولا اهتزاز ولا ملء شاشة، إلا للدواء الحرج
        val doseQuiet = NotificationChannel(
            CHANNEL_DOSE_QUIET,
            ctx.tr(R.string.ch_dose_quiet_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = ctx.tr(R.string.ch_dose_quiet_desc)
            setSound(null, null)
            enableVibration(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }

        // تنبيه جرعة فاتت لمقدّم الرعاية: صوت ناعم هابط
        val caregiver = NotificationChannel(
            CHANNEL_CAREGIVER,
            ctx.tr(R.string.ch_cg_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setSound(
                android.net.Uri.parse("android.resource://" + ctx.packageName + "/" + R.raw.alert_missed),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
        }

        // تنبيهات الاتصال (فصل الصندوق): مهمة بس مش منبّه
        val alert = NotificationChannel(
            CHANNEL_ALERT,
            ctx.tr(R.string.ch_alert_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = ctx.tr(R.string.ch_alert_desc)
            setSound(
                android.net.Uri.parse("android.resource://" + ctx.packageName + "/" + R.raw.alert_box),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
            )
        }

        val connection = NotificationChannel(
            CHANNEL_CONNECTION,
            ctx.tr(R.string.ch_conn_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = ctx.tr(R.string.ch_conn_desc)
        }

        // القناة القديمة صوتها ما بيتغيّرش بعد ما تتعمل، فبنمسحها ونستخدم الجديدة
        nm.deleteNotificationChannel(CHANNEL_DOSE_OLD)
        nm.deleteNotificationChannel(CHANNEL_DOSE_V2)
        nm.deleteNotificationChannel(CHANNEL_DOSE_V3)
        nm.deleteNotificationChannel(CHANNEL_CAREGIVER_V1)
        nm.deleteNotificationChannel(CHANNEL_ALERT_OLD)
        nm.createNotificationChannel(caregiver)

        nm.createNotificationChannel(dose)
        nm.createNotificationChannel(doseQuiet)
        nm.createNotificationChannel(alert)
        nm.createNotificationChannel(connection)
    }

    fun canNotify(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                ctx, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

    private fun openAppIntent(ctx: Context): PendingIntent {
        val intent = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }

        return PendingIntent.getActivity(
            ctx,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** إشعار موعد الدواء: بملء الشاشة، وفيه زرار "تم" و"أجّل". */
    @SuppressLint("MissingPermission")
    /** إشعار معلومة بسيط (بيفتح التطبيق). */
    fun notifyInfo(ctx: Context, id: Int, title: String, text: String) {
        if (!canNotify(ctx)) return
        val n = NotificationCompat.Builder(ctx, CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_stat_khafagy)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(ctx))
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(id, n) }
    }

    fun notifyDose(ctx: Context, doseNumber: Int, time: String) {
        if (!canNotify(ctx)) return

        // كل جرعة لها صندوقها: الجرعة n تفتح الصندوق n
        val text = ctx.tr(R.string.notif_dose_text, doseNumber.toString(), time)
        val index = doseNumber - 1
        // ساعات الهدوء: تنبيه صامت لو مفيش دواء حرج في الخانة دي
        val quiet = runCatching {
            MedStore.init(ctx)
            QuietHours.active(ctx) && !MedStore.hasCriticalForSlot(index)
        }.getOrDefault(false)
        if (!quiet) runCatching {
            Voice.say(ctx, ctx.tr(R.string.x_voice_text, doseNumber.toString(), MedStore.namesForSlot(index)))
        }

        fun action(act: String, requestCode: Int): PendingIntent {
            val i = Intent(ctx, DoseActionReceiver::class.java)
                .setAction(act)
                .putExtra(DoseAlarms.EXTRA_INDEX, index)
                .putExtra(DoseAlarms.EXTRA_TIME, time)

            return PendingIntent.getBroadcast(
                ctx, requestCode + doseNumber, i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val open = Intent(ctx, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val fullScreen = PendingIntent.getActivity(
            ctx, 10 + doseNumber, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(ctx, if (quiet) CHANNEL_DOSE_QUIET else CHANNEL_DOSE)
            .setSmallIcon(R.drawable.ic_stat_khafagy)
            .setContentTitle(ctx.tr(R.string.notif_dose_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(if (quiet) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_MAX)
            .setCategory(if (quiet) NotificationCompat.CATEGORY_REMINDER else NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(quiet)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(ctx))
            .addAction(0, ctx.tr(R.string.notif_action_taken), action(DoseAlarms.ACTION_TAKEN, 400))
        if (!quiet) builder.setFullScreenIntent(fullScreen, true)
        // التأجيل (8.7): 10 دقايق (من الإعدادات) و30 دقيقة، بحد أقصى 3 مرات للجرعة في اليوم
        if (DoseAlarms.canSnooze(ctx, index)) {
            builder.addAction(
                0,
                ctx.tr(R.string.notif_action_snooze, DoseAlarms.snoozeMinutes(ctx).toString()),
                action(DoseAlarms.ACTION_SNOOZE, 500)
            )
            builder.addAction(
                0,
                ctx.tr(R.string.notif_action_snooze, "30"),
                action(DoseAlarms.ACTION_SNOOZE_LONG, 600)
            )
        }
        val notification = builder.build()

        NotificationManagerCompat.from(ctx)
            .notify(DOSE_NOTIFICATION_BASE + doseNumber, notification)
    }

    fun cancelDose(ctx: Context, doseNumber: Int) {
        NotificationManagerCompat.from(ctx).cancel(DOSE_NOTIFICATION_BASE + doseNumber)
        DoseAlarms.cancelRepeat(ctx, doseNumber - 1)
    }

    @SuppressLint("MissingPermission")
    fun notifyDisconnected(ctx: Context) {
        if (!canNotify(ctx)) return

        val text = ctx.tr(R.string.notif_disc_text)

        val notification = NotificationCompat.Builder(ctx, CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_stat_khafagy)
            .setContentTitle(ctx.tr(R.string.notif_disc_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(ctx))
            .build()

        NotificationManagerCompat.from(ctx).notify(DISCONNECTED_NOTIFICATION_ID, notification)
    }

    @SuppressLint("MissingPermission")
    fun notifyAlert(ctx: Context, id: Int, title: String, text: String, channel: String = CHANNEL_ALERT) {
        if (!canNotify(ctx)) return

        val notification = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_khafagy)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(ctx))
            .build()

        NotificationManagerCompat.from(ctx).notify(id, notification)
    }

    fun clearDisconnected(ctx: Context) {
        NotificationManagerCompat.from(ctx).cancel(DISCONNECTED_NOTIFICATION_ID)
    }

    fun serviceNotification(ctx: Context): Notification =
        NotificationCompat.Builder(ctx, CHANNEL_CONNECTION)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(ctx.tr(R.string.notif_service_title))
            .setContentText(ctx.tr(R.string.notif_service_text))
            .setOngoing(true)
            .setContentIntent(openAppIntent(ctx))
            .build()
}

// ======================= خدمة تبقي الاتصال شغال =======================

class BoxService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifier.createChannels(this)

        val notification = Notifier.serviceNotification(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                Notifier.SERVICE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(Notifier.SERVICE_NOTIFICATION_ID, notification)
        }

        // لو النظام قفل الخدمة، الاتصال راح معاها، فمنرجعهاش لوحدها
        return START_NOT_STICKY
    }
}

// ======================= الاتصال وقراءة رسائل الصندوق =======================

object BoxRepository {

    private const val MAX_RECONNECT_ATTEMPTS = 20

    private lateinit var app: Context
    private var client: MedicineBoxClient? = null
    private var initialized = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val historyBuffer = mutableListOf<HistoryItem>()

    // سجل السحابة (بيتدمج مع سجل الصندوق عشان يفضل موجود حتى لو الصندوق مسحه أو اتغيّر)
    @Volatile private var cloudHistory: List<HistoryItem> = emptyList()

    private fun mergeHistory(box: List<HistoryItem>, cloud: List<HistoryItem>): List<HistoryItem> {
        val seen = HashSet<String>()
        val out = ArrayList<HistoryItem>()
        (box + cloud).forEach { if (seen.add("${it.date}|${it.time}|${it.dose}")) out.add(it) }
        return out.sortedByDescending { it.date + it.time }
    }

    fun setCloudHistory(list: List<HistoryItem>) {
        cloudHistory = list
        _state.update { it.copy(history = mergeHistory(it.history, list)) }
    }
    private var batteryLowNotified = false
    private var intervalSynced = false

    /** للمنبّهات اللي بتشتغل من برّه التطبيق (ممكن العملية تكون لسه ما بدأتش). */
    fun isConnectedNow(): Boolean = initialized && _state.value.connected

    fun isPending(index: Int): Boolean = initialized && _state.value.pending.getOrNull(index) == true

    // ---------------- حالة التحميل (شاشة اللوجو) ----------------

    private var loadingJob: Job? = null

    /** يشغّل شاشة اللوجو، ويقفلها لوحده بعد 6 ثواني لو الصندوق ما ردّش. */
    private fun beginLoading() {
        _state.update { it.copy(loading = true) }
        loadingJob?.cancel()
        loadingJob = scope.launch {
            delay(6000)
            _state.update { it.copy(loading = false) }
        }
    }

    private fun endLoading() {
        loadingJob?.cancel()
        _state.update { it.copy(loading = false) }
    }

    fun init(context: Context) {
        if (initialized) return
        initialized = true

        app = context.applicationContext
        Notifier.createChannels(app)

        // لما البلوتوث يتفتح تاني نرجع نتصل بآخر صندوق لوحدنا
        runCatching {
            app.registerReceiver(
                object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: Context, i: Intent) {
                        val st = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                        if (st == BluetoothAdapter.STATE_ON) tryAutoConnect()
                    }
                },
                android.content.IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
            )
        }

        client = MedicineBoxClient(
            onLine = ::handleLine,
            onDisconnected = { onUnexpectedDisconnect() }
        )
    }

    private fun adapter(): BluetoothAdapter? {
        val manager = app.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        return manager.adapter
    }

    private fun startKeepAliveService() {
        runCatching {
            ContextCompat.startForegroundService(app, Intent(app, BoxService::class.java))
        }
    }

    private fun stopKeepAliveService() {
        runCatching { app.stopService(Intent(app, BoxService::class.java)) }
    }

    // ---------------- الأجهزة المقترنة ----------------

    @SuppressLint("MissingPermission")
    fun loadDevices() {
        val bt = adapter()

        if (bt == null) {
            _state.update { it.copy(message = app.tr(R.string.msg_no_bluetooth)) }
            return
        }

        if (!bt.isEnabled) {
            _state.update { it.copy(message = app.tr(R.string.msg_bluetooth_off)) }
        }

        val list = runCatching {
            bt.bondedDevices.map { PairedDevice(it.name ?: it.address, it.address) }
        }.getOrDefault(emptyList())

        _state.update { it.copy(devices = list) }
        tryAutoConnect()
    }

    // ---------------- الاتصال ----------------

    // ---------------- حفظ آخر صندوق + إعادة الاتصال التلقائي ----------------

    private fun boxPrefs() = app.getSharedPreferences("khafagy_box", Context.MODE_PRIVATE)

    private fun lastDevice(): PairedDevice? {
        val p = boxPrefs()
        val addr = p.getString("last_addr", null) ?: return null
        return PairedDevice(p.getString("last_name", null) ?: addr, addr)
    }

    private fun saveLastDevice(d: PairedDevice) {
        boxPrefs().edit().putString("last_addr", d.address).putString("last_name", d.name)
            .putBoolean("manual_off", false).apply()
    }

    private fun manualOff() = boxPrefs().getBoolean("manual_off", false)

    /** بعد كام دقيقة من الفصل نبعت إشعار "الصندوق فصل" */
    fun alertAfterMinutes(ctx: Context): Int =
        ctx.getSharedPreferences("khafagy_box", Context.MODE_PRIVATE).getInt("alert_min", 3)

    fun setAlertAfterMinutes(ctx: Context, v: Int) {
        ctx.getSharedPreferences("khafagy_box", Context.MODE_PRIVATE).edit().putInt("alert_min", v).apply()
    }

    private fun hasConnectPermission() =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    private var reconnectJob: Job? = null
    private var alertJob: Job? = null

    private fun cancelReconnect() {
        reconnectJob?.cancel()
        alertJob?.cancel()
        reconnectJob = null
        alertJob = null
        _state.update { it.copy(reconnecting = false, reconnectAttempt = 0) }
    }

    /** محاولة اتصال واحدة. بترجّع true لو نجحت. */
    @SuppressLint("MissingPermission")
    private suspend fun attemptConnect(device: PairedDevice): Boolean {
        val c = client ?: return false
        val bt = adapter() ?: return false
        if (!bt.isEnabled || !hasConnectPermission()) return false

        val btDevice = runCatching { bt.getRemoteDevice(device.address) }.getOrNull() ?: return false

        var ok = false
        c.connect(btDevice).onSuccess {
            ok = true
            reconnectJob?.cancel()
            alertJob?.cancel()
            reconnectJob = null
            alertJob = null
            Notifier.clearDisconnected(app)
            startKeepAliveService()
            intervalSynced = false

            _state.update { s ->
                s.copy(
                    connected = true,
                    connecting = false,
                    reconnecting = false,
                    reconnectAttempt = 0,
                    deviceName = device.name
                )
            }

            beginLoading()
            c.send("STATUS?")
            c.send("HISTORY?")
        }
        return ok
    }

    /** بيحاول يرجع يتصل بتأخير متزايد (3 ثواني، 6، 12... لحد دقيقة)، وبيبعت إشعار لو الفصل طوّل. */
    private fun startReconnect(firstDelayMs: Long) {
        val device = lastDevice() ?: return
        if (reconnectJob?.isActive == true) return

        _state.update { it.copy(reconnecting = true, reconnectAttempt = 0, deviceName = device.name) }
        startKeepAliveService()

        alertJob?.cancel()
        alertJob = scope.launch {
            delay(alertAfterMinutes(app) * 60_000L)
            if (!_state.value.connected) Notifier.notifyDisconnected(app)
        }

        reconnectJob = scope.launch {
            var attempt = 0
            var wait = firstDelayMs

            while (isActive && attempt < MAX_RECONNECT_ATTEMPTS) {
                if (wait > 0) delay(wait)

                // البلوتوث مقفول: مفيش فايدة من المحاولة. نوقف ونستنى لما يتفتح (بنسمع لده تحت).
                if (adapter()?.isEnabled == false) {
                    _state.update { it.copy(reconnecting = false, reconnectAttempt = 0) }
                    stopKeepAliveService()
                    return@launch
                }

                attempt++
                _state.update { it.copy(reconnectAttempt = attempt) }

                if (attemptConnect(device)) return@launch

                wait = minOf(3_000L shl (attempt - 1).coerceAtMost(5), 60_000L)
            }

            // استسلمنا: نوقف المحاولات ونبلّغ المستخدم
            _state.update { it.copy(reconnecting = false, reconnectAttempt = 0) }
            alertJob?.cancel()
            stopKeepAliveService()
            Notifier.notifyDisconnected(app)
        }
    }

    private fun onUnexpectedDisconnect() {
        loadingJob?.cancel()

        _state.update {
            it.copy(connected = false, connecting = false, loading = false)
        }

        if (manualOff() || lastDevice() == null) {
            stopKeepAliveService()
            _state.update { it.copy(message = app.tr(R.string.msg_disconnected)) }
            Notifier.notifyDisconnected(app)
        } else {
            startReconnect(firstDelayMs = 3_000L)
        }
    }

    /** بيتنادى لما التطبيق يفتح وإذن البلوتوث موجود: يرجع يتصل بآخر صندوق لوحده. */
    fun tryAutoConnect() {
        if (!initialized) return
        val s = _state.value
        if (s.connected || s.connecting || s.reconnecting) return
        if (manualOff() || !hasConnectPermission()) return
        if (lastDevice() == null) return

        startReconnect(firstDelayMs = 0L)
    }

    // ---------------- الاتصال ----------------

    fun connect(device: PairedDevice) {
        saveLastDevice(device)
        cancelReconnect()

        _state.update { it.copy(connecting = true) }

        scope.launch {
            if (!attemptConnect(device)) {
                _state.update { s ->
                    s.copy(
                        connecting = false,
                        message = app.tr(R.string.msg_connect_failed)
                    )
                }
            }
        }
    }

    fun disconnect() {
        boxPrefs().edit().putBoolean("manual_off", true).apply()
        cancelReconnect()
        client?.close()
        stopKeepAliveService()
        Notifier.clearDisconnected(app)
        loadingJob?.cancel()
        _state.update { it.copy(connected = false, connecting = false, loading = false) }
    }

    // ---------------- الأوامر ----------------

    fun confirm(index: Int) {
        // رد فعل فوري للمستخدم. حالة "اتاخدت" الحقيقية بتيجي من الصندوق نفسه،
        // مش بنفترضها هنا عشان ما نعرضش جرعة اتاخدت وهي لسه ما اتأكدتش
        _state.update { it.copy(message = app.tr(R.string.ev_confirming, (index + 1).toString())) }
        client?.send("CONFIRM,${index + 1}")
        // 8.14: التأكيد من التطبيق يقفل إشعار الجرعة ويوقف التكرار والتأجيل
        runCatching {
            DoseAlarms.resetSnooze(app, index)
            Notifier.cancelDose(app, index + 1)
        }
    }

    fun setCount(count: Int) = client?.send("SETCOUNT,$count")

    /** "كل X ساعات": الصندوق يفتح الدرج بعد [minutes] دقيقة (0 = إلغاء). slot من 0 إلى 3 */
    fun sendSetIn(slot: Int, minutes: Int): Boolean {
        val c = client ?: return false
        if (!initialized || !_state.value.connected) return false
        c.send("SETIN,${slot + 1},$minutes")
        return true
    }

    /** doseNumber من 1 إلى 4 */
    fun setTime(doseNumber: Int, hour: Int, minute: Int) =
        client?.send("SETTIME,$doseNumber,$hour,$minute")

    fun refreshHistory() {
        if (!_state.value.connected) return
        beginLoading()
        client?.send("HISTORY?")
    }

    /** يضبط ساعة الصندوق (RTC) على وقت الموبايل الحالي */
    fun syncBoxClock() {
        val c = TravelMode.calendar(app)

        // Locale.US عشان الأرقام تتبعت إنجليزي حتى لو الموبايل عربي
        val command = String.format(
            java.util.Locale.US,
            "SETRTC,%d,%d,%d,%d,%d,%d",
            c.get(java.util.Calendar.YEAR),
            c.get(java.util.Calendar.MONTH) + 1,
            c.get(java.util.Calendar.DAY_OF_MONTH),
            c.get(java.util.Calendar.HOUR_OF_DAY),
            c.get(java.util.Calendar.MINUTE),
            c.get(java.util.Calendar.SECOND)
        )

        client?.send(command)
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    // ---------------- قراءة رسائل الصندوق ----------------

    private fun handleLine(line: String) {
        val p = line.split(",")

        when (p[0]) {
            // STATUS,count,pendingMask,servoMask,h1,m1,h2,m2,h3,m3,h4,m4
            "STATUS" -> {
                if (p.size < 12) return

                val count = p[1].toIntOrNull() ?: return
                val pendingMask = p[2].toIntOrNull() ?: return

                val slots = List(4) { i ->
                    DoseSlot(
                        p[4 + 2 * i].toIntOrNull() ?: 0,
                        p[5 + 2 * i].toIntOrNull() ?: 0
                    )
                }

                MealPlan.onStatus(app)

                val newPending = List(4) { i -> (pendingMask shr i) and 1 == 1 }
                val oldPending = _state.value.pending

                // إشعار عند حلول موعد جرعة، وإلغاؤه عند تأكيدها
                for (i in 0 until 4) {
                    if (newPending[i] && !oldPending[i]) {
                        val time = "%02d:%02d".format(slots[i].hour, slots[i].minute)
                        Notifier.notifyDose(app, i + 1, time)
                        DoseAlarms.scheduleRepeat(app, i, time, 1)
                    }

                    if (!newPending[i] && oldPending[i]) {
                        Notifier.cancelDose(app, i + 1)
                    }
                }

                // نحفظ المواعيد عند الموبايل ونضبط المنبّهات الاحتياطية
                DoseAlarms.update(app, count, slots)

                // أول STATUS بعد الاتصال: نبعت للصندوق مواعيد "كل X ساعات" المحفوظة
                if (!intervalSynced) {
                    intervalSynced = true
                    IntervalDoses.syncAll(app)
                }

                // الويدجت: الجرعات المعلّقة دلوقتي
                WidgetData.savePending(app, newPending)
                KhafagyWidgets.updateAll(app)

                // آخر خانة في STATUS: ساعة الصندوق (yyyy-mm-dd hh:mm:ss)
                val boxTime = p.getOrNull(12)?.trim()?.takeIf { it.isNotEmpty() }

                _state.update {
                    it.copy(
                        doseCount = count,
                        pending = newPending,
                        slots = slots,
                        boxTime = boxTime
                    )
                }
            }

            // EVENT,DUE|TAKEN|MISSED,n
            "EVENT" -> {
                if (p.size < 3) return

                val n = p[2]

                val msg = when (p[1]) {
                    "DUE" -> app.tr(R.string.ev_due, n)
                    "TAKEN" -> app.tr(R.string.ev_taken, n)
                    "MISSED" -> app.tr(R.string.ev_missed, n)
                    "TAMPER" -> {
                        val t = app.tr(R.string.ev_tamper, n)
                        Notifier.notifyAlert(app, Notifier.TAMPER_NOTIFICATION_ID, app.tr(R.string.notif_tamper_title), t)
                        t
                    }
                    "EARLY" -> app.tr(R.string.ev_early, n)
                    else -> null
                }

                if (msg != null) {
                    _state.update { it.copy(message = msg) }
                }

                if (p[1] == "TAKEN") {
                    MedStore.onTaken(app, n.toIntOrNull() ?: 0)
                    FoodAlerts.onTaken(app, n.toIntOrNull() ?: 0)
                    IntervalDoses.onTaken(app, (n.trim().toIntOrNull() ?: 0) - 1)
                }

                WidgetData.onEvent(app, p[1], n.trim().toIntOrNull() ?: 0)
                KhafagyWidgets.updateAll(app)

                if (p[1] == "TAKEN" || p[1] == "MISSED") client?.send("HISTORY?")
            }

            // BATTERY,percent,millivolts (الصندوق بيبعتها لو فيه حساس بطارية)
            "BATTERY" -> {
                val pct = p.getOrNull(1)?.trim()?.toIntOrNull() ?: return
                val low = pct <= 20

                if (low && !batteryLowNotified) {
                    batteryLowNotified = true
                    Notifier.notifyAlert(
                        app,
                        Notifier.BATTERY_NOTIFICATION_ID,
                        app.tr(R.string.notif_batt_title),
                        app.tr(R.string.notif_batt_text, pct.toString())
                    )
                } else if (pct >= 30) {
                    batteryLowNotified = false
                }

                _state.update { it.copy(batteryPercent = pct) }
            }

            "HISTORY_BEGIN" -> historyBuffer.clear()

            // HISTORY,dose,TAKEN|MISSED,yyyy-mm-dd,HH:MM,epoch
            "HISTORY" -> {
                if (p.size < 5) return

                val dose = p[1].toIntOrNull() ?: return

                historyBuffer.add(
                    HistoryItem(
                        dose = dose,
                        taken = p[2] == "TAKEN",
                        date = p[3],
                        time = p[4]
                    )
                )
            }

            "HISTORY_END" -> {
                val sorted = historyBuffer.sortedByDescending { it.date + it.time }
                _state.update { it.copy(history = mergeHistory(sorted, cloudHistory)) }
                CloudSync.pushHistory(app, sorted)
                WidgetData.saveToday(app, sorted)
                KhafagyWidgets.updateAll(app)
                endLoading()
            }

            "OK" -> {
                when (p.getOrNull(1)) {
                    "SETTIME", "SETCOUNT" ->
                        _state.update { it.copy(message = app.tr(R.string.msg_saved)) }

                    "SETRTC" ->
                        _state.update { it.copy(message = app.tr(R.string.msg_rtc_set)) }
                }
            }

            "ERR" -> {
                _state.update { it.copy(message = app.tr(R.string.msg_box_error, p.getOrNull(1) ?: "")) }
            }
        }
    }
}
