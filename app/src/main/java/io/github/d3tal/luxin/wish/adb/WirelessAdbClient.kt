package io.github.d3tal.luxin.wish.adb

import android.content.Context
import io.github.d3tal.luxin.wish.parser.ParsedWishUrl
import io.github.d3tal.luxin.wish.parser.WishUrlParser
import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets

data class CaptureOutcome(
    val parsed: ParsedWishUrl,
    val fromExistingLog: Boolean
)

/**
 * High-level Wireless ADB operations: TLS SPAKE2 pairing, TLS connect, and logcat Wish URL capture.
 */
object WirelessAdbClient {

    private const val TAG = "ADB"
    private const val CONNECT_MDNS_TIMEOUT_MS = 12_000L

    suspend fun pair(
        context: Context,
        host: String,
        port: Int,
        pairingCode: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanHost = host.trim().ifEmpty { "127.0.0.1" }
        val cleanCode = pairingCode.filter { it.isDigit() }
        if (port !in 1..65535) {
            return@withContext Result.failure(IllegalArgumentException("Некорректный порт сопряжения: $port"))
        }
        if (cleanCode.length != 6) {
            return@withContext Result.failure(IllegalArgumentException("Код сопряжения должен состоять из 6 цифр."))
        }

        DiagnosticLogStore.log(TAG, "Запуск TLS-сопряжения с $cleanHost:$port…")
        runCatching {
            val manager = LuxinAdbConnectionManager.getInstance(context)
            val ok = manager.pair(cleanHost, port, cleanCode)
            if (!ok) {
                throw IOException("adbd отклонил сопряжение. Проверьте 6-значный код и повторите попытку.")
            }
            LuxinAdbConnectionManager.setPairedFlag(context, true)
            AdbSessionRepository.setPaired(true)
            DiagnosticLogStore.log(TAG, "Сопряжение с $cleanHost:$port успешно завершено")
        }.onFailure { err ->
            DiagnosticLogStore.log(TAG, "Ошибка сопряжения: ${err.javaClass.simpleName}: ${err.message}")
        }
    }

