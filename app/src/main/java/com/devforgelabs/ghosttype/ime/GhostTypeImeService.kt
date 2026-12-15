package com.devforgelabs.ghosttype.ime

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/** System IME that renders the bundled GhostType keyboard and forwards edits to the focused app. */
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
                    return !request.url.toString().startsWith("file:///android_asset/ghosttype/")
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
                (330 * resources.displayMetrics.density + 0.5f).toInt()
            )
            webView.loadUrl("file:///android_asset/ghosttype/index.html")
        }
    }

    private var speechRecognizer: SpeechRecognizer? = null

    override fun onDestroy() {
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = null
        keyboardWebView?.apply {
            stopLoading()
            loadUrl("about:blank")
            removeJavascriptInterface("GhostTypeBridge")
            destroy()
        }
        keyboardWebView = null
        super.onDestroy()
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

        @JavascriptInterface
        fun moveCursor(direction: Int, byWord: Boolean) {
            mainHandler.post {
                val connection = currentInputConnection ?: return@post
                val before = connection.getTextBeforeCursor(1000, 0)?.toString().orEmpty()
                val after = connection.getTextAfterCursor(1000, 0)?.toString().orEmpty()
                val extracted = connection.getExtractedText(ExtractedTextRequest(), 0)
                val selectionStart = extracted?.selectionStart?.takeIf { it >= 0 } ?: before.length
                val selectionEnd = extracted?.selectionEnd?.takeIf { it >= 0 } ?: selectionStart
                val target = if (direction < 0) {
                    val localTarget = if (byWord) {
                        val trimmedEnd = before.trimEnd().length
                        before.substring(0, trimmedEnd).indexOfLast { it.isWhitespace() } + 1
                    } else if (before.isEmpty()) 0 else before.offsetByCodePoints(before.length, -1)
                    selectionStart - (before.length - localTarget)
                } else {
                    val offset = if (byWord) {
                        val leading = after.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) after.length else it }
                        val boundary = after.indexOfFirstFrom(leading) { it.isWhitespace() }
                        if (boundary < 0) after.length else boundary
                    } else if (after.isEmpty()) 0 else after.offsetByCodePoints(0, 1)
                    selectionEnd + offset
                }
                connection.setSelection(target.coerceAtLeast(0), target.coerceAtLeast(0))
            }
        }

        @JavascriptInterface
        fun deleteWholeWord() {
            mainHandler.post {
                val connection = currentInputConnection ?: return@post
                val selected = connection.getSelectedText(0)
                if (!selected.isNullOrEmpty()) {
                    connection.commitText("", 1)
                    return@post
                }
                val before = connection.getTextBeforeCursor(500, 0)?.toString().orEmpty()
                val match = Regex("\\s*[\\p{L}\\p{N}_]+\\s*$").find(before)
                val count = match?.value?.codePointCount(0, match.value.length) ?: if (before.isNotEmpty()) 1 else 0
                if (count > 0) connection.deleteSurroundingTextInCodePoints(count, 0)
            }
        }

        @JavascriptInterface
        fun clearText() {
            mainHandler.post {
                val connection = currentInputConnection ?: return@post
                connection.performContextMenuAction(android.R.id.selectAll)
                connection.commitText("", 1)
            }
        }

        @JavascriptInterface
        fun showImePicker() {
            mainHandler.post {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            }
        }

        @JavascriptInterface
        fun requestMicrophone() {
            mainHandler.post {
                val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            }
        }

        @JavascriptInterface
        fun startVoice(language: String) {
            mainHandler.post { startOfflineVoice(language) }
        }
    }

    private fun startOfflineVoice(language: String) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            showVoiceStatus("Allow microphone in GhostType app settings, then tap the mic again")
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            showVoiceStatus("On-device speech recognition is unavailable; no online fallback was used")
            return
        }
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = try { SpeechRecognizer.createOnDeviceSpeechRecognizer(this) } catch (_: Exception) {
            showVoiceStatus("Could not start on-device voice input")
            return
        }
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = showVoiceStatus("Listening on this device…")
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = showVoiceStatus("Finishing offline recognition…")
            override fun onError(error: Int) { showVoiceStatus("Offline voice input failed ($error)"); stopRecognizer() }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isNotBlank()) {
                    keyboardWebView?.evaluateJavascript("window.ghostTypeAcceptVoiceText && window.ghostTypeAcceptVoiceText(${JSONObject.quote(text)});", null)
                    showVoiceStatus("Inserted using on-device voice")
                } else showVoiceStatus("No speech recognized")
                stopRecognizer()
            }
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val safeLanguage = if (language == "hi-IN") "hi-IN" else "en-IN"
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, safeLanguage)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        try {
            showVoiceStatus("Starting on-device voice…")
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) { showVoiceStatus("Could not start offline voice input"); stopRecognizer() }
    }

    private fun stopRecognizer() {
        speechRecognizer?.destroy()
        speechRecognizer = null
    }

    private fun showVoiceStatus(message: String) {
        keyboardWebView?.evaluateJavascript("window.ghostTypeVoiceStatus && window.ghostTypeVoiceStatus(${JSONObject.quote(message)});", null)
    }
}

private inline fun String.indexOfFirstFrom(startIndex: Int, predicate: (Char) -> Boolean): Int {
    for (index in startIndex.coerceAtLeast(0) until length) if (predicate(this[index])) return index
    return -1
}
