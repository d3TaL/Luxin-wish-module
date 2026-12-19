package io.github.d3tal.luxin.wish.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LuxinWishContractTest {

    @Test
    fun contractConstantsMatchLuxinNamingConventions() {
        assertEquals("io.github.d3tal.luxin.module.ACTION_FETCH_WISH_URL", LuxinWishContract.ACTION_FETCH_WISH_URL)
        assertEquals("luxin.extra.DARK_THEME", LuxinWishContract.EXTRA_DARK_THEME)
        assertEquals("luxin.extra.PROTOCOL_VERSION", LuxinWishContract.EXTRA_PROTOCOL_VERSION)
        assertEquals("luxin.extra.WISH_URL", LuxinWishContract.EXTRA_WISH_URL)
        assertEquals("luxin.extra.AUTHKEY", LuxinWishContract.EXTRA_AUTHKEY)
        assertEquals(1, LuxinWishContract.PROTOCOL_VERSION)
        assertTrue(LuxinWishContract.isLuxinAction(LuxinWishContract.ACTION_FETCH_WISH_URL))
        assertFalse(LuxinWishContract.isLuxinAction("android.intent.action.MAIN"))
    }
}
