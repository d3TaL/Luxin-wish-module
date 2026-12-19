package io.github.d3tal.luxin.wish.contract

import android.content.Intent
import io.github.d3tal.luxin.wish.parser.ParsedWishUrl

/**
 * Shared Intent protocol between Luxin (`io.github.d3tal.luxin`) and this add-on module
 * (`io.github.d3tal.luxin.module.wish`).
 *
 * Host launches [ACTION_FETCH_WISH_URL] via `startActivityForResult` (in-task, no NEW_TASK),
 * optionally passing [EXTRA_PROTOCOL_VERSION] and [EXTRA_DARK_THEME].
 * On success this module returns `RESULT_OK` with [EXTRA_WISH_URL] and parsed metadata extras.
 */
object LuxinWishContract {
    const val ACTION_FETCH_WISH_URL = "io.github.d3tal.luxin.module.ACTION_FETCH_WISH_URL"

    const val META_MODULE_ID = "luxin.module.id"
    const val META_PROTOCOL_VERSION = "luxin.module.protocol_version"
    const val META_TITLE = "luxin.module.title"

    const val MODULE_ID = "wish_url"
    const val PROTOCOL_VERSION = 1

    // Incoming extras from Luxin
    const val EXTRA_PROTOCOL_VERSION = "luxin.extra.PROTOCOL_VERSION"
    const val EXTRA_DARK_THEME = "luxin.extra.DARK_THEME"
    const val EXTRA_AUTO_CAPTURE = "luxin.extra.AUTO_CAPTURE"

    // Outgoing result extras to Luxin
    const val EXTRA_WISH_URL = "luxin.extra.WISH_URL"
    const val EXTRA_AUTHKEY = "luxin.extra.AUTHKEY"
    const val EXTRA_AUTHKEY_VER = "luxin.extra.AUTHKEY_VER"
    const val EXTRA_SIGN_TYPE = "luxin.extra.SIGN_TYPE"
    const val EXTRA_GAME_BIZ = "luxin.extra.GAME_BIZ"
    const val EXTRA_REGION = "luxin.extra.REGION"
    const val EXTRA_LANG = "luxin.extra.LANG"
    const val EXTRA_API_ENDPOINT = "luxin.extra.API_ENDPOINT"
    const val EXTRA_SOURCE_METHOD = "luxin.extra.SOURCE_METHOD"
    const val EXTRA_CAPTURED_AT_MS = "luxin.extra.CAPTURED_AT_MS"

    const val SOURCE_WIRELESS_ADB = "wireless_adb"
    const val SOURCE_LOCAL_LOGCAT = "local_logcat"
    const val SOURCE_MANUAL = "manual"

    fun isLuxinAction(action: String?): Boolean = action == ACTION_FETCH_WISH_URL

    fun buildResultIntent(
        parsed: ParsedWishUrl,
        sourceMethod: String,
        capturedAtMs: Long = System.currentTimeMillis()
    ): Intent = Intent().apply {
        putExtra(EXTRA_PROTOCOL_VERSION, PROTOCOL_VERSION)
        putExtra(EXTRA_WISH_URL, parsed.cleanUrl)
        putExtra(EXTRA_AUTHKEY, parsed.authKey)
        parsed.authKeyVer?.let { putExtra(EXTRA_AUTHKEY_VER, it) }
        parsed.signType?.let { putExtra(EXTRA_SIGN_TYPE, it) }
        parsed.gameBiz?.let { putExtra(EXTRA_GAME_BIZ, it) }
        parsed.region?.let { putExtra(EXTRA_REGION, it) }
        parsed.lang?.let { putExtra(EXTRA_LANG, it) }
        putExtra(EXTRA_API_ENDPOINT, parsed.recommendedApiEndpoint)
        putExtra(EXTRA_SOURCE_METHOD, sourceMethod)
        putExtra(EXTRA_CAPTURED_AT_MS, capturedAtMs)
    }
}
