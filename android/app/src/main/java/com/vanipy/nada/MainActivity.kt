package com.vanipy.nada

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import android.util.Base64
import android.util.Log
import androidx.webkit.WebViewAssetLoader

class MainActivity : Activity() {

    internal lateinit var webView: WebView

    companion object {
        /**
         * Test seam: how a save opens its destination. The app asks the content resolver; a JVM test
         * can answer with no stream, which is the case the page has to hear as a failed save.
         */
        var openOutputStreamFor: (Context, Uri) -> java.io.OutputStream? = { context, uri ->
            context.contentResolver.openOutputStream(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val webView = WebView(this)
        this.webView = webView
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        // Serve the bundled web assets over the reserved appassets domain instead
        // of file:///android_asset, which WebView restricts for targetSdk 30+.
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: android.webkit.WebResourceError
            ) {
                Log.e("nada", "WebView error ${error.errorCode} ${error.description} for ${request.url}")
            }
        }
        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun saveMidi(base64Data: String, filename: String) {
                val safeName = filename.replace(Regex("[^A-Za-z0-9._-]"), "_")
                Log.i("nada", "saveMidi called: $safeName")
                val bytes = try {
                    Base64.decode(base64Data, Base64.DEFAULT)
                } catch (e: Exception) {
                    Log.e("nada", "saveMidi base64 decode failed", e)
                    return
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                    put(MediaStore.MediaColumns.MIME_TYPE, "audio/midi")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Music/nada")
                }
                // MediaStore.Files only allows Download/ and Documents/ as primary
                // directories; audio (incl. MIDI) must go through the Audio collection
                // for Music/ to be accepted.
                val uri = contentResolver.insert(
                    MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                    values
                )
                Log.i("nada", "saveMidi insert uri=$uri bytes=${bytes.size}")
                val ok = uri?.let { openOutputStreamFor(this@MainActivity, it) }?.use {
                    it.write(bytes)
                    true
                } ?: false
                Log.i("nada", "saveMidi write ok=$ok")
                runOnUiThread {
                    val msg = if (ok) "saved to Music/nada/$safeName" else "save failed"
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                }
            }
        }, "NadaBridge")
        webView.loadUrl("https://appassets.androidplatform.net/assets/web/index.html")
        setContentView(webView)
    }
}
