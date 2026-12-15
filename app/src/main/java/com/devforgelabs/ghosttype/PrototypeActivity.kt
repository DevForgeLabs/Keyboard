package com.devforgelabs.ghosttype

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity

/** Hosts the user-provided keyboard prototype as-is inside the Android app. */
class PrototypeActivity : ComponentActivity() {
    private var prototypeWebView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        prototypeWebView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return !request.url.toString().startsWith("file:///android_asset/")
                }

                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    // Clipboard writes are not available to file:// pages in all Android WebViews.
                    // Intercept only the existing Copy button; all prototype UI and logic stay intact.
                    view.evaluateJavascript(
                        """(function(){
                            document.addEventListener('click', function(event) {
                                var button = event.target.closest('#copyBtn');
                                if (!button) return;
                                event.preventDefault();
                                event.stopImmediatePropagation();
                                window.GhostTypeBridge.copyText(document.getElementById('editor').value);
                                button.textContent = 'Copied!';
                                setTimeout(function(){ button.textContent = 'Copy'; }, 1200);
                            }, true);
                        })();""",
                        null
                    )
                }
            }
            addJavascriptInterface(ClipboardBridge(this@PrototypeActivity), "GhostTypeBridge")
            loadUrl("file:///android_asset/ghosttype-keyboard.html")
        }
        setContentView(prototypeWebView)
    }

    override fun onDestroy() {
        prototypeWebView?.apply {
            stopLoading()
            loadUrl("about:blank")
            removeJavascriptInterface("GhostTypeBridge")
            destroy()
        }
        prototypeWebView = null
        super.onDestroy()
    }

    private class ClipboardBridge(private val context: Context) {
        @JavascriptInterface
        fun copyText(text: String) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("GhostType", text))
        }
    }
}
