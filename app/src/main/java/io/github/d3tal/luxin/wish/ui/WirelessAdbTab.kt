package io.github.d3tal.luxin.wish.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.d3tal.luxin.wish.adb.AdbPhase
import io.github.d3tal.luxin.wish.adb.AdbSessionState
import io.github.d3tal.luxin.wish.adb.NetworkStatus
import io.github.d3tal.luxin.wish.parser.ParsedWishUrl
import io.github.d3tal.luxin.wish.ui.theme.LuxinColors
import io.github.d3tal.luxin.wish.ui.theme.Spacing

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WirelessAdbTab(
    adbState: AdbSessionState,
    networkStatus: NetworkStatus,
    hasNotificationPermission: Boolean,
    isGenshinInstalled: Boolean,
    isModuleMode: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onOpenDeveloperOptions: () -> Unit,
    onStartPairingDiscovery: () -> Unit,
    onSubmitManualPairing: (host: String, port: Int, code: String) -> Unit,
    onResetPairingKeys: () -> Unit,
    onStartCapture: (manualHost: String?, manualPort: Int?, skipExistingDump: Boolean) -> Unit,
    onStopActiveOperation: () -> Unit,
    onLaunchGenshin: () -> Unit,
    onDeliverUrl: (ParsedWishUrl, Long) -> Unit,
    onCopyUrl: (ParsedWishUrl) -> Unit,
    modifier: Modifier = Modifier
) {
    val extra = LuxinColors.extra

    var showPairingCard by rememberSaveable(adbState.isPaired) { mutableStateOf(!adbState.isPaired) }
    var showManualPairForm by rememberSaveable { mutableStateOf(false) }
    var pairHost by rememberSaveable { mutableStateOf("127.0.0.1") }
    var pairPort by rememberSaveable { mutableStateOf("") }
    var pairCode by rememberSaveable { mutableStateOf("") }

    var showManualConnectForm by rememberSaveable { mutableStateOf(false) }
    var connectHost by rememberSaveable { mutableStateOf("127.0.0.1") }
    var connectPort by rememberSaveable { mutableStateOf("") }
    var skipExistingDump by rememberSaveable { mutableStateOf(false) }

    val phase = adbState.phase
    LaunchedEffect(phase) {
        if (phase is AdbPhase.PairingServiceFound) {
            pairHost = phase.endpoint.host
            pairPort = phase.endpoint.port.toString()
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.m)
    ) {
        // Environment status card
        LuxinCard {
            Text(
                text = "Состояние среды",
                style = MaterialTheme.typography.titleMedium
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.s)
            ) {
                StatusPill(
                    label = if (adbState.isPaired) "Сопряжено" else "Не сопряжено",
                    dotColor = if (adbState.isPaired) extra.success else extra.warning
                )
                StatusPill(
                    label = if (networkStatus.isWifiConnected) "Wi-Fi активен" else "Нужен Wi-Fi",
                    dotColor = if (networkStatus.isWifiConnected) extra.success else MaterialTheme.colorScheme.error
                )
                if (networkStatus.isVpnActive) {
                    StatusPill(
                        label = "Активен VPN (может мешать mDNS)",
                        dotColor = extra.warning
                    )
                }
            }

            if (!hasNotificationPermission) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(extra.goldSubtleFill)
                        .padding(Spacing.m),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                ) {
                    Icon(
                        imageVector = Icons.Default.Notifications,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Разрешите уведомления",
                            style = MaterialTheme.typography.labelLarge
                        )
                        Text(
                            text = "Нужно, чтобы вводить 6-значный код сопряжения прямо из шторки, не закрывая Настройки.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = onRequestNotificationPermission) {
                        Text("Включить")
                    }
                }
            }
        }

        // Captured result card (if ready)
        if (phase is AdbPhase.Captured) {
            val sourceLabel = if (phase.fromExistingLog) {
                "Wireless ADB · найдено в текущем буфере logcat"
            } else {
                "Wireless ADB · перехвачено при открытии истории"
            }
            ParsedUrlResultCard(
                parsed = phase.parsed,
                sourceLabel = sourceLabel,
                isModuleMode = isModuleMode,
                onDeliverToLuxin = { onDeliverUrl(phase.parsed, phase.capturedAtMs) },
                onCopyUrl = { onCopyUrl(phase.parsed) }
            )
        }

        // Error card
        if (phase is AdbPhase.Error) {
            LuxinCard {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        Text(
                            text = "Не удалось выполнить операцию",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = phase.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
                if (phase.requiresPairing) {
                    OutlinedButton(
                        onClick = { showPairingCard = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Открыть Шаг 1 — Сопряжение")
                    }
                }
            }
        }

        // Live active operation banner
        if (adbState.isBusy) {
            LuxinCard(highlightGold = true) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.m)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        val (title, subtitle) = describeActivePhase(phase)
                        Text(text = title, style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (phase is AdbPhase.WaitingForWishHistory && isGenshinInstalled) {
                    Button(
                        onClick = onLaunchGenshin,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(Spacing.touch),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(Icons.Default.SportsEsports, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(Spacing.s))
                        Text("Открыть Genshin Impact")
                    }
                }

                if (phase is AdbPhase.SearchingPairingService || phase is AdbPhase.PairingServiceFound) {
                    OutlinedButton(
                        onClick = onOpenDeveloperOptions,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(Spacing.s))
                        Text("Открыть Параметры разработчика")
                    }
                }

                OutlinedButton(
                    onClick = onStopActiveOperation,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(Spacing.s))
                    Text("Остановить")
                }
            }
        }

        // Step 1: One-time Pairing
        LuxinCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Шаг 1 · Одноразовое сопряжение",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = if (adbState.isPaired) {
                            "Сертификат уже сопряжён. Повторите, только если сбросили список в настройках."
                        } else {
                            "Нужно выполнить один раз для доступа к logcat через Отладку по Wi-Fi."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = { showPairingCard = !showPairingCard }) {
                    Icon(
                        imageVector = if (showPairingCard) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null
                    )
                }
            }

            if (showPairingCard) {
                Text(
                    text = "1. Нажмите «Начать сопряжение» ниже.\n" +
                        "2. Откройте «Параметры разработчика → Отладка по Wi-Fi → Подключить устройство по коду».\n" +
                        "3. Опустите шторку уведомлений и введите 6-значный код прямо в уведомлении, не закрывая окно Настроек.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                ) {
                    Button(
                        onClick = onStartPairingDiscovery,
                        enabled = !adbState.isBusy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Начать сопряжение")
                    }
                    OutlinedButton(
                        onClick = onOpenDeveloperOptions
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }

                TextButton(
                    onClick = { showManualPairForm = !showManualPairForm },
                    modifier = Modifier.align(Alignment.Start)
                ) {
                    Text(
                        if (showManualPairForm) {
                            "Скрыть ручной ввод (Split-Screen)"
                        } else {
                            "Ввести порт и код вручную (Split-Screen)"
                        }
                    )
                }

                if (showManualPairForm) {
                    OutlinedTextField(
                        value = pairHost,
                        onValueChange = { pairHost = it },
                        label = { Text("IP-адрес") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                    ) {
                        OutlinedTextField(
                            value = pairPort,
                            onValueChange = { pairPort = it.filter(Char::isDigit).take(5) },
                            label = { Text("Порт сопряжения") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = pairCode,
                            onValueChange = { pairCode = it.filter(Char::isDigit).take(6) },
                            label = { Text("6-значный код") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    val parsedPort = pairPort.toIntOrNull()
                    Button(
                        onClick = {
                            if (parsedPort != null) {
                                onSubmitManualPairing(pairHost, parsedPort, pairCode)
                            }
                        },
                        enabled = parsedPort != null && parsedPort in 1..65535 && pairCode.length == 6,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Подтвердить сопряжение")
                    }
                }

                if (adbState.isPaired) {
                    TextButton(
                        onClick = onResetPairingKeys,
                        enabled = !adbState.isBusy
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Сбросить ключи ADB")
                    }
                }
            }
        }

        // Step 2: Capture Wish URL from logcat
        LuxinCard(highlightGold = adbState.isPaired && !adbState.isBusy) {
            Text(
                text = "Шаг 2 · Получить ссылку молитв",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = "Включите «Отладку по Wi-Fi», запустите перехват и откройте в Genshin Impact «Молитвы → История». После получения ссылки соединение сразу закроется.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Checkbox(
                    checked = skipExistingDump,
                    onCheckedChange = { skipExistingDump = it },
                    enabled = !adbState.isBusy
                )
                Text(
                    text = "Игнорировать старый буфер (ждать свежее открытие)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            TextButton(
                onClick = { showManualConnectForm = !showManualConnectForm },
                modifier = Modifier.align(Alignment.Start)
            ) {
                Text(
                    if (showManualConnectForm) {
                        "Скрыть ручной порт подключения"
                    } else {
                        "Не находится автоматически? Указать порт вручную"
                    }
                )
            }

            if (showManualConnectForm) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                ) {
                    OutlinedTextField(
                        value = connectHost,
                        onValueChange = { connectHost = it },
                        label = { Text("IP-адрес") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = connectPort,
                        onValueChange = { connectPort = it.filter(Char::isDigit).take(5) },
                        label = { Text("Порт (Отладка по Wi-Fi)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            val manualPort = if (showManualConnectForm) connectPort.toIntOrNull() else null
            Button(
                onClick = {
                    onStartCapture(
                        if (showManualConnectForm) connectHost else null,
                        manualPort,
                        skipExistingDump
                    )
                },
                enabled = !adbState.isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Spacing.touch),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                )
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(Spacing.s))
                Text("Начать перехват URL")
            }
        }
    }
}

private fun describeActivePhase(phase: AdbPhase): Pair<String, String> = when (phase) {
    AdbPhase.SearchingPairingService ->
        "Поиск сервиса сопряжения…" to "Откройте «Подключить устройство по коду» в настройках Wi-Fi отладки."
    is AdbPhase.PairingServiceFound ->
        "Сервис найден (порт ${phase.endpoint.port})" to "Опустите шторку уведомлений и введите 6-значный код."
    is AdbPhase.PairingInProgress ->
        "Выполняется сопряжение…" to "Обмен ключами TLS + SPAKE2 с ${phase.endpoint.host}:${phase.endpoint.port}"
    is AdbPhase.Connecting ->
        "Подключение к Wireless ADB…" to phase.detail
    AdbPhase.ScanningExistingLogs ->
        "Проверка буфера logcat…" to "Ищем недавно открытую ссылку истории молитв"
    is AdbPhase.WaitingForWishHistory ->
        "Ждём Историю молитв в игре…" to
            "Откройте Молитвы → История в Genshin Impact (событий WebView: ${phase.candidateLines})"
    else -> "Выполнение…" to ""
}
