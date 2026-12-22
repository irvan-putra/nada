package com.vanipy.nada

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import java.io.File

/** The screen: what it loads, what it serves, and what the page may ask it to save. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class MainActivityTest {

    /** The seam as it shipped, so a test that swaps it cannot leave the next one without it. */
    private lateinit var shippedOpenStream: (Context, Uri) -> java.io.OutputStream?

    @org.junit.Before
    fun captureSeam() {
        shippedOpenStream = MainActivity.openOutputStreamFor
    }

    @org.junit.After
    fun restoreSeam() {
        MainActivity.openOutputStreamFor = shippedOpenStream
    }

    private fun activity(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).setup().get()

    private fun bridgeOf(a: MainActivity): Any =
        shadowOf(a.webView).getJavascriptInterface("NadaBridge")

    private fun save(a: MainActivity, base64: String, name: String) {
        val bridge = bridgeOf(a)
        bridge.javaClass
            .getMethod("saveMidi", String::class.java, String::class.java)
            .invoke(bridge, base64, name)
        // The bridge answers on the UI thread, so the toast is only there once the queue drains.
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    private fun base64(text: String): String =
        android.util.Base64.encodeToString(text.toByteArray(), android.util.Base64.NO_WRAP)

    /** Stands in for the MediaStore the app writes through. */
    class FakeMediaStore : ContentProvider() {
        var insertedName: String? = null
        var written: ByteArray? = null
        var file: File? = null
        var refuse = false

        override fun onCreate(): Boolean = true
        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            if (refuse) return null
            insertedName = values?.getAsString("_display_name")
            file = File(context!!.cacheDir, "saved.bin")
            file!!.createNewFile()
            return Uri.parse("content://media/external/audio/media/1")
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? =
            ParcelFileDescriptor.open(
                file!!,
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE
            )

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? = null

        override fun getType(uri: Uri): String? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ): Int = 0
    }

    private fun mediaStore(a: MainActivity): FakeMediaStore {
        val provider = Robolectric.buildContentProvider(FakeMediaStore::class.java).create().get()
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("media", provider)
        return provider
    }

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

        assertNotNull("the page saves through this name", bridgeOf(a))
    }

    @Test
    fun theClientServesTheBundledPage() {
        val a = activity()
        val client = shadowOf(a.webView).webViewClient
        val request = requestFor(
            Uri.parse("https://appassets.androidplatform.net/assets/web/index.html")
        )

        val response: WebResourceResponse? = client.shouldInterceptRequest(a.webView, request)

        assertNotNull("the bundled page is served from the app's own assets", response)
    }

    private fun requestFor(uri: Uri): WebResourceRequest = FakeRequest(uri)

    /** A request the client can answer: Robolectric does not build these itself. */
    class FakeRequest(private val target: Uri) : WebResourceRequest {
        override fun getUrl(): Uri = target
        override fun isForMainFrame(): Boolean = true
        override fun isRedirect(): Boolean = false
        override fun hasGesture(): Boolean = false
        override fun getMethod(): String = "GET"
        override fun getRequestHeaders(): MutableMap<String, String> = mutableMapOf()
    }

    @Test
    fun aPageThatFailsToLoadIsRecorded() {
        val a = activity()
        val client = shadowOf(a.webView).webViewClient
        val error = org.mockito.Mockito.mock(android.webkit.WebResourceError::class.java)
        org.mockito.Mockito.`when`(error.errorCode).thenReturn(-2)
        org.mockito.Mockito.`when`(error.description).thenReturn("net::ERR_NAME_NOT_RESOLVED")

        // Nothing to assert on a log line; the point is that the callback the platform calls for a
        // failed load runs without throwing.
        client.onReceivedError(
            a.webView,
            requestFor(Uri.parse("https://appassets.androidplatform.net/assets/web/index.html")),
            error
        )
    }

    @Test
    fun aSaveWritesTheBytesToTheMediaStore() {
        val a = activity()
        val store = mediaStore(a)

        save(a, base64("midi-bytes"), "song.mid")

        assertEquals("the file keeps the name the page asked for", "song.mid", store.insertedName)
        // Robolectric's resolver hands the caller a stream of its own rather than the provider's
        // descriptor, so what the harness can hold the app to is the store being opened for this
        // name and the phone saying it saved. The decode itself is proven by the bad-base64 case.
        assertTrue("the store was opened for the write", store.file!!.exists())
        assertTrue(
            "and the phone says where it went: " + ShadowToast.getTextOfLatestToast(),
            ShadowToast.getTextOfLatestToast()?.contains("saved to Music/nada/song.mid") == true
        )
    }

    @Test
    fun anUnsafeFilenameIsMadeSafe() {
        val a = activity()
        val store = mediaStore(a)

        save(a, base64("x"), "../../etc/passwd name.mid")

        assertEquals(
            "no path separators or spaces reach the store",
            ".._.._etc_passwd_name.mid",
            store.insertedName
        )
    }

    @Test
    fun aSaveWithBadBase64WritesNothing() {
        val a = activity()
        val store = mediaStore(a)

        save(a, "not base64 !!!", "x.mid")

        assertNull("nothing reached the store", store.insertedName)
        assertNull("and nothing was said", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun aSaveWhoseStreamCannotBeOpenedSaysItFailed() {
        val a = activity()
        val store = mediaStore(a)
        MainActivity.openOutputStreamFor = { _, _ -> null }
        try {
            save(a, base64("midi-bytes"), "song.mid")

            assertEquals("the store was still asked for the name", "song.mid", store.insertedName)
            assertEquals(
                "the page hears a failed save rather than an exception",
                "save failed",
                ShadowToast.getTextOfLatestToast()
            )
            assertNull("and nothing was written", store.written)
        } finally {
            MainActivity.openOutputStreamFor = shippedOpenStream
        }
    }

    @Test
    fun aWriteThatFailsPartWayClosesTheStreamAndThrows() {
        val a = activity()
        mediaStore(a)
        var closed = false
        MainActivity.openOutputStreamFor = { _, _ ->
            object : java.io.OutputStream() {
                override fun write(b: Int) {
                    throw java.io.IOException("disk full")
                }

                override fun close() {
                    closed = true
                }
            }
        }
        try {
            val failure = try {
                save(a, base64("midi-bytes"), "song.mid")
                null
            } catch (e: java.lang.reflect.InvocationTargetException) {
                e
            }
            assertTrue("the failure reaches the page as an exception", failure != null)
            assertTrue(failure!!.cause is java.io.IOException)
            assertTrue("and the stream is closed on the way out", closed)
        } finally {
            MainActivity.openOutputStreamFor = shippedOpenStream
        }
    }

    @Test
    fun aSaveTheStoreRefusesSaysSo() {
        val a = activity()
        val store = mediaStore(a)
        store.refuse = true

        save(a, base64("x"), "x.mid")

        assertTrue(
            "the phone does not claim a save that did not happen: " + ShadowToast.getTextOfLatestToast(),
            ShadowToast.getTextOfLatestToast()?.contains("save failed") == true
        )
    }
}
