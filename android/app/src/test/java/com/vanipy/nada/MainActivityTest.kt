package com.vanipy.nada

import static org.junit.Assert.assertEquals
import static org.junit.Assert.assertFalse
import static org.junit.Assert.assertNotNull
import static org.junit.Assert.assertTrue

import android.util.Base64
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The screen: what it loads, and what the page may ask it to save. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class MainActivityTest {

    private fun activity(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get()

    @Test
    fun theScreenLoadsTheBundledAppWithScriptingAndStorage() {
        val a = activity()

        assertEquals(
            "the bundled page is what the screen shows",
            "https://appassets.androidplatform.net/assets/web/index.html",
            shadowOf(a.webView).lastLoadedUrl
        )
        assertTrue("the app is a script", a.webView.settings.javaScriptEnabled)
        assertTrue("and it keeps its state", a.webView.settings.domStorageEnabled)
    }

    @Test
    fun theBridgeIsReachableFromThePage() {
        val a = activity()

        assertNotNull(
            "the page saves through this name",
            shadowOf(a.webView).getJavascriptInterface("NadaBridge")
        )
    }

    @Test
    fun aSaveWithBadBase64WritesNothing() {
        val a = activity()
        val bridge = shadowOf(a.webView).getJavascriptInterface("NadaBridge")

        val method = bridge.javaClass.getMethod("saveMidi", String::class.java, String::class.java)
        method.invoke(bridge, "not base64 !!!", "x.mid")

        assertTrue("nothing was saved", shadowOf(a).shownToasts.isEmpty())
    }
}
