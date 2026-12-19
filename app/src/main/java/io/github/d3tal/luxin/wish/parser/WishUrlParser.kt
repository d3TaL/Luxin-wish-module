package io.github.d3tal.luxin.wish.parser

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

enum class GenshinServer(val displayName: String, val defaultEndpoint: String) {
    GLOBAL(
        displayName = "Global (OS)",
        defaultEndpoint = "https://public-operation-hk4e-sg.hoyoverse.com/gacha_info/api/getGachaLog"
    ),
    CN(
        displayName = "China (CN)",
        defaultEndpoint = "https://public-operation-hk4e.mihoyo.com/gacha_info/api/getGachaLog"
    ),
    UNKNOWN(
        displayName = "Global (по умолчанию)",
        defaultEndpoint = "https://public-operation-hk4e-sg.hoyoverse.com/gacha_info/api/getGachaLog"
    )
}

data class ParsedWishUrl(
    val cleanUrl: String,
    val host: String,
    val authKey: String,
    val authKeyVer: String?,
    val signType: String?,
    val authAppId: String?,
    val gameBiz: String?,
    val region: String?,
    val lang: String?,
    val initType: String?,
    val server: GenshinServer,
    val isBeyondEndpoint: Boolean
) {
    val recommendedApiEndpoint: String
        get() = if (isBeyondEndpoint) {
            when (server) {
                GenshinServer.CN -> "https://public-operation-hk4e.mihoyo.com/gacha_info/api/getBeyondGachaLog"
                else -> "https://public-operation-hk4e-sg.hoyoverse.com/gacha_info/api/getBeyondGachaLog"
            }
        } else {
            server.defaultEndpoint
        }

    val maskedAuthKey: String
        get() {
            if (authKey.length <= 12) return "***"
            return "${authKey.take(6)}…${authKey.takeLast(6)} (${authKey.length} симв.)"
        }
}

sealed interface WishUrlParseResult {
    data class Success(val parsed: ParsedWishUrl) : WishUrlParseResult
    data class Error(val message: String) : WishUrlParseResult
}

/**
 * Extracts, validates and normalizes Genshin Impact Wish History URLs from raw logcat streams
 * or arbitrary user-pasted text.
 *
 * Pure Kotlin (no Android framework dependencies) so it can be thoroughly covered by JVM unit tests.
 */
object WishUrlParser {

    private val URL_CANDIDATE_REGEX = Regex(
        """https://[^\s"'<>()\[\]{}]+""",
        RegexOption.IGNORE_CASE
    )

    private val AUTHKEY_LOG_MASK_REGEX = Regex(
        """(authkey=)([^&#\s"'<>]+)""",
        RegexOption.IGNORE_CASE
    )

    private val ALLOWED_HOST_SUFFIXES = listOf(
        "hoyoverse.com",
        "mihoyo.com",
        "yuanshen.com"
    )

    private val TRAILING_GARBAGE_CHARS = charArrayOf(
        '.', ',', ';', ':', '!', '?', '\'', '"', ')', ']', '}', '\\'
    )

    /**
     * Scans a single log line or multi-line text dump and returns the **latest** valid
     * Genshin Impact Wish History URL found, or null if none match.
     */
    fun extractLatestFromText(text: String): ParsedWishUrl? {
        if (text.isBlank()) return null
        if (!text.contains("authkey=", ignoreCase = true)) return null

        var latest: ParsedWishUrl? = null
        for (match in URL_CANDIDATE_REGEX.findAll(text)) {
            val cleanedCandidate = trimCandidate(match.value)
            val result = parseSingleUrl(cleanedCandidate)
            if (result is WishUrlParseResult.Success) {
                latest = result.parsed
            }
        }
        return latest
    }

