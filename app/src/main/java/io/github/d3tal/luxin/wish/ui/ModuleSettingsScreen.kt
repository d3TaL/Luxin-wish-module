package io.github.d3tal.luxin.wish.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.d3tal.luxin.wish.adb.WirelessAdbClient
import io.github.d3tal.luxin.wish.settings.ModulePreferences
import io.github.d3tal.luxin.wish.settings.ModulePrefsStore
import io.github.d3tal.luxin.wish.ui.theme.LuxinColors
import io.github.d3tal.luxin.wish.ui.theme.Spacing
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleSettingsScreen(
    prefs: ModulePreferences,
    isAdbPaired: Boolean,
    isAdbBusy: Boolean,
    onBack: () -> Unit,
    onCopyCommand: (String) -> Unit,
    onRefreshStatus: () -> Unit,
    onSetReadWithoutAdb: (Boolean) -> Unit,
    onSetAutoReadOnLuxinLaunch: (Boolean) -> Unit,
    onSetAutoDeliverToLuxin: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val extra = LuxinColors.extra
    val grantCmd = ModulePrefsStore.adbGrantCommand(context)

    var activatingViaAdb by rememberSaveable { mutableStateOf(false) }
    var activationStatusMsg by rememberSaveable { mutableStateOf<String?>(null) }
    var activationIsError by rememberSaveable { mutableStateOf(false) }
    var showManualAdbPort by rememberSaveable { mutableStateOf(false) }
    var manualHost by rememberSaveable { mutableStateOf("127.0.0.1") }
    var manualPort by rememberSaveable { mutableStateOf("") }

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
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Назад"
                        )
                    }
                },
                title = {
                    Text(
                        text = "Настройки модуля",
                        style = MaterialTheme.typography.titleLarge
                    )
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
            // Main "Read without ADB" card
            LuxinCard(highlightGold = prefs.isNoAdbReady) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Чтение без ADB (READ_LOGS)",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    StatusPill(
                        label = if (prefs.hasReadLogsPermission) "Выдано" else "Не активно",
                        dotColor = if (prefs.hasReadLogsPermission) extra.success else extra.warning
                    )
                }

                // Important user-facing note requested for overlay -> module flow
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(extra.goldSubtleFill)
                        .padding(Spacing.m),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(18.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Примечание · работает только при открытом приложении",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Ограничение Android 13+: чтение логов без ADB доступно только когда окно модуля открыто на экране.\n\n" +
                                "Порядок действий: сначала зайдите в «Молитвы → История» в Genshin Impact, затем нажмите в оверлее Luxin «Считать молитвы» — откроется модуль, подтвердите системный запрос доступа к логам, и ссылка считается автоматически (Wi-Fi и Отладка по Wi-Fi больше не нужны).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                // Toggle: enable no-ADB mode
                SettingToggleRow(
                    title = "Включить чтение без ADB",
                    subtitle = if (prefs.hasReadLogsPermission) {
                        "Показывать быстрое чтение без Wireless ADB и использовать его при запуске из Luxin."
                    } else {
                        "Сначала активируйте разрешение READ_LOGS ниже (один раз, переживает перезагрузку)."
                    },
                    checked = prefs.readWithoutAdbEnabled && prefs.hasReadLogsPermission,
                    enabled = prefs.hasReadLogsPermission,
                    onCheckedChange = onSetReadWithoutAdb
                )

                if (prefs.hasReadLogsPermission && prefs.readWithoutAdbEnabled) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    SettingToggleRow(
                        title = "Автосчитывание при переходе из Luxin",
                        subtitle = "Сразу читать буфер logcat при открытии модуля из оверлея или Luxin.",
                        checked = prefs.autoReadOnLuxinLaunch,
                        enabled = true,
                        onCheckedChange = onSetAutoReadOnLuxinLaunch
                    )

                    SettingToggleRow(
                        title = "Сразу возвращать ссылку в Luxin",
                        subtitle = "После успешного считывания автоматически передать URL обратно в Luxin.",
                        checked = prefs.autoDeliverToLuxin,
                        enabled = true,
                        onCheckedChange = onSetAutoDeliverToLuxin
                    )
                }
            }

            // Activation section
            LuxinCard {
                Text(
                    text = "Активация чтения без ADB (один раз)",
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = "Разрешение READ_LOGS выдаётся один раз и сохраняется после перезагрузки устройства. Выдайте его прямо сейчас через Wireless ADB или по USB с ПК.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // Way 1: One-tap grant using existing Wireless ADB
                Text(
                    text = "Способ 1 · Через Wireless ADB (без ПК)",
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    text = if (isAdbPaired) {
                        "Включите «Отладку по Wi-Fi» и нажмите кнопку — модуль сам выполнит pm grant и отключит ADB."
                    } else {
                        "Сначала выполните одноразовое сопряжение на вкладке «Wireless ADB», затем нажмите кнопку ниже."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                TextButton(
                    onClick = { showManualAdbPort = !showManualAdbPort },
                    modifier = Modifier.align(Alignment.Start)
                ) {
                    Text(
                        if (showManualAdbPort) {
                            "Скрыть ручной порт ADB"
                        } else {
                            "Указать порт ADB вручную (или 127.0.0.1:5555)"
                        }
                    )
                }

                if (showManualAdbPort) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                    ) {
                        OutlinedTextField(
                            value = manualHost,
                            onValueChange = { manualHost = it },
                            label = { Text("IP-адрес") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = manualPort,
                            onValueChange = { manualPort = it.filter(Char::isDigit).take(5) },
                            label = { Text("Порт") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Button(
                    onClick = {
                        activatingViaAdb = true
                        activationStatusMsg = null
                        activationIsError = false
                        val portArg = if (showManualAdbPort) manualPort.toIntOrNull() else null
                        val hostArg = if (showManualAdbPort) manualHost else null
                        scope.launch {
                            val result = WirelessAdbClient.grantReadLogsPermission(
                                context = context,
                                manualHost = hostArg,
                                manualPort = portArg
                            )
                            activatingViaAdb = false
                            onRefreshStatus()
                            result.fold(
                                onSuccess = {
                                    activationIsError = false
                                    activationStatusMsg =
                                        "Готово! Разрешение READ_LOGS выдано, чтение без ADB включено. Теперь «Отладку по Wi-Fi» можно выключить."
                                },
                                onFailure = { err ->
                                    activationIsError = true
                                    val (msg, _) = WirelessAdbClient.formatUserFriendlyError(err)
                                    activationStatusMsg = msg
                                }
                            )
                        }
                    },
                    enabled = !activatingViaAdb && !isAdbBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(Spacing.touch),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    if (activatingViaAdb) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(Spacing.s))
                        Text("Выдаём разрешение READ_LOGS…")
                    } else {
                        Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(Spacing.s))
                        Text(
                            if (prefs.hasReadLogsPermission) {
                                "Повторить активацию через Wireless ADB"
                            } else {
                                "Активировать через Wireless ADB"
                            }
                        )
                    }
                }

                if (activationStatusMsg != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .padding(Spacing.m),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                    ) {
                        if (activationIsError) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = activationStatusMsg!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (activationIsError) {
                                MaterialTheme.colorScheme.error
                            } else {
                                extra.success
                            }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // Way 2: One-time USB PC command
                Text(
                    text = "Способ 2 · Один раз по USB с ПК",
                    style = MaterialTheme.typography.labelLarge
                )
                Text(
                    text = "Подключите телефон к ПК с включённой отладкой по USB и выполните команду:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = grantCmd,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                        .padding(Spacing.m)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                ) {
                    OutlinedButton(
                        onClick = { onCopyCommand(grantCmd) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Копировать")
                    }
                    OutlinedButton(
                        onClick = {
                            onRefreshStatus()
                            if (ModulePrefsStore.checkReadLogsPermission(context)) {
                                ModulePrefsStore.setReadWithoutAdbEnabled(context, true)
                                onRefreshStatus()
                                activationIsError = false
                                activationStatusMsg = "Разрешение READ_LOGS обнаружено, чтение без ADB включено."
                            } else {
                                activationIsError = true
                                activationStatusMsg = "Разрешение READ_LOGS пока не выдано."
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Проверить")
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}