    suspend fun captureWishUrl(
        context: Context,
        manualHost: String?,
        manualPort: Int?,
        skipExistingDump: Boolean,
        onStatus: (AdbPhase) -> Unit
    ): CaptureOutcome = withContext(Dispatchers.IO) {
        val manager = LuxinAdbConnectionManager.getInstance(context)
        var activeStream: AdbStream? = null

        try {
            runCatching { manager.disconnect() }

            val connectedEndpoint: AdbEndpoint?
            if (manualPort != null && manualPort in 1..65535) {
                val host = manualHost?.trim()?.ifEmpty { "127.0.0.1" } ?: "127.0.0.1"
                onStatus(AdbPhase.Connecting("Подключение к $host:$manualPort…"))
                DiagnosticLogStore.log(TAG, "Подключение вручную к $host:$manualPort…")
                val ok = manager.connect(host, manualPort)
                if (!ok && !manager.isConnected) {
                    throw IOException("Не удалось подключиться к $host:$manualPort.")
                }
                connectedEndpoint = AdbEndpoint(host, manualPort)
            } else {
                onStatus(AdbPhase.Connecting("Поиск сервиса Отладки по Wi-Fi (mDNS)…"))
                DiagnosticLogStore.log(TAG, "Поиск _adb-tls-connect._tcp (таймаут ${CONNECT_MDNS_TIMEOUT_MS / 1000}с)…")
                val ok = manager.connectTls(context.applicationContext, CONNECT_MDNS_TIMEOUT_MS)
                if (!ok && !manager.isConnected) {
                    throw IOException("Не удалось подключиться к Отладке по Wi-Fi.")
                }
                val resolvedHost = manager.hostAddress ?: "127.0.0.1"
                connectedEndpoint = AdbEndpoint(resolvedHost, 0)
            }

            LuxinAdbConnectionManager.setPairedFlag(context, true)
            AdbSessionRepository.setPaired(true)
            DiagnosticLogStore.log(TAG, "ADB TLS-сессия установлена")

            // Pass 1: quick check of existing logcat buffer in case user already opened Wish History
            if (!skipExistingDump) {
                onStatus(AdbPhase.ScanningExistingLogs)
                DiagnosticLogStore.log(TAG, "Быстрая проверка буфера logcat (-d)…")
                val dumpStream = manager.openStream("shell:logcat -d -b main")
                activeStream = dumpStream
                val existing = scanStreamForLatest(dumpStream)
                runCatching { dumpStream.close() }
                activeStream = null

                if (existing != null) {
                    DiagnosticLogStore.log(
                        TAG,
                        "URL найден в существующем буфере logcat: ${existing.cleanUrl}"
                    )
                    return@withContext CaptureOutcome(parsed = existing, fromExistingLog = true)
                }
                DiagnosticLogStore.log(TAG, "В текущем буфере URL не найден, переходим к живому перехвату")
            }

            // Pass 2: live stream logcat until user opens Wish History in Genshin Impact
            var linesScanned = 0
            onStatus(AdbPhase.WaitingForWishHistory(connectedEndpoint, linesScanned))
            DiagnosticLogStore.log(TAG, "Запущен поток logcat (-b main -T 1). Откройте Историю молитв в игре…")

            val liveStream = manager.openStream("shell:logcat -b main -T 1")
            activeStream = liveStream
            BufferedReader(InputStreamReader(liveStream.openInputStream(), StandardCharsets.UTF_8)).use { reader ->
                while (currentCoroutineContext().isActive) {
                    val line = reader.readLine() ?: break
                    linesScanned++
                    if (linesScanned % 40 == 0) {
                        onStatus(AdbPhase.WaitingForWishHistory(connectedEndpoint, linesScanned))
                    }
                    if (line.contains("authkey=", ignoreCase = true)) {
                        val parsed = WishUrlParser.extractLatestFromText(line)
                        if (parsed != null) {
                            DiagnosticLogStore.log(TAG, "Перехвачен свежий URL: ${parsed.cleanUrl}")
                            return@withContext CaptureOutcome(parsed = parsed, fromExistingLog = false)
                        } else {
                            DiagnosticLogStore.log(TAG, "Пропущен нецелевой authkey-URL: $line")
                        }
                    }
                }
            }

            if (!currentCoroutineContext().isActive) {
                throw CancellationException("Перехват отменён пользователем")
            }
            throw IOException("Поток logcat неожиданно завершился. Проверьте, включена ли Отладка по Wi-Fi.")
        } finally {
            runCatching { activeStream?.close() }
            runCatching { manager.disconnect() }
            DiagnosticLogStore.log(TAG, "ADB-соединение закрыто")
        }
    }

    private suspend fun scanStreamForLatest(stream: AdbStream): ParsedWishUrl? {
        var latest: ParsedWishUrl? = null
        BufferedReader(InputStreamReader(stream.openInputStream(), StandardCharsets.UTF_8)).use { reader ->
            while (currentCoroutineContext().isActive) {
                val line = reader.readLine() ?: break
                if (line.contains("authkey=", ignoreCase = true)) {
                    val candidate = WishUrlParser.extractLatestFromText(line)
                    if (candidate != null) {
                        latest = candidate
                    }
                }
            }
        }
        return latest
    }

    fun formatUserFriendlyError(error: Throwable): Pair<String, Boolean> {
        return when (error) {
            is AdbPairingRequiredException -> Pair(
                "Устройство ещё не сопряжено с этим модулем. Выполните одноразовое сопряжение (Шаг 1).",
                true
            )
            is AdbAuthenticationFailedException -> Pair(
                "Сертификат отклонён системой (возможно, сопряжение было удалено в настройках). Выполните сопряжение заново.",
                true
            )
            is InterruptedException -> Pair(
                "Сервис Отладки по Wi-Fi не найден за 12 секунд. Убедитесь, что включены Wi-Fi и «Отладка по Wi-Fi», отключите VPN или введите порт вручную.",
                false
            )
            is SocketTimeoutException -> Pair(
                "Превышено время ожидания ответа от adbd. Попробуйте выключить и снова включить «Отладку по Wi-Fi».",
                false
            )
            is ConnectException -> Pair(
                "Не удалось подключиться к указанному порту. Проверьте порт в разделе «Отладка по Wi-Fi».",
                false
            )
            else -> Pair(
                error.message?.takeIf { it.isNotBlank() }
                    ?: "Ошибка Wireless ADB (${error.javaClass.simpleName}).",
                false
            )
        }
    }
}
