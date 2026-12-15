package com.devforgelabs.ghosttype.ime

import android.content.ClipboardManager
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.*
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.devforgelabs.ghosttype.engine.*
import com.devforgelabs.ghosttype.storage.ClipEntity
import com.devforgelabs.ghosttype.storage.GhostTypeDatabase
import com.devforgelabs.ghosttype.storage.LegacyV6DatabaseMigrator
import com.devforgelabs.ghosttype.ui.GhostTypeKeyboardUI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.UUID

class GhostTypeService : InputMethodService(),
    LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner, SensorEventListener {

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    lateinit var database: GhostTypeDatabase
    lateinit var predictionEngine: GhostPredictionEngine
    private lateinit var clipboardManager: ClipboardManager
    private var sensorManager: SensorManager? = null
    private var lightSensor: Sensor? = null

    var ambientBrightnessFactor by mutableFloatStateOf(1.0f)
    var adaptiveBrightnessEnabled by mutableStateOf(true)
    var onlineFetchAndTranslateEnabled by mutableStateOf(true)
    var isIncognito by mutableStateOf(false)
    var isSensitiveField by mutableStateOf(false)
    var isCodeOrAddressField by mutableStateOf(false)
    var isNoSuggestionsEditor by mutableStateOf(false)
    var autocorrectAggressiveness by mutableStateOf(AutocorrectAggressiveness.CONSERVATIVE)
    var languagePreference by mutableStateOf(LanguagePreference.MIXED)

    var composingBuffer = StringBuilder()

    private val clipListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (isIncognito || isSensitiveField) return@OnPrimaryClipChangedListener
        val raw = clipboardManager.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
        if (!raw.isNullOrBlank()) {
            val boundedText = if (raw.length > 10000) raw.substring(0, 10000) else raw
            val isCode = boundedText.contains("{") || boundedText.contains(";") || boundedText.contains("fun ") || boundedText.contains("def ")
            serviceScope.launch {
                val existing = database.clipDao().findByContent(boundedText)
                val clip = ClipEntity(
                    id = existing?.id ?: "${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8)}",
                    content = boundedText,
                    isPinned = existing?.isPinned ?: false,
                    isCode = isCode,
                    timestamp = System.currentTimeMillis()
                )
                database.clipDao().insert(clip)
                database.clipDao().enforceBoundedLimit(maxUnpinned = 50)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
        database = GhostTypeDatabase.get(this)
        predictionEngine = GhostPredictionEngine(database.lexiconDao())
        serviceScope.launch {
            assets.open("lang_en_in/lexicon.tsv.gz").use { lexStream ->
                assets.open("lang_en_in/ngrams.tsv.gz").use { ngStream ->
                    predictionEngine.loadLanguagePackFromStreams(lexStream, ngStream, isGzipped = true)
                }
            }
            // Migrate legacy ghosttype_v6.db into ghosttype_v7.db before loading user learning
            LegacyV6DatabaseMigrator.importFromContextIfNeeded(this@GhostTypeService, database)
            predictionEngine.loadPersistedUserLearning()
        }
        clipboardManager = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboardManager.addPrimaryClipChangedListener(clipListener)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        lightSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_LIGHT)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        composingBuffer.clear()
        predictionEngine.lastAutoCorrection = null
        val profile = EditorContextAnalyzer.analyze(info)
        isSensitiveField = profile.isSensitiveField
        isCodeOrAddressField = profile.isCodeOrUrlOrEmail
        isNoSuggestionsEditor = profile.isNoSuggestionsRequested
        lightSensor?.let { sensorManager?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun onUpdateSelection(
        oldSelStart: Int, oldSelEnd: Int,
        newSelStart: Int, newSelEnd: Int,
        candidatesStart: Int, candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if ((oldSelStart != newSelStart || oldSelEnd != newSelEnd) && composingBuffer.isEmpty()) {
            predictionEngine.lastAutoCorrection = null
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        finishComposing()
        super.onFinishInputView(finishingInput)
        sensorManager?.unregisterListener(this)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (!adaptiveBrightnessEnabled || event?.sensor?.type != Sensor.TYPE_LIGHT) return
        val lux = event.values.firstOrNull() ?: return
        ambientBrightnessFactor = when {
            lux < 15f -> 0.58f
            lux < 80f -> 0.78f
            lux < 300f -> 0.92f
            else -> 1.0f
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // Keep the software keyboard available on OEMs that suppress IME views based on device heuristics.
    override fun onEvaluateInputViewShown(): Boolean = true

    override fun onCreateInputView(): View {
        // Start the Compose lifecycle when the view is created as well as when Android starts input.
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
        val composeView = ComposeView(this).apply {
            // IME hosts on some OEM builds measure wrap-content Compose roots as zero height.
            // Give the keyboard a real viewport so Compose can measure and draw its rows.
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                (300 * resources.displayMetrics.density + 0.5f).toInt()
            )
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(lifecycle))
        }
        // Attach ownership directly to the IME root view so Compose works across OEM window trees.
        composeView.setViewTreeLifecycleOwner(this)
        composeView.setViewTreeViewModelStoreOwner(this)
        composeView.setViewTreeSavedStateRegistryOwner(this)
        composeView.setContent { GhostTypeKeyboardUI(service = this@GhostTypeService) }
        return composeView
    }

    /**
     * Extracts:
     * 1) `currentWord`: active composing token (or empty if cursor is after whitespace/punctuation)
     * 2) `precedingWordsInSentence`: up to 3 words in the CURRENT sentence before `currentWord`
     * 3) `startsNewSentence`: true if the current word / next word begins a new sentence
     *    (empty buffer, or text before current word ends with `.`, `!`, `?`, or `
`)
     */
    fun getSentenceContext(): Triple<String, List<String>, Boolean> {
        val ic = currentInputConnection
        val before = ic?.getTextBeforeCursor(240, 0)?.toString() ?: ""

        if (composingBuffer.isNotEmpty()) {
            val withoutComposing = if (before.endsWith(composingBuffer.toString())) {
                before.dropLast(composingBuffer.length)
            } else before
            val sentenceClause = extractCurrentSentenceClause(withoutComposing)
            val words = GhostPredictionEngine.tokenizeUnicode(sentenceClause).takeLast(3)
            val startsNew = words.isEmpty()
            return Triple(composingBuffer.toString(), words, startsNew)
        }

        val endsWithSpaceOrNewline = before.endsWith(" ") || before.endsWith("\n")
        if (endsWithSpaceOrNewline || before.isEmpty()) {
            val sentenceClause = extractCurrentSentenceClause(before)
            val words = GhostPredictionEngine.tokenizeUnicode(sentenceClause).takeLast(3)
            val startsNew = words.isEmpty()
            return Triple("", words, startsNew)
        }

        val sentenceClause = extractCurrentSentenceClause(before)
        val allWords = GhostPredictionEngine.tokenizeUnicode(sentenceClause)
        val current = allWords.lastOrNull() ?: ""
        val prevWords = if (allWords.size > 1) allWords.dropLast(1).takeLast(3) else emptyList()
        val startsNew = prevWords.isEmpty()
        return Triple(current, prevWords, startsNew)
    }

    private fun extractCurrentSentenceClause(textBefore: String): String {
        val lastBoundary = textBefore.lastIndexOfAny(charArrayOf('.', '!', '?', '\n'))
        return if (lastBoundary >= 0) textBefore.substring(lastBoundary + 1) else textBefore
    }

    fun typeCharacter(ch: String) {
        val ic = currentInputConnection ?: return
        if (!isIncognito && !isSensitiveField) {
            predictionEngine.lastAutoCorrection?.let { accepted ->
                predictionEngine.recordCorrectionAccepted(accepted.originalTyped, accepted.correctedTo, isIncognito, isSensitiveField)
            }
        }
        predictionEngine.lastAutoCorrection = null

        val isWordChar = ch.length == 1 && (ch[0].isLetterOrDigit() || ch == "'" || ch == "-" || ch == ";")
        if (isWordChar && !isSensitiveField) {
            composingBuffer.append(ch)
            ic.setComposingText(composingBuffer.toString(), 1)
        } else {
            val (cur, prevInSentence, startsNew) = getSentenceContext()
            val isPunctuation = ch in listOf(".", ",", "!", "?", ";", ":")
            val endsSentence = ch in listOf(".", "!", "?")
            if (isPunctuation && cur.isNotEmpty() && !isSensitiveField && !isCodeOrAddressField && !isNoSuggestionsEditor) {
                val corrected = predictionEngine.autoCorrectWord(cur, prevInSentence, autocorrectAggressiveness, isSensitiveField)
                composingBuffer.clear()
                ic.commitText("$corrected$ch", 1)
                if (corrected != cur) {
                    predictionEngine.lastAutoCorrection = PendingAutoCorrection(cur, corrected, trailingSuffix = ch)
                }
                predictionEngine.recordCommittedWord(
                    recentWordsInSentence = prevInSentence,
                    committedWord = corrected,
                    startsNewSentence = startsNew,
                    endsCurrentSentence = endsSentence,
                    isIncognito = isIncognito,
                    isSensitiveField = isSensitiveField
                )
            } else {
                finishComposing()
                ic.commitText(ch, 1)
                if (cur.isNotEmpty()) {
                    predictionEngine.recordCommittedWord(
                        recentWordsInSentence = prevInSentence,
                        committedWord = cur,
                        startsNewSentence = startsNew,
                        endsCurrentSentence = endsSentence,
                        isIncognito = isIncognito,
                        isSensitiveField = isSensitiveField
                    )
                }
            }
        }
    }

    fun commitWordFromSuggestion(
        word: String,
        appendSpace: Boolean = true,
        wasAutoCorrection: Boolean = false,
        originalTyped: String = ""
    ) {
        val ic = currentInputConnection ?: return
        val (_, prevInSentence, startsNew) = getSentenceContext()

        if (composingBuffer.isNotEmpty()) {
            composingBuffer.clear()
            ic.commitText(if (appendSpace) "$word " else word, 1)
        } else {
            val (cur, _, _) = getSentenceContext()
            if (cur.isNotEmpty()) ic.deleteSurroundingText(cur.length, 0)
            ic.commitText(if (appendSpace) "$word " else word, 1)
        }

        if (wasAutoCorrection && originalTyped.isNotEmpty() && originalTyped != word) {
            predictionEngine.lastAutoCorrection = PendingAutoCorrection(originalTyped, word, if (appendSpace) " " else "")
        } else {
            predictionEngine.lastAutoCorrection = null
        }

        predictionEngine.recordCommittedWord(
            recentWordsInSentence = prevInSentence,
            committedWord = word,
            startsNewSentence = startsNew,
            endsCurrentSentence = false,
            isIncognito = isIncognito,
            isSensitiveField = isSensitiveField
        )
    }

    fun finishComposing() {
        if (composingBuffer.isNotEmpty()) {
            currentInputConnection?.finishComposingText()
            composingBuffer.clear()
        }
    }

    fun commitRawText(text: String) {
        predictionEngine.lastAutoCorrection = null
        finishComposing()
        currentInputConnection?.commitText(text, 1)
    }

    fun deleteChar(): Boolean {
        val ic = currentInputConnection ?: return false
        val pending = predictionEngine.lastAutoCorrection
        if (pending != null) {
            val expectedSuffix = "${pending.correctedTo}${pending.trailingSuffix}"
            val before = ic.getTextBeforeCursor(expectedSuffix.length + 4, 0)?.toString() ?: ""
            if (before.endsWith(expectedSuffix)) {
                ic.deleteSurroundingText(expectedSuffix.length, 0)
                composingBuffer.clear()
                composingBuffer.append(pending.originalTyped)
                ic.setComposingText(composingBuffer.toString(), 1)
                predictionEngine.recordCorrectionRejected(pending.originalTyped, pending.correctedTo, isIncognito, isSensitiveField)
                predictionEngine.lastAutoCorrection = null
                return true
            }
            predictionEngine.lastAutoCorrection = null
        }

        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            composingBuffer.clear()
            ic.commitText("", 1)
            return false
        }
        if (composingBuffer.isNotEmpty()) {
            composingBuffer.deleteCharAt(composingBuffer.length - 1)
            if (composingBuffer.isEmpty()) ic.commitText("", 1)
            else ic.setComposingText(composingBuffer.toString(), 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
        return false
    }

    fun deleteWholeWord() {
        predictionEngine.lastAutoCorrection = null
        val ic = currentInputConnection ?: return
        if (composingBuffer.isNotEmpty()) {
            composingBuffer.clear()
            ic.commitText("", 1)
            return
        }
        val before = ic.getTextBeforeCursor(80, 0)?.toString() ?: return
        if (before.isEmpty()) return
        val trimmedEnd = before.trimEnd()
        val trailingSpaces = before.length - trimmedEnd.length
        val lastSpace = trimmedEnd.lastIndexOfAny(charArrayOf(' ', '\n', '\t'))
        val wordLen = if (lastSpace == -1) trimmedEnd.length else (trimmedEnd.length - lastSpace - 1)
        val totalDelete = (wordLen + trailingSpaces).coerceAtLeast(1)
        ic.deleteSurroundingText(totalDelete, 0)
    }

    fun previewGestureDeleteWords(wordCount: Int) {
        predictionEngine.lastAutoCorrection = null
        val ic = currentInputConnection ?: return
        finishComposing()
        val before = ic.getTextBeforeCursor(300, 0)?.toString() ?: return
        val cursorEnd = before.length
        if (wordCount <= 0) {
            val fullBefore = ic.getTextBeforeCursor(2000, 0)?.length ?: 0
            val selectedLen = ic.getSelectedText(0)?.length ?: 0
            ic.setSelection(fullBefore + selectedLen, fullBefore + selectedLen)
            return
        }
        var idx = cursorEnd
        var wordsFound = 0
        while (idx > 0 && wordsFound < wordCount) {
            while (idx > 0 && before[idx - 1].isWhitespace()) idx--
            if (idx > 0) {
                while (idx > 0 && !before[idx - 1].isWhitespace()) idx--
                wordsFound++
            }
        }
        val charsToSelect = cursorEnd - idx
        val absoluteEnd = (ic.getTextBeforeCursor(2000, 0)?.length ?: 0) + (ic.getSelectedText(0)?.length ?: 0)
        val absoluteStart = (absoluteEnd - charsToSelect).coerceAtLeast(0)
        ic.setSelection(absoluteStart, absoluteEnd)
    }

    fun commitGestureDelete() {
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) ic.commitText("", 1)
    }

    fun moveCursorByChars(delta: Int) {
        finishComposing()
        val ic = currentInputConnection ?: return
        val before = ic.getTextBeforeCursor(1000, 0)?.length ?: 0
        val target = (before + delta).coerceAtLeast(0)
        ic.setSelection(target, target)
    }

    fun moveCursorByWords(wordSteps: Int) {
        finishComposing()
        val ic = currentInputConnection ?: return
        if (wordSteps > 0) {
            val after = ic.getTextAfterCursor(200, 0)?.toString() ?: return
            val match = Regex("^\\s*\\S+").find(after)
            moveCursorByChars(match?.value?.length ?: after.length)
        } else if (wordSteps < 0) {
            val before = ic.getTextBeforeCursor(200, 0)?.toString() ?: return
            val match = Regex("\\S+\\s*$").find(before)
            moveCursorByChars(-(match?.value?.length ?: before.length))
        }
    }

    fun sendEnter() {
        finishComposing()
        sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
    }

    fun triggerHaptic() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator.vibrate(VibrationEffect.createOneShot(14L, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    fun clearLearnedVocabulary() {
        predictionEngine.clearLearnedVocabulary()
        serviceScope.launch {
            database.lexiconDao().clearAllWordsAndBlocks()
            database.lexiconDao().clearAllNgrams()
            database.lexiconDao().clearAllFeedback()
        }
    }

    fun clearRejectedWords() {
        predictionEngine.clearRejectedWords()
        serviceScope.launch {
            database.lexiconDao().clearRejectedWords()
            database.lexiconDao().clearAllFeedback()
        }
    }

    fun clearClipboardHistory() {
        serviceScope.launch {
            database.clipDao().clearAllClips()
        }
    }

    override fun onDestroy() {
        clipboardManager.removePrimaryClipChangedListener(clipListener)
        sensorManager?.unregisterListener(this)
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
        super.onDestroy()
    }
}
