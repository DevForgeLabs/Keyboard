package com.devforgelabs.ghosttype.ime

import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/** System IME that renders the ZIP keyboard and forwards key actions to the focused app. */
class GhostTypeImeService : InputMethodService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var keyboardWebView: WebView? = null
    private var pageReady = false
    private var inputViewStarted = false

    override fun onEvaluateInputViewShown(): Boolean = true

    override fun onCreateInputView(): View {
        pageReady = false
        return WebView(this).also { webView ->
            keyboardWebView = webView
            webView.setBackgroundColor(android.graphics.Color.BLACK)
            webView.settings.javaScriptEnabled = true
            webView.settings.domStorageEnabled = true
            webView.settings.allowFileAccess = true
            webView.settings.allowContentAccess = false
            webView.settings.allowFileAccessFromFileURLs = false
            webView.settings.allowUniversalAccessFromFileURLs = false
            webView.webChromeClient = WebChromeClient()
            webView.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return !request.url.toString().startsWith("file:///android_asset/ime/")
                }

                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    pageReady = true
                    synchronizeEditorMirror()
                }
            }
            webView.addJavascriptInterface(ImeBridge(), "GhostTypeBridge")
            webView.layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (280 * resources.displayMetrics.density + 0.5f).toInt()
            )
            webView.loadUrl("file:///android_asset/ime/index.html")
        }
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        inputViewStarted = true
        synchronizeEditorMirror()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        inputViewStarted = false
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (oldSelStart != newSelStart || oldSelEnd != newSelEnd) synchronizeEditorMirror()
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

    private fun synchronizeEditorMirror() {
        if (!pageReady || !inputViewStarted) return
        val beforeCursor = currentInputConnection?.getTextBeforeCursor(240, 0)?.toString().orEmpty()
        val script = "window.GhostTypeIme && window.GhostTypeIme.setInitialText(${JSONObject.quote(beforeCursor)});"
        keyboardWebView?.evaluateJavascript(script, null)
    }

    private inner class ImeBridge {
        @JavascriptInterface
        fun commitText(text: String) {
            mainHandler.post {
                currentInputConnection?.commitText(text, 1)
            }
        }

        @JavascriptInterface
        fun deleteBackward() {
            mainHandler.post {
                val connection = currentInputConnection ?: return@post
                if (connection.getSelectedText(0)?.isNotEmpty() == true) {
                    connection.commitText("", 1)
                } else {
                    connection.deleteSurroundingTextInCodePoints(1, 0)
                }
            }
        }

        @JavascriptInterface
        fun replaceBeforeCursor(codePointCount: Int, replacement: String) {
            mainHandler.post {
                val connection = currentInputConnection ?: return@post
                val selectedText = connection.getSelectedText(0)
                if (selectedText?.isNotEmpty() == true) {
                    connection.commitText("", 1)
                } else if (codePointCount > 0) {
                    connection.deleteSurroundingTextInCodePoints(codePointCount, 0)
                }
                connection.commitText(replacement, 1)
            }
        }

        @JavascriptInterface
        fun performEnter() {
            mainHandler.post {
                val info = currentInputEditorInfo
                val connection = currentInputConnection ?: return@post
                val action = info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
                val multiline = (info?.inputType ?: 0).and(android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0
                if (!multiline && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
                    connection.performEditorAction(action)
                } else {
                    sendDownUpKeyEvents(android.view.KeyEvent.KEYCODE_ENTER)
                }
            }
        }
    }
}
