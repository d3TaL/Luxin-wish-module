package io.github.d3tal.luxin.wish.adb

import android.content.Context
import io.github.d3tal.luxin.wish.parser.ParsedWishUrl
import io.github.d3tal.luxin.wish.parser.WishUrlParser
import io.github.d3tal.luxin.wish.settings.ModulePrefsStore
import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.AdbStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference

data class CaptureOutcome(
    val parsed: ParsedWishUrl,
    val fromExistingLog: Boolean
)

/**
 * High-level Wireless ADB operations: TLS SPAKE2 pairing, TLS connect, and logcat Wish URL capture.
 *
 * Important workaround for `libadb-android:3.1.1`:
 * `AdbStream.read()` can deadlock when a short-lived command closes (`mPendingClose`) while
 * `mReadQueue` still holds data. To never rely on stream EOF, Pass 1 (`logcat -d`) appends an
 * explicit sentinel marker ([EOF_SENTINEL]) and breaks immediately upon reading it, guarded by
 * a hard timeout.
 */
object WirelessAdbClient {

    private const val TAG = "ADB"
    private const val CONNECT_MDNS_TIMEOUT_MS = 12_000L
    private const val EXISTING_DUMP_TIMEOUT_MS = 8_000L
    private const val EOF_SENTINEL = "__LUXIN_LOGCAT_EOF__"
    private const val LOGCAT_REGEX = "authkey=|webview_gacha|getGachaLog|getBeyondGachaLog|OnGetWebViewPageFinish"

    private val activeStreamRef = AtomicReference<AdbStream?>(null)

    fun detachActiveStream(): AdbStream? = activeStreamRef.getAndSet(null)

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

