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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.d3tal.luxin.wish.adb.AdbForegroundService
import io.github.d3tal.luxin.wish.adb.AdbSessionRepository
import io.github.d3tal.luxin.wish.adb.DiagnosticLogStore
import io.github.d3tal.luxin.wish.adb.LuxinAdbConnectionManager
import io.github.d3tal.luxin.wish.adb.NetworkEnvironment
import io.github.d3tal.luxin.wish.contract.LuxinWishContract
import io.github.d3tal.luxin.wish.launcher.GenshinLauncher
import io.github.d3tal.luxin.wish.parser.ParsedWishUrl
import io.github.d3tal.luxin.wish.ui.theme.Spacing

private enum class ExporterTab(val title: String) {
    WIRELESS_ADB("Wireless ADB"),
    MANUAL("Вручную")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WishExporterScreen(
    isModuleMode: Boolean,
    onCancel: () -> Unit,
    onDeliverResult: (ParsedWishUrl, String, Long) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var selectedTab by rememberSaveable { mutableStateOf(ExporterTab.WIRELESS_ADB) }
    var showDebugLogs by rememberSaveable { mutableStateOf(false) }

    val adbState by AdbSessionRepository.state.collectAsStateWithLifecycle()
    val logLines by DiagnosticLogStore.lines.collectAsStateWithLifecycle()

    var networkStatus by remember { mutableStateOf(NetworkEnvironment.inspect(context)) }
    var hasNotifPermission by remember { mutableStateOf(checkNotificationPermission(context)) }
    var isGenshinInstalled by remember { mutableStateOf(GenshinLauncher.isInstalled(context)) }

    fun refreshEnvironment() {
        networkStatus = NetworkEnvironment.inspect(context)
        hasNotifPermission = checkNotificationPermission(context)
        isGenshinInstalled = GenshinLauncher.isInstalled(context)
        AdbSessionRepository.setPaired(LuxinAdbConnectionManager.isPaired(context))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshEnvironment()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted || checkNotificationPermission(context)
    }

    fun copyToClipboard(label: String, text: String, toastText: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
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
