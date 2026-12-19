package io.github.d3tal.luxin.wish.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.d3tal.luxin.wish.adb.AdbForegroundService
import io.github.d3tal.luxin.wish.adb.AdbSessionRepository
import io.github.d3tal.luxin.wish.adb.DiagnosticLogStore
import io.github.d3tal.luxin.wish.adb.LocalLogcatReader
import io.github.d3tal.luxin.wish.adb.LocalLogcatResult
import io.github.d3tal.luxin.wish.adb.LuxinAdbConnectionManager
import io.github.d3tal.luxin.wish.adb.NetworkEnvironment
import io.github.d3tal.luxin.wish.contract.LuxinWishContract
import io.github.d3tal.luxin.wish.launcher.GenshinLauncher
import io.github.d3tal.luxin.wish.parser.ParsedWishUrl
import io.github.d3tal.luxin.wish.settings.ModulePrefsStore
import io.github.d3tal.luxin.wish.ui.theme.LuxinColors
import io.github.d3tal.luxin.wish.ui.theme.Spacing
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class ExporterTab(val title: String) {
    WIRELESS_ADB("Wireless ADB"),
    MANUAL("Вручную")
}

private sealed interface LocalReadUiState {
    data object Idle : LocalReadUiState
    data object Reading : LocalReadUiState
    data class Captured(val parsed: ParsedWishUrl, val capturedAtMs: Long) : LocalReadUiState
    data class Failed(val message: String) : LocalReadUiState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WishExporterScreen(
    isModuleMode: Boolean,
    autoCaptureRequested: Boolean,
    launchToken: Int,
    onCancel: () -> Unit,
    onDeliverResult: (ParsedWishUrl, String, Long) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var selectedTab by rememberSaveable { mutableStateOf(ExporterTab.WIRELESS_ADB) }
    var showDebugLogs by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var isResumed by remember { mutableStateOf(false) }
    var lastAutoReadToken by rememberSaveable { mutableIntStateOf(-1) }
    var localReadState by remember { mutableStateOf<LocalReadUiState>(LocalReadUiState.Idle) }
    var localReadJob by remember { mutableStateOf<Job?>(null) }

    val adbState by AdbSessionRepository.state.collectAsStateWithLifecycle()
    val logLines by DiagnosticLogStore.lines.collectAsStateWithLifecycle()
    val modulePrefs by ModulePrefsStore.state.collectAsStateWithLifecycle()

    var networkStatus by remember { mutableStateOf(NetworkEnvironment.inspect(context)) }
    var hasNotifPermission by remember { mutableStateOf(checkNotificationPermission(context)) }
    var isGenshinInstalled by remember { mutableStateOf(GenshinLauncher.isInstalled(context)) }

    fun refreshEnvironment() {
        networkStatus = NetworkEnvironment.inspect(context)
        hasNotifPermission = checkNotificationPermission(context)
        isGenshinInstalled = GenshinLauncher.isInstalled(context)
        AdbSessionRepository.setPaired(LuxinAdbConnectionManager.isPaired(context))
        ModulePrefsStore.refresh(context)
    }

    fun copyToClipboard(label: String, text: String, toastText: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
    }

    fun triggerLocalLogcatRead(allowAutoDeliver: Boolean, initialDelayMs: Long = 0L) {
        if (localReadJob?.isActive == true) return
        localReadState = LocalReadUiState.Reading
        // Launch in composition scope (NOT LaunchedEffect(isResumed)) so the system READ_LOGS
        // consent dialog pausing MainActivity does not cancel the pending logcat read.
        localReadJob = scope.launch {
            if (initialDelayMs > 0L) {
                delay(initialDelayMs)
            }
            when (val res = LocalLogcatReader.readLatestWishUrl(context)) {
                is LocalLogcatResult.Success -> {
                    localReadState = LocalReadUiState.Captured(res.parsed, res.capturedAtMs)
                    if (allowAutoDeliver && isModuleMode && ModulePrefsStore.state.value.autoDeliverToLuxin) {
                        onDeliverResult(res.parsed, LuxinWishContract.SOURCE_LOCAL_LOGCAT, res.capturedAtMs)
                    }
                }
                LocalLogcatResult.PermissionMissing -> {
                    ModulePrefsStore.refresh(context)
                    localReadState = LocalReadUiState.Failed(
                        "Разрешение READ_LOGS не выдано. Активируйте его в «Настройках модуля»."
                    )
                }
                is LocalLogcatResult.NotFound -> {
                    localReadState = LocalReadUiState.Failed(res.message)
                }
                is LocalLogcatResult.Error -> {
                    localReadState = LocalReadUiState.Failed(res.message)
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    isResumed = true
                    refreshEnvironment()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    isResumed = false
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Auto-read from local logcat when opened from Luxin / overlay with no-ADB mode enabled.
    LaunchedEffect(launchToken, isResumed, showSettings) {
        if (!isResumed || showSettings || lastAutoReadToken == launchToken) return@LaunchedEffect
        val prefsNow = ModulePrefsStore.refresh(context)
        val shouldAutoRead = prefsNow.isNoAdbReady &&
            (autoCaptureRequested || (isModuleMode && prefsNow.autoReadOnLuxinLaunch))
        if (shouldAutoRead) {
            lastAutoReadToken = launchToken
            triggerLocalLogcatRead(allowAutoDeliver = true, initialDelayMs = 250L)
        }
    }

    if (showSettings) {
        BackHandler {
            refreshEnvironment()
            showSettings = false
        }
        ModuleSettingsScreen(
            prefs = modulePrefs,
            isAdbPaired = adbState.isPaired,
            isAdbBusy = adbState.isBusy,
            onBack = {
                refreshEnvironment()
                showSettings = false
            },
            onCopyCommand = { cmd ->
                copyToClipboard(
                    label = "ADB grant READ_LOGS",
                    text = cmd,
                    toastText = "Команда скопирована в буфер"
                )
            },
            onRefreshStatus = ::refreshEnvironment,
            onSetReadWithoutAdb = { enabled ->
                ModulePrefsStore.setReadWithoutAdbEnabled(context, enabled)
            },
            onSetAutoReadOnLuxinLaunch = { enabled ->
                ModulePrefsStore.setAutoReadOnLuxinLaunch(context, enabled)
            },
            onSetAutoDeliverToLuxin = { enabled ->
                ModulePrefsStore.setAutoDeliverToLuxin(context, enabled)
            }
        )
        return
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted || checkNotificationPermission(context)
    }

    fun readClipboard(): String? {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val text = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
        if (text.isNullOrBlank()) {
            Toast.makeText(context, "Буфер обмена пуст", Toast.LENGTH_SHORT).show()
        }
        return text
    }

    fun openDeveloperOptions() {
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching { context.startActivity(devIntent); true }.getOrDefault(false)
        if (!launched) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            Toast.makeText(
                context,
                "Откройте «О телефоне → Номер сборки» (7 нажатий), чтобы включить Параметры разработчика",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    titleContentColor = MaterialTheme.colorScheme.onSurface
                ),
                navigationIcon = {
                    if (isModuleMode) {
                        IconButton(onClick = onCancel) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Назад"
                            )
                        }
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "Luxin · Молитвы",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = if (isModuleMode) "Модуль получения URL" else "Автономный режим",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showDebugLogs = !showDebugLogs }) {
                        Icon(
                            imageVector = Icons.Default.BugReport,
                            contentDescription = "Диагностика",
                            tint = if (showDebugLogs) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    IconButton(onClick = { showSettings = true }) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Настройки модуля",
                            tint = if (modulePrefs.isNoAdbReady) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m)
        ) {
            if (showDebugLogs) {
                DebugLogPanel(
                    lines = logLines,
                    onCopyLog = {
                        copyToClipboard(
                            label = "Luxin Wish Diagnostics",
                            text = DiagnosticLogStore.fullText(),
                            toastText = "Лог диагностики скопирован"
                        )
                    },
                    onClearLog = { DiagnosticLogStore.clear() }
                )
            }

            // Prominent quick-capture card when "Read without ADB (READ_LOGS)" is activated
            if (modulePrefs.isNoAdbReady) {
                NoAdbCaptureCard(
                    state = localReadState,
                    isGenshinInstalled = isGenshinInstalled,
                    isModuleMode = isModuleMode,
                    onReadNow = { triggerLocalLogcatRead(allowAutoDeliver = false) },
                    onLaunchGenshin = {
                        val launched = GenshinLauncher.launch(context)
                        if (!launched) {
                            Toast.makeText(context, "Genshin Impact не найден на устройстве", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDeliverUrl = { parsed, capturedAtMs ->
                        onDeliverResult(parsed, LuxinWishContract.SOURCE_LOCAL_LOGCAT, capturedAtMs)
                    },
                    onCopyUrl = { parsed ->
                        copyToClipboard(
                            label = "Genshin Wish URL",
                            text = parsed.cleanUrl,
                            toastText = "Wish URL скопирован в буфер"
                        )
                    }
                )
            }

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                ExporterTab.entries.forEachIndexed { index, tab ->
                    SegmentedButton(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = ExporterTab.entries.size
                        ),
                        icon = {
                            Icon(
                                imageVector = when (tab) {
                                    ExporterTab.WIRELESS_ADB -> Icons.Default.Wifi
                                    ExporterTab.MANUAL -> Icons.Default.Edit
                                },
                                contentDescription = null
                            )
                        }
                    ) {
                        Text(tab.title)
                    }
                }
            }

            when (selectedTab) {
                ExporterTab.WIRELESS_ADB -> WirelessAdbTab(
                    adbState = adbState,
                    networkStatus = networkStatus,
                    hasNotificationPermission = hasNotifPermission,
                    isGenshinInstalled = isGenshinInstalled,
                    isModuleMode = isModuleMode,
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onOpenDeveloperOptions = ::openDeveloperOptions,
                    onStartPairingDiscovery = {
                        if (!hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        AdbForegroundService.startPairing(context)
                    },
                    onSubmitManualPairing = { host, port, code ->
                        AdbForegroundService.submitPairingCode(context, host, port, code)
                    },
                    onResetPairingKeys = {
                        runCatching {
                            LuxinAdbConnectionManager.getInstance(context).regenerateIdentity()
                            AdbSessionRepository.setPaired(false)
                            AdbSessionRepository.clearResult()
                            Toast.makeText(context, "Ключи сброшены. Выполните сопряжение заново.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onStartCapture = { manualHost, manualPort, skipExisting ->
                        AdbForegroundService.startCapture(
                            context = context,
                            manualHost = manualHost,
                            manualPort = manualPort,
                            skipExistingDump = skipExisting
                        )
                    },
                    onStopActiveOperation = {
                        AdbForegroundService.stop(context)
                    },
                    onLaunchGenshin = {
                        val launched = GenshinLauncher.launch(context)
                        if (!launched) {
                            Toast.makeText(context, "Genshin Impact не найден на устройстве", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDeliverUrl = { parsed, capturedAtMs ->
                        onDeliverResult(parsed, LuxinWishContract.SOURCE_WIRELESS_ADB, capturedAtMs)
                    },
                    onCopyUrl = { parsed ->
                        copyToClipboard(
                            label = "Genshin Wish URL",
                            text = parsed.cleanUrl,
                            toastText = "Wish URL скопирован в буфер"
                        )
                    }
                )

                ExporterTab.MANUAL -> ManualInputTab(
                    isModuleMode = isModuleMode,
                    onReadClipboard = ::readClipboard,
                    onDeliverUrl = { parsed ->
                        onDeliverResult(
                            parsed,
                            LuxinWishContract.SOURCE_MANUAL,
                            System.currentTimeMillis()
                        )
                    },
                    onCopyUrl = { parsed ->
                        copyToClipboard(
                            label = "Genshin Wish URL",
                            text = parsed.cleanUrl,
                            toastText = "Wish URL скопирован в буфер"
                        )
                    }
                )
            }
        }
    }
}

@Composable
private fun NoAdbCaptureCard(
    state: LocalReadUiState,
    isGenshinInstalled: Boolean,
    isModuleMode: Boolean,
    onReadNow: () -> Unit,
    onLaunchGenshin: () -> Unit,
    onDeliverUrl: (ParsedWishUrl, Long) -> Unit,
    onCopyUrl: (ParsedWishUrl) -> Unit
) {
    val extra = LuxinColors.extra
    LuxinCard(highlightGold = true) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Чтение без ADB",
                style = MaterialTheme.typography.titleMedium
            )
            StatusPill(
                label = "READ_LOGS активен",
                dotColor = extra.success
            )
        }

        Text(
            text = "Работает при открытом окне модуля: сначала откройте «Молитвы → История» в Genshin Impact, затем нажмите кнопку ниже и подтвердите системный запрос доступа к логам.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (state is LocalReadUiState.Failed) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(Spacing.s)
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = state.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        Button(
            onClick = onReadNow,
            enabled = state !is LocalReadUiState.Reading,
            modifier = Modifier
                .fillMaxWidth()
                .height(Spacing.touch),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            )
        ) {
            if (state is LocalReadUiState.Reading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
                Spacer(Modifier.width(Spacing.s))
                Text("Считываем… подтвердите запрос логов")
            } else {
                Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.s))
                Text("Считать ссылку без ADB")
            }
        }

        if (isGenshinInstalled && state !is LocalReadUiState.Reading) {
            OutlinedButton(
                onClick = onLaunchGenshin,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.SportsEsports, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(Spacing.s))
                Text("Открыть Genshin Impact")
            }
        }
    }

    if (state is LocalReadUiState.Captured) {
        ParsedUrlResultCard(
            parsed = state.parsed,
            sourceLabel = "Без ADB (READ_LOGS) · считано из буфера logcat",
            isModuleMode = isModuleMode,
            onDeliverToLuxin = { onDeliverUrl(state.parsed, state.capturedAtMs) },
            onCopyUrl = { onCopyUrl(state.parsed) }
        )
    }
}

private fun checkNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}
