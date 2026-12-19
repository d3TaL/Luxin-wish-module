package io.github.d3tal.luxin.wish.adb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import androidx.core.app.ServiceCompat
import io.github.d3tal.luxin.wish.MainActivity
import io.github.muntashirakon.adb.android.AdbMdns
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service that powers single-device Wireless ADB workflows:
 * 1. Pairing mode: listens for `_adb-tls-pairing._tcp` via mDNS and surfaces a Direct Reply
 *    notification so the user can enter the 6-digit code without dismissing Android's pairing dialog.
 * 2. Capture mode: keeps the ADB TLS logcat stream alive while the user switches to Genshin Impact
 *    and opens Wish History.
 */
class AdbForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null
    private var pairingMdns: AdbMdns? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var currentPairingEndpoint: AdbEndpoint? = null

    private val notificationManager: NotificationManager by lazy {
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_PAIRING -> handleStartPairing()
            ACTION_SUBMIT_PAIRING_CODE -> handleSubmitPairingCode(intent)
            ACTION_START_CAPTURE -> {
                val manualHost = intent.getStringExtra(EXTRA_MANUAL_HOST)
                val manualPort = intent.getIntExtra(EXTRA_MANUAL_PORT, -1).takeIf { it > 0 }
                val skipExisting = intent.getBooleanExtra(EXTRA_SKIP_EXISTING_DUMP, false)
                handleStartCapture(manualHost, manualPort, skipExisting)
            }
            ACTION_STOP -> {
                DiagnosticLogStore.log(TAG, "Остановка сервиса по запросу пользователя")
                stopAllWork(resetToIdle = true)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopAllWork(resetToIdle = false)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handleStartPairing() {
        stopAllWork(resetToIdle = false)
        acquireMulticastLock()

        AdbSessionRepository.update {
            it.copy(
                phase = AdbPhase.SearchingPairingService,
                discoveredPairing = null
            )
        }
        DiagnosticLogStore.log(TAG, "Поиск сервиса сопряжения _adb-tls-pairing._tcp…")

        startForegroundCompat(
            buildSimpleNotification(
                channelId = CHANNEL_PAIRING,
                title = "Поиск сервиса сопряжения",
                text = "Откройте «Отладка по Wi-Fi → Подключить устройство по коду»"
            )
        )

        val mdns = AdbMdns(applicationContext, AdbMdns.SERVICE_TYPE_TLS_PAIRING) { hostAddress, port ->
            if (hostAddress != null && port > 0) {
                val host = hostAddress.hostAddress ?: "127.0.0.1"
                val endpoint = AdbEndpoint(host, port)
                if (endpoint != currentPairingEndpoint) {
                    currentPairingEndpoint = endpoint
                    DiagnosticLogStore.log(TAG, "Обнаружен сервис сопряжения: $host:$port")
                    AdbSessionRepository.update {
                        it.copy(
                            discoveredPairing = endpoint,
                            phase = AdbPhase.PairingServiceFound(endpoint)
                        )
                    }
                    notificationManager.notify(
                        NOTIFICATION_ID,
                        buildPairingReplyNotification(endpoint)
                    )
                }
            }
        }
        pairingMdns = mdns
        runCatching { mdns.start() }.onFailure { err ->
            DiagnosticLogStore.log(TAG, "Не удалось запустить mDNS pairing: ${err.message}")
            AdbSessionRepository.setPhase(
                AdbPhase.Error("Не удалось запустить поиск mDNS: ${err.message}. Введите порт и код вручную.")
            )
            stopAllWork(resetToIdle = false)
            stopSelf()
        }
    }

    private fun handleSubmitPairingCode(intent: Intent) {
        val remoteInput = RemoteInput.getResultsFromIntent(intent)
        val codeFromReply = remoteInput?.getCharSequence(KEY_PAIRING_CODE)?.toString()
        val code = (codeFromReply ?: intent.getStringExtra(EXTRA_PAIRING_CODE)).orEmpty()

        val host = intent.getStringExtra(EXTRA_MANUAL_HOST)
            ?: currentPairingEndpoint?.host
            ?: AdbSessionRepository.state.value.discoveredPairing?.host
            ?: "127.0.0.1"
        val port = intent.getIntExtra(EXTRA_MANUAL_PORT, -1).takeIf { it > 0 }
            ?: currentPairingEndpoint?.port
            ?: AdbSessionRepository.state.value.discoveredPairing?.port
            ?: -1

        val endpoint = AdbEndpoint(host, port)
        stopMdnsAndLock()
        activeJob?.cancel()

        startForegroundCompat(
            buildSimpleNotification(
                channelId = CHANNEL_PAIRING,
                title = "Выполняется сопряжение…",
                text = "Подключение к $host:$port"
            )
        )
        AdbSessionRepository.setPhase(AdbPhase.PairingInProgress(endpoint))

        activeJob = serviceScope.launch {
            val result = WirelessAdbClient.pair(applicationContext, host, port, code)
            result.fold(
                onSuccess = {
                    AdbSessionRepository.update {
                        it.copy(
                            isPaired = true,
                            phase = AdbPhase.PairedSuccess
                        )
                    }
                    postResultNotification(
                        title = "Сопряжение выполнено",
                        text = "Вернитесь в модуль Luxin, чтобы получить ссылку молитв."
                    )
                    stopForegroundCompat()
                    stopSelf()
                },
                onFailure = { err ->
                    val (msg, _) = WirelessAdbClient.formatUserFriendlyError(err)
                    AdbSessionRepository.setPhase(AdbPhase.Error(msg, requiresPairing = true))
                    postResultNotification(
                        title = "Ошибка сопряжения",
                        text = msg
                    )
                    stopForegroundCompat()
                    stopSelf()
                }
            )
        }
    }

    private fun handleStartCapture(
        manualHost: String?,
        manualPort: Int?,
        skipExistingDump: Boolean
    ) {
        stopAllWork(resetToIdle = false)
        acquireMulticastLock()

        startForegroundCompat(
            buildSimpleNotification(
                channelId = CHANNEL_CAPTURE,
                title = "Подключение к Wireless ADB",
                text = "Поиск локального отладчика…"
            )
        )

        activeJob = serviceScope.launch {
            try {
                val outcome = WirelessAdbClient.captureWishUrl(
                    context = applicationContext,
                    manualHost = manualHost,
                    manualPort = manualPort,
                    skipExistingDump = skipExistingDump,
                    onStatus = { phase ->
                        AdbSessionRepository.setPhase(phase)
                        when (phase) {
                            is AdbPhase.Connecting -> {
                                notificationManager.notify(
                                    NOTIFICATION_ID,
                                    buildSimpleNotification(
                                        channelId = CHANNEL_CAPTURE,
                                        title = "Подключение к Wireless ADB",
                                        text = phase.detail
                                    )
                                )
                            }
                            is AdbPhase.ScanningExistingLogs -> {
                                notificationManager.notify(
                                    NOTIFICATION_ID,
                                    buildSimpleNotification(
                                        channelId = CHANNEL_CAPTURE,
                                        title = "Проверка лога",
                                        text = "Ищем недавнюю ссылку истории молитв…"
                                    )
                                )
                            }
                            is AdbPhase.WaitingForWishHistory -> {
                                if (phase.candidateLines == 0) {
                                    notificationManager.notify(
                                        NOTIFICATION_ID,
                                        buildSimpleNotification(
                                            channelId = CHANNEL_CAPTURE,
                                            title = "Ожидание ссылки молитв",
                                            text = "Откройте в Genshin Impact: Молитвы → История"
                                        )
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
                )

                val capturedAt = System.currentTimeMillis()
                AdbSessionRepository.setPhase(
                    AdbPhase.Captured(
                        parsed = outcome.parsed,
                        capturedAtMs = capturedAt,
                        fromExistingLog = outcome.fromExistingLog
                    )
                )
                postResultNotification(
                    title = "Ссылка молитв получена!",
                    text = "Нажмите, чтобы вернуться и передать её в Luxin."
                )
            } catch (e: CancellationException) {
                DiagnosticLogStore.log(TAG, "Операция перехвата отменена")
                AdbSessionRepository.setPhase(AdbPhase.Idle)
            } catch (e: Throwable) {
                DiagnosticLogStore.log(TAG, "Ошибка перехвата: ${e.javaClass.simpleName}: ${e.message}")
                val (msg, needsPair) = WirelessAdbClient.formatUserFriendlyError(e)
                if (needsPair) {
                    LuxinAdbConnectionManager.setPairedFlag(applicationContext, false)
                    AdbSessionRepository.setPaired(false)
                }
                AdbSessionRepository.setPhase(AdbPhase.Error(msg, requiresPairing = needsPair))
                postResultNotification(
                    title = "Не удалось получить ссылку",
                    text = msg
                )
            } finally {
                releaseMulticastLock()
                stopForegroundCompat()
                stopSelf()
            }
        }
    }

    private fun stopAllWork(resetToIdle: Boolean) {
        activeJob?.cancel()
        activeJob = null
        // Close only the previously active stream so any blocked readLine() unblocks immediately
        // without racing against a newly started session.
        val detachedStream = WirelessAdbClient.detachActiveStream()
        if (detachedStream != null) {
            Thread { runCatching { detachedStream.close() } }.start()
        }
        stopMdnsAndLock()
        currentPairingEndpoint = null
        if (resetToIdle) {
            AdbSessionRepository.setPhase(AdbPhase.Idle)
        }
    }

    private fun stopMdnsAndLock() {
        runCatching { pairingMdns?.stop() }
        pairingMdns = null
        releaseMulticastLock()
    }

    private fun acquireMulticastLock() {
        if (multicastLock?.isHeld == true) return
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        multicastLock = runCatching {
            wifi.createMulticastLock("luxin_wish_adb_mdns").apply {
                setReferenceCounted(false)
                acquire()
            }
        }.getOrNull()
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        multicastLock = null
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
    }

    private fun ensureNotificationChannels() {
        val pairingChannel = NotificationChannel(
            CHANNEL_PAIRING,
            "Сопряжение Wireless ADB",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Ввод 6-значного кода сопряжения прямо из шторки уведомлений"
        }

        val captureChannel = NotificationChannel(
            CHANNEL_CAPTURE,
            "Перехват ссылки молитв",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Статус фонового чтения logcat при открытии истории молитв"
        }

        notificationManager.createNotificationChannel(pairingChannel)
        notificationManager.createNotificationChannel(captureChannel)
    }

    private fun openAppPendingIntent(): PendingIntent {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            this,
            REQ_OPEN_APP,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun stopServicePendingIntent(): PendingIntent {
        val intent = Intent(this, AdbForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        return PendingIntent.getService(
            this,
            REQ_STOP,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildSimpleNotification(
        channelId: String,
        title: String,
        text: String
    ): Notification {
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPendingIntent())
            .addAction(0, "Отмена", stopServicePendingIntent())
            .build()
    }

    private fun buildPairingReplyNotification(endpoint: AdbEndpoint): Notification {
        val remoteInput = RemoteInput.Builder(KEY_PAIRING_CODE)
            .setLabel("6-значный код сопряжения")
            .build()

        val replyIntent = Intent(this, AdbForegroundService::class.java).apply {
            action = ACTION_SUBMIT_PAIRING_CODE
            putExtra(EXTRA_MANUAL_HOST, endpoint.host)
            putExtra(EXTRA_MANUAL_PORT, endpoint.port)
        }

        val replyPendingIntent = PendingIntent.getService(
            this,
            REQ_REPLY,
            replyIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Ввести код",
            replyPendingIntent
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(false)
            .build()

        return NotificationCompat.Builder(this, CHANNEL_PAIRING)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle("Сервис сопряжения найден (порт ${endpoint.port})")
            .setContentText("Нажмите «Ввести код» и введите 6 цифр с экрана, не закрывая Настройки.")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "Нажмите «Ввести код» и введите 6 цифр с экрана, не закрывая окно Настроек."
                )
            )
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openAppPendingIntent())
            .addAction(replyAction)
            .addAction(0, "Отмена", stopServicePendingIntent())
            .build()
    }

    private fun postResultNotification(title: String, text: String) {
        val notification = NotificationCompat.Builder(this, CHANNEL_PAIRING)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openAppPendingIntent())
            .build()
        notificationManager.notify(RESULT_NOTIFICATION_ID, notification)
    }

    companion object {
        private const val TAG = "ADB-Svc"
        private const val CHANNEL_PAIRING = "luxin_wish_adb_pairing"
        private const val CHANNEL_CAPTURE = "luxin_wish_adb_capture"
        private const val NOTIFICATION_ID = 4101
        private const val RESULT_NOTIFICATION_ID = 4102
        private const val REQ_OPEN_APP = 100
        private const val REQ_STOP = 101
        private const val REQ_REPLY = 102

        const val KEY_PAIRING_CODE = "key_pairing_code"
        const val ACTION_START_PAIRING = "io.github.d3tal.luxin.wish.action.START_PAIRING"
        const val ACTION_SUBMIT_PAIRING_CODE = "io.github.d3tal.luxin.wish.action.SUBMIT_PAIRING_CODE"
        const val ACTION_START_CAPTURE = "io.github.d3tal.luxin.wish.action.START_CAPTURE"
        const val ACTION_STOP = "io.github.d3tal.luxin.wish.action.STOP"

        const val EXTRA_MANUAL_HOST = "extra_manual_host"
        const val EXTRA_MANUAL_PORT = "extra_manual_port"
        const val EXTRA_PAIRING_CODE = "extra_pairing_code"
        const val EXTRA_SKIP_EXISTING_DUMP = "extra_skip_existing_dump"

        fun startPairing(context: Context) {
            val intent = Intent(context, AdbForegroundService::class.java).apply {
                action = ACTION_START_PAIRING
            }
            context.startForegroundService(intent)
        }

        fun submitPairingCode(context: Context, host: String, port: Int, code: String) {
            val intent = Intent(context, AdbForegroundService::class.java).apply {
                action = ACTION_SUBMIT_PAIRING_CODE
                putExtra(EXTRA_MANUAL_HOST, host)
                putExtra(EXTRA_MANUAL_PORT, port)
                putExtra(EXTRA_PAIRING_CODE, code)
            }
            context.startForegroundService(intent)
        }

        fun startCapture(
            context: Context,
            manualHost: String? = null,
            manualPort: Int? = null,
            skipExistingDump: Boolean = false
        ) {
            val intent = Intent(context, AdbForegroundService::class.java).apply {
                action = ACTION_START_CAPTURE
                manualHost?.let { putExtra(EXTRA_MANUAL_HOST, it) }
                manualPort?.let { putExtra(EXTRA_MANUAL_PORT, it) }
                putExtra(EXTRA_SKIP_EXISTING_DUMP, skipExistingDump)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, AdbForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }
}
