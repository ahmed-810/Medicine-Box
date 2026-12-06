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
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// ======================= الإشعارات =======================

object Notifier {
    const val CHANNEL_DOSE = "dose_alerts"
    const val CHANNEL_CONNECTION = "box_connection"

    const val SERVICE_NOTIFICATION_ID = 1
    private const val DISCONNECTED_NOTIFICATION_ID = 2
    private const val DOSE_NOTIFICATION_BASE = 100

    fun createChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return

        val nm = ctx.getSystemService(NotificationManager::class.java)

        val dose = NotificationChannel(
            CHANNEL_DOSE,
            ctx.tr(R.string.ch_dose_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = ctx.tr(R.string.ch_dose_desc)
            enableVibration(true)
        }

        val connection = NotificationChannel(
            CHANNEL_CONNECTION,
            ctx.tr(R.string.ch_conn_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = ctx.tr(R.string.ch_conn_desc)
        }

        nm.createNotificationChannel(dose)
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

    /** إشعار موعد الدواء: رقم الجرعة ورقم الصندوق ووقت الجرعة */
    @SuppressLint("MissingPermission")
    fun notifyDose(ctx: Context, doseNumber: Int, time: String) {
        if (!canNotify(ctx)) return

        // كل جرعة لها صندوقها: الجرعة n تفتح الصندوق n
        val text = ctx.tr(R.string.notif_dose_text, doseNumber.toString(), time)

        val notification = NotificationCompat.Builder(ctx, CHANNEL_DOSE)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(ctx.tr(R.string.notif_dose_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(ctx))
            .build()

        NotificationManagerCompat.from(ctx)
            .notify(DOSE_NOTIFICATION_BASE + doseNumber, notification)
    }

    fun cancelDose(ctx: Context, doseNumber: Int) {
        NotificationManagerCompat.from(ctx).cancel(DOSE_NOTIFICATION_BASE + doseNumber)
    }

    @SuppressLint("MissingPermission")
    fun notifyDisconnected(ctx: Context) {
        if (!canNotify(ctx)) return

        val text = ctx.tr(R.string.notif_disc_text)

        val notification = NotificationCompat.Builder(ctx, CHANNEL_DOSE)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(ctx.tr(R.string.notif_disc_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openAppIntent(ctx))
            .build()

        NotificationManagerCompat.from(ctx).notify(DISCONNECTED_NOTIFICATION_ID, notification)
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

    private lateinit var app: Context
    private var client: MedicineBoxClient? = null
    private var initialized = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val historyBuffer = mutableListOf<HistoryItem>()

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

        client = MedicineBoxClient(
            onLine = ::handleLine,
            onDisconnected = {
                stopKeepAliveService()

                _state.update {
                    it.copy(
                        connected = false,
                        connecting = false,
                        loading = false,
                        message = app.tr(R.string.msg_disconnected)
                    )
                }

                Notifier.notifyDisconnected(app)
            }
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
    }

    // ---------------- الاتصال ----------------

    @SuppressLint("MissingPermission")
    fun connect(device: PairedDevice) {
        val c = client ?: return
        val btDevice = adapter()?.getRemoteDevice(device.address) ?: return

        _state.update { it.copy(connecting = true) }

        scope.launch {
            c.connect(btDevice)
                .onSuccess {
                    Notifier.clearDisconnected(app)
                    startKeepAliveService()

                    _state.update { s ->
                        s.copy(connected = true, connecting = false, deviceName = device.name)
                    }

                    beginLoading()
                    c.send("STATUS?")
                    c.send("HISTORY?")
                }
                .onFailure {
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
        client?.close()
        stopKeepAliveService()
        loadingJob?.cancel()
        _state.update { it.copy(connected = false, connecting = false, loading = false) }
    }

    // ---------------- الأوامر ----------------

    fun confirm(index: Int) = client?.send("CONFIRM,${index + 1}")

    fun setCount(count: Int) = client?.send("SETCOUNT,$count")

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
        val c = java.util.Calendar.getInstance()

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

                val newPending = List(4) { i -> (pendingMask shr i) and 1 == 1 }
                val oldPending = _state.value.pending

                // إشعار عند حلول موعد جرعة، وإلغاؤه عند تأكيدها
                for (i in 0 until 4) {
                    if (newPending[i] && !oldPending[i]) {
                        val time = "%02d:%02d".format(slots[i].hour, slots[i].minute)
                        Notifier.notifyDose(app, i + 1, time)
                    }

                    if (!newPending[i] && oldPending[i]) {
                        Notifier.cancelDose(app, i + 1)
                    }
                }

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
                    else -> null
                }

                if (msg != null) {
                    _state.update { it.copy(message = msg) }
                }

                if (p[1] != "DUE") client?.send("HISTORY?")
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
                _state.update { it.copy(history = sorted) }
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
