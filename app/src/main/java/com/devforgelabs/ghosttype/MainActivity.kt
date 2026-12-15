package com.devforgelabs.ghosttype

import android.app.Activity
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

/** Android wrapper for the web keyboard contained in ghosttype-web-keyboard.zip. */
class MainActivity : Activity() {
    private var keyboardWebView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        keyboardWebView = WebView(this).apply {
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
                    return !request.url.toString().startsWith("file:///android_asset/webkeyboard/")
                }

                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    // The Android clipboard is provided natively because file:// clipboard access
                    // is disabled in some WebView versions. This does not alter the prototype UI.
                    view.evaluateJavascript(
                        """(function(){
                            document.addEventListener('click', function(event) {
                                var target = event.target;
                                while (target && target !== document && !target.matches('#copyBtn')) {
                                    target = target.parentElement;
                                }
                                if (!target || target === document) return;
                                event.preventDefault();
                                event.stopImmediatePropagation();
                                window.GhostTypeBridge.copyText(document.getElementById('editor').value);
                                target.textContent = 'Copied!';
                                setTimeout(function(){ target.textContent = 'Copy'; }, 1200);
                            }, true);
                        })();""",
                        null
                    )
                }
            }
            addJavascriptInterface(ClipboardBridge(this@MainActivity), "GhostTypeBridge")
            loadUrl("file:///android_asset/webkeyboard/index.html")
        }
        setContentView(keyboardWebView)
    }

    override fun onDestroy() {
        keyboardWebView?.apply {
            stopLoading()
            loadUrl("about:blank")
            removeJavascriptInterface("GhostTypeBridge")
            destroy()
        }
        keyboardWebView = null
        super.onDestroy()
    }

    private class ClipboardBridge(context: Context) {
        private val appContext = context.applicationContext

        @JavascriptInterface
        fun copyText(text: String) {
            val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("GhostType", text))
        }
    }
}