    /**
     * Parses and validates user input (either a single URL or a raw log snippet pasted manually).
     * Returns a human-readable Russian error message when invalid.
     */
    fun parseUserInput(rawInput: String): WishUrlParseResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return WishUrlParseResult.Error("Вставьте ссылку истории молитв или фрагмент лога.")
        }

        val candidates = URL_CANDIDATE_REGEX.findAll(trimmed)
            .map { trimCandidate(it.value) }
            .toList()

        if (candidates.isEmpty()) {
            return WishUrlParseResult.Error("В тексте не найдена HTTPS-ссылка.")
        }

        var lastError: WishUrlParseResult.Error? = null
        var latestSuccess: WishUrlParseResult.Success? = null

        for (candidate in candidates) {
            when (val res = parseSingleUrl(candidate)) {
                is WishUrlParseResult.Success -> latestSuccess = res
                is WishUrlParseResult.Error -> lastError = res
            }
        }

        return latestSuccess ?: lastError ?: WishUrlParseResult.Error("Не удалось распознать ссылку истории молитв.")
    }

    fun parseSingleUrl(rawUrl: String): WishUrlParseResult {
        val url = trimCandidate(rawUrl)
        val uri = runCatching { URI(url) }.getOrNull()
            ?: return WishUrlParseResult.Error("Некорректный формат URL.")

        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return WishUrlParseResult.Error("Ожидается защищённая ссылка https://.")
        }

        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() }
            ?: return WishUrlParseResult.Error("В ссылке отсутствует домен.")

        val isHoyoverseHost = ALLOWED_HOST_SUFFIXES.any { suffix ->
            host == suffix || host.endsWith(".$suffix")
        }
        if (!isHoyoverseHost) {
            return WishUrlParseResult.Error("Домен «$host» не относится к HoYoverse / miHoYo.")
        }

        val rawQuery = uri.rawQuery.orEmpty()
        if (rawQuery.isBlank()) {
            return WishUrlParseResult.Error("В ссылке отсутствуют параметры запроса.")
        }

        val rawParams = parseRawQuery(rawQuery)
        val authKeyRaw = rawParams["authkey"].orEmpty()
        if (authKeyRaw.length < 16) {
            return WishUrlParseResult.Error("В ссылке отсутствует или повреждён параметр authkey.")
        }

        val gameBiz = decodeParam(rawParams["game_biz"])
        if (gameBiz != null && !gameBiz.startsWith("hk4e", ignoreCase = true)) {
            return WishUrlParseResult.Error("Ссылка относится к другой игре ($gameBiz), а не к Genshin Impact.")
        }

        val path = uri.rawPath.orEmpty().lowercase()
        val authAppId = decodeParam(rawParams["auth_appid"])
        val initType = decodeParam(rawParams["init_type"]) ?: decodeParam(rawParams["gacha_type"])
        val gachaId = decodeParam(rawParams["gacha_id"])

        val isBeyond = path.contains("beyondgachalog") || path.contains("beyond")
        val looksLikeGachaPath = path.contains("gacha") ||
            path.contains("getgachalog") ||
            path.contains("getbeyondgachalog")
        val looksLikeGachaAppId = authAppId.equals("webview_gacha", ignoreCase = true)
        val looksLikeOtherWebview = authAppId != null &&
            !looksLikeGachaAppId &&
            !looksLikeGachaPath

        if (looksLikeOtherWebview) {
            return WishUrlParseResult.Error("Это ссылка другого WebView ($authAppId), а не истории молитв.")
        }

        if (!looksLikeGachaPath && !looksLikeGachaAppId && initType == null && gachaId == null) {
            return WishUrlParseResult.Error("Ссылка не похожа на историю молитв Genshin Impact.")
        }

        val authKeyVer = decodeParam(rawParams["authkey_ver"])
        val signType = decodeParam(rawParams["sign_type"])
        val region = decodeParam(rawParams["region"])
        val lang = decodeParam(rawParams["lang"])
        val server = detectServer(host = host, gameBiz = gameBiz, region = region)

        // Strip trailing fragment like #/log for cleaner downstream API/parsing usage while
        // preserving exact percent-encoded query parameters (crucial for authkey).
        val cleanUrl = url.substringBefore('#')

        return WishUrlParseResult.Success(
            ParsedWishUrl(
                cleanUrl = cleanUrl,
                host = host,
                authKey = authKeyRaw,
                authKeyVer = authKeyVer,
                signType = signType,
                authAppId = authAppId,
                gameBiz = gameBiz,
                region = region,
                lang = lang,
                initType = initType,
                server = server,
                isBeyondEndpoint = isBeyond
            )
        )
    }

    /** Replaces authkey values in diagnostic logs so tokens are never exposed in UI/exports. */
    fun maskSecrets(text: String): String =
        AUTHKEY_LOG_MASK_REGEX.replace(text) { match ->
            val key = match.groupValues[2]
            val masked = if (key.length > 10) "${key.take(4)}…${key.takeLast(4)}" else "***"
            "${match.groupValues[1]}$masked"
        }

    private fun trimCandidate(candidate: String): String {
        var result = candidate.trim()
        while (result.isNotEmpty() && result.last() in TRAILING_GARBAGE_CHARS) {
            result = result.dropLast(1)
        }
        return result
    }

    private fun parseRawQuery(rawQuery: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val key = pair.substring(0, idx).lowercase()
            val value = pair.substring(idx + 1)
            map[key] = value
        }
        return map
    }

    private fun decodeParam(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            URLDecoder.decode(raw, StandardCharsets.UTF_8.name())
        }.getOrDefault(raw).takeIf { it.isNotBlank() }
    }

    private fun detectServer(host: String, gameBiz: String?, region: String?): GenshinServer {
        val biz = gameBiz?.lowercase().orEmpty()
        val reg = region?.lowercase().orEmpty()
        return when {
            biz.contains("global") || reg.startsWith("os_") || host.contains("hoyoverse.com") ->
                GenshinServer.GLOBAL
            biz.contains("cn") || biz.contains("bilibili") || reg.startsWith("cn_") ||
                host.contains("mihoyo.com") || host.contains("yuanshen.com") ->
                GenshinServer.CN
            else -> GenshinServer.UNKNOWN
        }
    }
}
