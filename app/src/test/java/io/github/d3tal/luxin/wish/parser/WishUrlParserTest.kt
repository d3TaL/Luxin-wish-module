package io.github.d3tal.luxin.wish.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WishUrlParserTest {

    private val sampleGlobalWebviewUrl =
        "https://gs.hoyoverse.com/genshin/event/e20190909gacha-v3/index.html" +
            "?win_mode=fullscreen&authkey_ver=1&sign_type=2&auth_appid=webview_gacha" +
            "&init_type=301&gacha_id=abc123&timestamp=1730000000&lang=ru&device_type=mobile" +
            "&plat_type=android&region=os_euro&authkey=ABCDEF123456%2BXYZ%2F789%3D%3D" +
            "&game_biz=hk4e_global#/log"

    private val sampleCnApiUrl =
        "https://public-operation-hk4e.mihoyo.com/gacha_info/api/getGachaLog" +
            "?authkey_ver=1&sign_type=2&auth_appid=webview_gacha&lang=zh-cn" +
            "&region=cn_gf01&authkey=CNKEY9876543210ABCDEF%3D&game_biz=hk4e_cn"

    @Test
    fun parsesGlobalWebviewLogcatLineAndStripsFragment() {
        val logLine = "12-19 06:45:11.123 18234 18290 I Unity   : OnGetWebViewPageFinish:$sampleGlobalWebviewUrl"

        val parsed = WishUrlParser.extractLatestFromText(logLine)
        assertNotNull(parsed)
        parsed!!
        assertEquals("gs.hoyoverse.com", parsed.host)
        assertEquals("ABCDEF123456%2BXYZ%2F789%3D%3D", parsed.authKey)
        assertEquals("1", parsed.authKeyVer)
        assertEquals("2", parsed.signType)
        assertEquals("webview_gacha", parsed.authAppId)
        assertEquals("hk4e_global", parsed.gameBiz)
        assertEquals("os_euro", parsed.region)
        assertEquals("ru", parsed.lang)
        assertEquals("301", parsed.initType)
        assertEquals(GenshinServer.GLOBAL, parsed.server)
        assertFalse(parsed.isBeyondEndpoint)
        assertFalse(parsed.cleanUrl.contains("#/log"))
        assertTrue(parsed.cleanUrl.contains("authkey=ABCDEF123456%2BXYZ%2F789%3D%3D"))
        assertEquals(
            "https://public-operation-hk4e-sg.hoyoverse.com/gacha_info/api/getGachaLog",
            parsed.recommendedApiEndpoint
        )
    }

    @Test
    fun picksLatestUrlFromMultiLineLogcatDump() {
        val olderUrl = sampleGlobalWebviewUrl.replace("ABCDEF123456", "OLDERKEY0000")
        val newerUrl = sampleGlobalWebviewUrl.replace("ABCDEF123456", "NEWERKEY9999")
        val dump = """
            12-19 06:00:01.000  1000  1000 I Unity : OnGetWebViewPageFinish:$olderUrl
            12-19 06:10:02.000  1000  1000 I Unity : OnGetWebViewPageFinish:https://webstatic.hoyoverse.com/notice?auth_appid=webview_notice&authkey=NOTICEKEY1234567890123456&game_biz=hk4e_global
            12-19 06:20:03.000  1000  1000 I Unity : OnGetWebViewPageFinish:$newerUrl
        """.trimIndent()

        val parsed = WishUrlParser.extractLatestFromText(dump)
        assertNotNull(parsed)
        assertTrue(parsed!!.authKey.startsWith("NEWERKEY9999"))
    }

    @Test
    fun ignoresNoticeWebviewAndOtherHoyoverseGames() {
        val noticeUrl =
            "https://sg-public-api.hoyoverse.com/common/hk4e_global/announcement/api/getAnnList" +
                "?auth_appid=webview_notice&authkey=SOMEVERYSECRETKEY123456789&game_biz=hk4e_global"
        assertNull(WishUrlParser.extractLatestFromText(noticeUrl))

        val hsrUrl =
            "https://public-operation-hkrpg-sg.hoyoverse.com/common/gacha_record/api/getGachaLog" +
                "?auth_appid=webview_gacha&authkey=HSRKEY12345678901234567890&game_biz=hkrpg_global"
        val res = WishUrlParser.parseUserInput(hsrUrl)
        assertTrue(res is WishUrlParseResult.Error)
    }

    @Test
    fun detectsCnServerAndBeyondEndpoint() {
        val cnParsed = WishUrlParser.parseUserInput(sampleCnApiUrl)
        assertTrue(cnParsed is WishUrlParseResult.Success)
        val cn = (cnParsed as WishUrlParseResult.Success).parsed
        assertEquals(GenshinServer.CN, cn.server)
        assertEquals(
            "https://public-operation-hk4e.mihoyo.com/gacha_info/api/getGachaLog",
            cn.recommendedApiEndpoint
        )

        val beyondUrl = sampleGlobalWebviewUrl.replace(
            "https://gs.hoyoverse.com/genshin/event/e20190909gacha-v3/index.html",
            "https://public-operation-hk4e-sg.hoyoverse.com/gacha_info/api/getBeyondGachaLog"
        )
        val beyondParsed = WishUrlParser.parseUserInput(beyondUrl) as WishUrlParseResult.Success
        assertTrue(beyondParsed.parsed.isBeyondEndpoint)
        assertEquals(
            "https://public-operation-hk4e-sg.hoyoverse.com/gacha_info/api/getBeyondGachaLog",
            beyondParsed.parsed.recommendedApiEndpoint
        )
    }

    @Test
    fun rejectsNonHoyoverseDomainOrMissingAuthKey() {
        val evil = WishUrlParser.parseUserInput(
            "https://example.com/getGachaLog?auth_appid=webview_gacha&authkey=12345678901234567890&game_biz=hk4e_global"
        )
        assertTrue(evil is WishUrlParseResult.Error)

        val shortKey = WishUrlParser.parseUserInput(
            "https://gs.hoyoverse.com/genshin/event/e20190909gacha-v3/index.html?auth_appid=webview_gacha&authkey=short&game_biz=hk4e_global"
        )
        assertTrue(shortKey is WishUrlParseResult.Error)
    }

    @Test
    fun masksAuthKeyInDiagnosticLogs() {
        val masked = WishUrlParser.maskSecrets("Found url: $sampleGlobalWebviewUrl")
        assertFalse(masked.contains("ABCDEF123456%2BXYZ%2F789%3D%3D"))
        assertTrue(masked.contains("authkey=ABCD…3D%3D") || masked.contains("authkey=ABCD"))
    }
}
