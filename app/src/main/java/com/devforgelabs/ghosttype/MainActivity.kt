package com.devforgelabs.ghosttype

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.view.inputmethod.InputMethodManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/** Hosts the complete offline keyboard app and provides tightly scoped Android APIs. */
class MainActivity : Activity() {
    private var keyboardWebView: WebView? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var pendingVoiceLanguage = "en-IN"
    private var startVoiceAfterPermission = false
    private var pageReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        keyboardWebView = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = false
            settings.allowFileAccess = true
            settings.allowContentAccess = false
            settings.allowFileAccessFromFileURLs = false
            settings.allowUniversalAccessFromFileURLs = false
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return !request.url.toString().startsWith("file:///android_asset/ghosttype/")
                }

                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    pageReady = true
                }
            }
            addJavascriptInterface(AppBridge(), "GhostTypeBridge")
            loadUrl("file:///android_asset/ghosttype/index.html")
        }
        setContentView(keyboardWebView)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MICROPHONE) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                if (startVoiceAfterPermission) startOfflineVoice(pendingVoiceLanguage)
                else postStatus("Microphone permission granted")
            } else postStatus("Microphone permission denied; voice input was not started")
            startVoiceAfterPermission = false
        }
    }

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

    private inner class AppBridge {
        @JavascriptInterface
        fun copyText(text: String) {
            runOnUiThread {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("GhostType", text))
                postStatus("Copied privately to the device clipboard")
            }
        }

        @JavascriptInterface
        fun requestMicrophone() {
            runOnUiThread { requestMicIfNeeded() }
        }

        @JavascriptInterface
        fun setupKeyboard() {
            runOnUiThread {
                val manager = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                if (manager.enabledInputMethodList.none { it.packageName == packageName }) {
                    startActivity(Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS))
                } else manager.showInputMethodPicker()
            }
        }

        @JavascriptInterface
        fun showImePicker() {
            runOnUiThread {
                (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            }
        }

        @JavascriptInterface
        fun startVoice(language: String) {
            runOnUiThread {
                pendingVoiceLanguage = if (language == "hi" || language == "hi-IN") "hi-IN" else "en-IN"
                requestMicIfNeeded(startAfterGrant = true)
            }
        }
    }

    private fun requestMicIfNeeded(startAfterGrant: Boolean = false) {
        startVoiceAfterPermission = startAfterGrant
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (startAfterGrant) startOfflineVoice(pendingVoiceLanguage) else postStatus("Microphone permission is ready")
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MICROPHONE)
        }
    }

    private fun startOfflineVoice(language: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            postStatus("On-device speech recognition is unavailable on this device; no online fallback was used")
            return
        }
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = try {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
        } catch (_: Exception) {
            postStatus("Could not start the on-device speech recognizer")
            return
        }
        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = postStatus("Listening on this device…")
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = postStatus("Finishing offline recognition…")
            override fun onError(error: Int) {
                postStatus("Offline voice input failed ($error). Tap the mic to retry")
                destroyRecognizer()
            }
            override fun onResults(results: Bundle?) {
                val recognized = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (recognized.isNotBlank()) {
                    keyboardWebView?.evaluateJavascript("window.ghostTypeAcceptVoiceText && window.ghostTypeAcceptVoiceText(${JSONObject.quote(recognized)});", null)
                    postStatus("Inserted using on-device voice")
                } else postStatus("No speech recognized")
                destroyRecognizer()
            }
            override fun onPartialResults(partialResults: Bundle?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak privately on device")
        }
        try {
            postStatus("Starting on-device voice…")
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            postStatus("Could not start offline voice input")
            destroyRecognizer()
        }
    }

    private fun destroyRecognizer() {
        speechRecognizer?.destroy()
        speechRecognizer = null
    }

    private fun postStatus(message: String) {
        runOnUiThread {
            if (!pageReady) return@runOnUiThread
            keyboardWebView?.evaluateJavascript("window.ghostTypeVoiceStatus && window.ghostTypeVoiceStatus(${JSONObject.quote(message)});", null)
        }
    }

    companion object {
        private const val REQUEST_MICROPHONE = 74
    }
}
