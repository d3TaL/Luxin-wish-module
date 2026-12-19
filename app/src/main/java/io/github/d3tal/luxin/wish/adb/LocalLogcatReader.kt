package io.github.d3tal.luxin.wish.adb

import android.content.Context
import io.github.d3tal.luxin.wish.parser.ParsedWishUrl
import io.github.d3tal.luxin.wish.parser.WishUrlParser
import io.github.d3tal.luxin.wish.settings.ModulePrefsStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets

sealed interface LocalLogcatResult {
    data class Success(val parsed: ParsedWishUrl, val capturedAtMs: Long) : LocalLogcatResult
    data object PermissionMissing : LocalLogcatResult
    data class NotFound(val message: String) : LocalLogcatResult
    data class Error(val message: String) : LocalLogcatResult
}

/**
 * Reads the device logcat buffer directly without ADB using the `android.permission.READ_LOGS`
 * permission (granted once via Wireless ADB or USB PC).
 *
 * On Android 13+, `LogcatManagerService` enforces that the calling app is in the foreground
 * (`PROCESS_STATE_TOP`) and shows a one-time-per-session system consent dialog.
 */
object LocalLogcatReader {

    private const val TAG = "LocalLogcat"
    private const val LOGCAT_REGEX = "authkey=|webview_gacha|getGachaLog|getBeyondGachaLog|OnGetWebViewPageFinish"
    private const val CONSENT_TIMEOUT_MS = 65_000L

    suspend fun readLatestWishUrl(context: Context): LocalLogcatResult = withContext(Dispatchers.IO) {
        if (!ModulePrefsStore.checkReadLogsPermission(context)) {
            DiagnosticLogStore.log(TAG, "Разрешение READ_LOGS не выдано")
            return@withContext LocalLogcatResult.PermissionMissing
        }

        DiagnosticLogStore.log(TAG, "Запуск локального logcat -d -e (без ADB)…")
        var process: Process? = null
        try {
            val started = ProcessBuilder(
                "logcat",
                "-d",
                "-e",
                LOGCAT_REGEX
            )
                .redirectErrorStream(true)
                .start()
            process = started

            var latest: ParsedWishUrl? = null
            var matchedLines = 0
            var permissionErrorLine: String? = null
            var timedOut = false

            coroutineScope {
                val watchdog = launch {
                    delay(CONSENT_TIMEOUT_MS)
                    timedOut = true
                    DiagnosticLogStore.log(TAG, "Таймаут ожидания ответа системного диалога logcat (65с)")
                    runCatching { started.destroyForcibly() }
                }

                try {
                    BufferedReader(InputStreamReader(started.inputStream, StandardCharsets.UTF_8)).use { reader ->
                        while (currentCoroutineContext().isActive) {
                            val line = reader.readLine() ?: break
                            if (line.contains("Permission denied", ignoreCase = true) ||
                                line.contains("Unable to open log", ignoreCase = true) ||
                                line.contains("Operation not permitted", ignoreCase = true)
                            ) {
                                permissionErrorLine = line
                                DiagnosticLogStore.log(TAG, "Ошибка доступа logcat: ${line.take(180)}")
                                continue
                            }

                            matchedLines++
                            val candidate = WishUrlParser.extractLatestFromText(line)
                            if (candidate != null) {
                                latest = candidate
                            } else if (matchedLines <= 5) {
                                DiagnosticLogStore.log(TAG, "local[$matchedLines] (не Wish URL): ${line.take(180)}")
                            }
                        }
                    }
                } finally {
                    watchdog.cancel()
                }
            }

            if (!currentCoroutineContext().isActive) {
                throw CancellationException("Чтение logcat отменено")
            }

            val exitCode = runCatching { started.waitFor() }.getOrDefault(-1)
            DiagnosticLogStore.log(TAG, "Локальный logcat завершён (exit=$exitCode, совпадений=$matchedLines)")

            if (timedOut) {
                return@withContext LocalLogcatResult.Error(
                    "Истекло время ожидания подтверждения доступа к логам. Нажмите «Разрешить» в системном диалоге Android."
                )
            }

            if (latest != null) {
                DiagnosticLogStore.log(TAG, "URL найден без ADB: ${latest!!.cleanUrl}")
                return@withContext LocalLogcatResult.Success(
                    parsed = latest!!,
                    capturedAtMs = System.currentTimeMillis()
                )
            }

            if (permissionErrorLine != null || exitCode != 0) {
                return@withContext LocalLogcatResult.Error(
                    "Система отклонила доступ к logcat (exit=$exitCode). Убедитесь, что нажали «Разрешить» в системном диалоге и окно модуля открыто на экране."
                )
            }

            LocalLogcatResult.NotFound(
                "Ссылка истории молитв не найдена в буфере logcat. Сначала откройте в Genshin Impact «Молитвы → История», затем повторите чтение (и нажмите «Разрешить» в системном диалоге Android)."
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            DiagnosticLogStore.log(TAG, "Ошибка локального logcat: ${e.javaClass.simpleName}: ${e.message}")
            LocalLogcatResult.Error(
                e.message?.takeIf { it.isNotBlank() } ?: "Не удалось прочитать локальный logcat."
            )
        } finally {
            runCatching { process?.destroy() }
        }
    }
}