    suspend fun grantReadLogsPermission(
        context: Context,
        manualHost: String? = null,
        manualPort: Int? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val manager = LuxinAdbConnectionManager.getInstance(context)
        var cmdStream: AdbStream? = null

        runCatching {
            runCatching { activeStreamRef.getAndSet(null)?.close() }
            runCatching { manager.disconnect() }

            if (manualPort != null && manualPort in 1..65535) {
                val host = manualHost?.trim()?.ifEmpty { "127.0.0.1" } ?: "127.0.0.1"
                DiagnosticLogStore.log(TAG, "Подключение к $host:$manualPort для выдачи READ_LOGS…")
                val ok = manager.connect(host, manualPort)
                if (!ok && !manager.isConnected) {
                    throw IOException("Не удалось подключиться к $host:$manualPort.")
                }
            } else {
                DiagnosticLogStore.log(TAG, "Поиск _adb-tls-connect._tcp для выдачи READ_LOGS…")
                val ok = manager.connectTls(context.applicationContext, CONNECT_MDNS_TIMEOUT_MS)
                if (!ok && !manager.isConnected) {
                    throw IOException("Не удалось подключиться к Отладке по Wi-Fi.")
                }
            }

            LuxinAdbConnectionManager.setPairedFlag(context, true)
            AdbSessionRepository.setPaired(true)

            val pkg = context.packageName
            val cmd = "shell:pm grant $pkg android.permission.READ_LOGS 2>&1; echo $EOF_SENTINEL"
            DiagnosticLogStore.log(TAG, "Выполнение: pm grant $pkg android.permission.READ_LOGS")

            val stream = manager.openStream(cmd)
            cmdStream = stream
            activeStreamRef.set(stream)

            val outputLines = mutableListOf<String>()
            coroutineScope {
                val watchdog = launch {
                    delay(EXISTING_DUMP_TIMEOUT_MS)
                    runCatching { stream.close() }
                }
                try {
                    BufferedReader(InputStreamReader(stream.openInputStream(), StandardCharsets.UTF_8)).use { reader ->
                        while (currentCoroutineContext().isActive) {
                            val line = try {
                                reader.readLine()
                            } catch (e: IOException) {
                                if (e.message?.contains("Stream closed", ignoreCase = true) == true) null else throw e
                            } ?: break
                            if (line.contains(EOF_SENTINEL)) break
                            val trimmed = line.trim()
                            if (trimmed.isNotEmpty()) {
                                outputLines.add(trimmed)
                                DiagnosticLogStore.log(TAG, "pm grant: $trimmed")
                            }
                        }
                    }
                } finally {
                    watchdog.cancel()
                }
            }

            val granted = ModulePrefsStore.checkReadLogsPermission(context)
            if (!granted) {
                val detail = outputLines.joinToString("; ").takeIf { it.isNotBlank() }
                    ?: "Система не подтвердила выдачу READ_LOGS."
                throw IOException("Не удалось выдать READ_LOGS: $detail")
            }

            ModulePrefsStore.setReadWithoutAdbEnabled(context, true)
            DiagnosticLogStore.log(TAG, "Разрешение READ_LOGS успешно выдано, чтение без ADB активировано")
        }.onFailure { err ->
            DiagnosticLogStore.log(TAG, "Ошибка активации READ_LOGS: ${err.javaClass.simpleName}: ${err.message}")
        }.also {
            if (cmdStream != null) {
                activeStreamRef.compareAndSet(cmdStream, null)
                runCatching { cmdStream?.close() }
            }
            runCatching { manager.disconnect() }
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

        try {
            runCatching { activeStreamRef.getAndSet(null)?.close() }
            runCatching { manager.disconnect() }

            val connectedEndpoint: AdbEndpoint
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
            DiagnosticLogStore.log(TAG, "ADB TLS-сессия установлена (${connectedEndpoint.host})")

            // Pass 1: fast filtered dump of existing logcat buffer with explicit EOF sentinel
            if (!skipExistingDump) {
                onStatus(AdbPhase.ScanningExistingLogs)
                DiagnosticLogStore.log(TAG, "Быстрая проверка буфера logcat (-d -e)…")
                val dumpCmd = "shell:logcat -d -e '$LOGCAT_REGEX' 2>&1; echo $EOF_SENTINEL"
                val dumpStream = manager.openStream(dumpCmd)
                activeStreamRef.set(dumpStream)

                val existing = try {
                    coroutineScope {
                        val watchdog = launch {
                            delay(EXISTING_DUMP_TIMEOUT_MS)
                            DiagnosticLogStore.log(TAG, "Таймаут проверки буфера logcat (-d), закрываем поток…")
                            runCatching { dumpStream.close() }
                        }
                        try {
                            scanDumpUntilSentinel(dumpStream)
                        } finally {
                            watchdog.cancel()
                        }
                    }
                } finally {
                    activeStreamRef.compareAndSet(dumpStream, null)
                    runCatching { dumpStream.close() }
                }

                if (existing != null) {
                    DiagnosticLogStore.log(
                        TAG,
                        "URL найден в буфере logcat: ${existing.cleanUrl}"
                    )
                    return@withContext CaptureOutcome(parsed = existing, fromExistingLog = true)
                }
                DiagnosticLogStore.log(TAG, "В текущем буфере валидный Wish URL не найден, запускаем живой перехват…")
            }

            // Pass 2: live filtered logcat stream until user opens Wish History in Genshin Impact
            val startedAtMs = System.currentTimeMillis()
            var candidateLines = 0
            onStatus(AdbPhase.WaitingForWishHistory(connectedEndpoint, candidateLines, startedAtMs))
            DiagnosticLogStore.log(TAG, "Запущен живой поток logcat (-T 1 -e). Откройте «Молитвы → История» в игре…")

            val liveCmd = "shell:logcat -T 1 -e '$LOGCAT_REGEX' 2>&1"
            val liveStream = manager.openStream(liveCmd)
            activeStreamRef.set(liveStream)

            try {
                BufferedReader(InputStreamReader(liveStream.openInputStream(), StandardCharsets.UTF_8)).use { reader ->
                    while (currentCoroutineContext().isActive) {
                        val line = try {
                            reader.readLine()
                        } catch (e: IOException) {
                            if (!currentCoroutineContext().isActive || activeStreamRef.get() == null) {
                                throw CancellationException("Перехват остановлен")
                            }
                            if (e.message?.contains("Stream closed", ignoreCase = true) == true) {
                                null
                            } else {
                                throw e
                            }
                        } ?: break

                        candidateLines++
                        onStatus(AdbPhase.WaitingForWishHistory(connectedEndpoint, candidateLines, startedAtMs))
                        DiagnosticLogStore.log(TAG, "logcat[$candidateLines]: ${line.take(260)}")

                        val parsed = WishUrlParser.extractLatestFromText(line)
                        if (parsed != null) {
                            DiagnosticLogStore.log(TAG, "Перехвачен свежий URL: ${parsed.cleanUrl}")
                            return@withContext CaptureOutcome(parsed = parsed, fromExistingLog = false)
                        }
                    }
                }
            } finally {
                activeStreamRef.compareAndSet(liveStream, null)
                runCatching { liveStream.close() }
            }

            if (!currentCoroutineContext().isActive) {
                throw CancellationException("Перехват отменён пользователем")
            }
            throw IOException("Поток logcat неожиданно завершился. Проверьте, включена ли Отладка по Wi-Fi.")
        } finally {
            runCatching { activeStreamRef.getAndSet(null)?.close() }
            runCatching { manager.disconnect() }
            DiagnosticLogStore.log(TAG, "ADB-соединение закрыто")
        }
    }

    private suspend fun scanDumpUntilSentinel(stream: AdbStream): ParsedWishUrl? {
        var latest: ParsedWishUrl? = null
        var matchedLines = 0
        BufferedReader(InputStreamReader(stream.openInputStream(), StandardCharsets.UTF_8)).use { reader ->
            while (currentCoroutineContext().isActive) {
                val line = try {
                    reader.readLine()
                } catch (e: IOException) {
                    if (e.message?.contains("Stream closed", ignoreCase = true) == true) {
                        null
                    } else {
                        throw e
                    }
                } ?: break

                if (line.contains(EOF_SENTINEL)) {
                    break
                }

                matchedLines++
                val candidate = WishUrlParser.extractLatestFromText(line)
                if (candidate != null) {
                    latest = candidate
                } else if (matchedLines <= 5) {
                    DiagnosticLogStore.log(TAG, "dump[$matchedLines] (не Wish URL): ${line.take(180)}")
                }
            }
        }
        DiagnosticLogStore.log(TAG, "Буфер logcat проверен (совпадений по фильтру: $matchedLines)")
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
