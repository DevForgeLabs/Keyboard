package com.devforgelabs.ghosttype.ime

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.Log
import android.util.TypedValue
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.devforgelabs.ghosttype.engine.AutocorrectAggressiveness
import com.devforgelabs.ghosttype.engine.EmojiRepository
import com.devforgelabs.ghosttype.engine.HybridTranslatorEngine
import com.devforgelabs.ghosttype.engine.LanguagePreference
import com.devforgelabs.ghosttype.engine.OnlineDatabaseFetcher
import com.devforgelabs.ghosttype.engine.SuggestionResult
import com.devforgelabs.ghosttype.storage.ClipEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A platform-View IME surface. Keeping the input surface in Android Views avoids OEM-specific
 * Compose window/lifecycle behavior while reusing the same GhostType service and prediction engine.
 */
class GhostTypeNativeKeyboardView(
    context: Context,
    private val service: GhostTypeService
) : LinearLayout(context) {

    private enum class Panel { KEYS, EMOJI, CLIPBOARD, TRANSLATE, SETTINGS, PAD }
    private enum class TextTarget { NONE, EMOJI_SEARCH, TRANSLATE }
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var clipObserver: Job? = null
    private var panel = Panel.KEYS
    private var textTarget = TextTarget.NONE
    private var symbolPage = 0
    private var shiftState = 0
    private var lastShiftTap = 0L
    private var devRow = false
    private var mousepadEnabled = false
    private var wordGlide = true
    private var suggestionsEnabled = true
    private var lastSuggestion = SuggestionResult("", emptyList(), false)
    private var clips: List<ClipEntity> = emptyList()
    private var fetchStatus = "Offline lexicon"
    private var emojiCategory = "Smileys"
    private var emojiQuery = ""
    private val recentEmojis = mutableListOf<String>()
    private var translateText = ""
    private var translateOutput = ""
    private var translateStatus = "Ready"
    private var sourceIndex = 0
    private var targetIndex = 1
    private var longPressedWord: String? = null
    private var contentHost: LinearLayout? = null
    private var toolbar: LinearLayout? = null
    private var suggestionHost: LinearLayout? = null

    private val dp = { value: Int -> (value * resources.displayMetrics.density).roundToInt() }

    init {
        orientation = VERTICAL
        setBackgroundColor(Color.BLACK)
        setPadding(dp(4), dp(4), dp(4), dp(4))
        isFocusable = false
        render()
        observeClipboard()
    }

    fun refreshFromService() {
        alpha = if (service.adaptiveBrightnessEnabled) service.ambientBrightnessFactor else 1f
    }

    fun refreshEditorState() {
        updateToolbar()
        renderPanel()
        requestSuggestions()
    }

    private fun observeClipboard() {
        if (clipObserver != null) return
        clipObserver = uiScope.launch {
            try {
                service.database.clipDao().observeAll().collect { values ->
                    clips = values
                    if (panel == Panel.CLIPBOARD) renderPanel()
                    updateToolbar()
                }
            } catch (e: Exception) {
                // A clipboard/database problem must never prevent the keyboard keys from appearing.
                Log.e("GhostTypeIME", "Clipboard stream unavailable", e)
                clips = emptyList()
            }
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        clipObserver?.cancel()
        clipObserver = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        observeClipboard()
    }

    fun dispose() {
        clipObserver?.cancel()
        uiScope.cancel()
    }

    private fun render() {
        removeAllViews()
        toolbar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(3))
        }
        val scroller = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(toolbar, LayoutParams(LayoutParams.WRAP_CONTENT, dp(34)))
        }
        addView(scroller, LayoutParams(LayoutParams.MATCH_PARENT, dp(37)))
        contentHost = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.TOP
        }
        addView(contentHost, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        updateToolbar()
        renderPanel()
        refreshFromService()
    }

    private fun updateToolbar() {
        val bar = toolbar ?: return
        bar.removeAllViews()
        val items = listOf(
            "⚙ Settings" to { setPanel(Panel.SETTINGS) },
            "📋 Clip ${if (service.isIncognito || service.isSensitiveField) "Locked" else clips.size}" to { setPanel(Panel.CLIPBOARD) },
            "文A Translate" to { setPanel(Panel.TRANSLATE) },
            "⌖ Pad" to { mousepadEnabled = !mousepadEnabled; panel = if (mousepadEnabled) Panel.PAD else Panel.KEYS; renderPanel() },
            "</> Dev" to { devRow = !devRow; panel = Panel.KEYS; renderPanel() },
            (if (service.isIncognito) "👻 Incognito ON" else "👻 Incognito") to {
                service.isIncognito = !service.isIncognito
                updateToolbar()
                if (panel == Panel.CLIPBOARD) renderPanel()
            }
        )
        items.forEach { (title, action) ->
            val active = when {
                title.contains("Settings") -> panel == Panel.SETTINGS
                title.startsWith("📋") -> panel == Panel.CLIPBOARD
                title.contains("Translate") -> panel == Panel.TRANSLATE
                title.contains("Pad") -> panel == Panel.PAD
                title.contains("Dev") -> devRow
                title.contains("Incognito") -> service.isIncognito
                else -> false
            }
            bar.addView(chip(title, active, action), LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(29)).apply {
                marginEnd = dp(4)
            })
        }
    }

    private fun setPanel(value: Panel) {
        panel = value
        textTarget = TextTarget.NONE
        updateToolbar()
        renderPanel()
    }

    private fun renderPanel() {
        val host = contentHost ?: return
        host.removeAllViews()
        when (panel) {
            Panel.KEYS -> renderKeys(host)
            Panel.EMOJI -> renderEmoji(host)
            Panel.CLIPBOARD -> renderClipboard(host)
            Panel.TRANSLATE -> renderTranslate(host)
            Panel.SETTINGS -> renderSettings(host)
            Panel.PAD -> renderPad(host)
        }
        alpha = if (service.adaptiveBrightnessEnabled) service.ambientBrightnessFactor else 1f
    }

    private fun renderKeys(host: LinearLayout) {
        service.predictionEngine.lastAutoCorrection?.let { correction ->
            host.addView(chip("Corrected ${correction.originalTyped} → ${correction.correctedTo} · ⌫ to undo", false, {
                service.deleteChar()
                requestSuggestions()
            }), LayoutParams(LayoutParams.MATCH_PARENT, dp(28)))
        }
        suggestionHost = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(3))
        }
        if (service.isSensitiveField) {
            suggestionHost?.addView(label("Sensitive field — suggestions and learning paused", 10, 0xFF888888.toInt()),
                LayoutParams(LayoutParams.MATCH_PARENT, dp(31)))
        } else {
            host.addView(suggestionHost, LayoutParams(LayoutParams.MATCH_PARENT, dp(34)))
            drawSuggestions()
        }

        longPressedWord?.let { word ->
            val actions = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            actions.addView(label("Word: $word", 11, Color.WHITE), LayoutParams(0, dp(28), 1f))
            if (!service.isIncognito && !service.isSensitiveField) {
                actions.addView(chip("★ Save", false, {
                    service.predictionEngine.saveToPinnedMemory(word, service.isIncognito, service.isSensitiveField)
                    longPressedWord = null; requestSuggestions(); renderPanel()
                }))
            }
            actions.addView(chip("Remove", false, {
                service.predictionEngine.blockSuggestion(word, service.isIncognito, service.isSensitiveField)
                longPressedWord = null; requestSuggestions(); renderPanel()
            }))
            host.addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, dp(30)))
        }

        if (devRow) {
            val dev = LinearLayout(context).apply { orientation = HORIZONTAL }
            listOf("{", "}", "(", ")", "[", "]", ";", "=>", "->", "</>", "Tab").forEach { token ->
                dev.addView(keyView(token, 10, false) {
                    service.commitRawText(if (token == "Tab") "    " else token)
                }, LinearLayout.LayoutParams(0, dp(28), 1f).apply { marginEnd = dp(2) })
            }
            host.addView(dev, LayoutParams(LayoutParams.MATCH_PARENT, dp(31)))
        }

        val rows = when (symbolPage) {
            0 -> listOf("qwertyuiop".map { it.toString() }, "asdfghjkl".map { it.toString() }, "zxcvbnm".map { it.toString() })
            1 -> listOf("1234567890".map { it.toString() }, listOf("@", "#", "₹", "_", "&", "-", "+", "(", ")", "/"), listOf("*", "\"", "'", ":", ";", "!", "?"))
            else -> listOf(listOf("~", "`", "|", "•", "√", "π", "÷", "×", "§", "Δ"), listOf("£", "¢", "€", "¥", "^", "°", "=", "{", "}", "\\"), listOf("%", "©", "®", "™", "✓", "[", "]", "<", ">"))
        }
        rows.forEachIndexed { rowIndex, row ->
            val line = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(if (rowIndex == 1 && symbolPage == 0) dp(9) else 0, dp(1), 0, dp(1))
            }
            if (rowIndex == 2) {
                val modifier = if (symbolPage == 0) (if (shiftState > 0) "⇧" else "⇧") else if (symbolPage == 1) "=\\<" else "?123"
                line.addView(keyView(modifier, 12, shiftState > 0 && symbolPage == 0, 0xFF4A4A4A.toInt()) {
                    service.triggerHaptic()
                    if (symbolPage == 0) {
                        val now = System.currentTimeMillis()
                        shiftState = when { shiftState == 2 -> 0; now - lastShiftTap < 350 -> 2; shiftState == 1 -> 0; else -> 1 }
                        lastShiftTap = now
                    } else symbolPage = if (symbolPage == 1) 2 else 1
                    renderPanel()
                }, LinearLayout.LayoutParams(0, dp(42), 1.25f).apply { marginEnd = dp(4) })
            }
            row.forEach { raw ->
                val shown = if (symbolPage == 0 && shiftState > 0) raw.uppercase() else raw
                val bg = when (rowIndex) { 0 -> 0xFFD9D9D9.toInt(); 1 -> 0xFFA6A6A6.toInt(); else -> 0xFF666666.toInt() }
                line.addView(keyView(shown, 17, false, bg) {
                    service.triggerHaptic()
                    sendText(shown)
                    if (symbolPage == 0 && shiftState == 1) shiftState = 0
                    renderPanel()
                    requestSuggestions()
                }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(3) })
            }
            if (rowIndex == 2) {
                val backspace = keyView("⌫", 17, false, 0xFF4A4A4A.toInt()) {
                    handleDelete()
                    requestSuggestions()
                }
                backspace.setOnLongClickListener {
                    if (textTarget == TextTarget.NONE) service.deleteWholeWord()
                    true
                }
                line.addView(backspace, LinearLayout.LayoutParams(0, dp(42), 1.35f).apply { marginStart = dp(1) })
            }
            host.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, dp(45)))
        }

        val bottom = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bottom.addView(keyView(if (symbolPage == 0) "?123" else "ABC", 11, true, 0xFF3A3A3A.toInt()) {
            symbolPage = if (symbolPage == 0) 1 else 0; renderPanel()
        }, LinearLayout.LayoutParams(0, dp(42), 1.4f).apply { marginEnd = dp(3) })
        bottom.addView(keyView("☺", 17, true, 0xFF3A3A3A.toInt()) { setPanel(Panel.EMOJI) },
            LinearLayout.LayoutParams(0, dp(42), 1.1f).apply { marginEnd = dp(3) })
        bottom.addView(keyView("G H O S T M O S T", 10, false, 0xFF424242.toInt()) { handleSpace() },
            LinearLayout.LayoutParams(0, dp(42), 4.2f).apply { marginEnd = dp(3) })
        bottom.addView(keyView(".", 17, false, 0xFF3A3A3A.toInt()) { sendText("."); requestSuggestions() },
            LinearLayout.LayoutParams(0, dp(42), 0.9f).apply { marginEnd = dp(3) })
        bottom.addView(keyView("↵", 17, true, 0xFFD9D9D9.toInt()) { service.sendEnter(); requestSuggestions() },
            LinearLayout.LayoutParams(0, dp(42), 1.35f))
        host.addView(bottom, LayoutParams(LayoutParams.MATCH_PARENT, dp(45)))

        if (mousepadEnabled) {
            val pad = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
            pad.addView(chip("◀", false, { service.moveCursorByChars(-1) }))
            pad.addView(chip(if (wordGlide) "Word Glide" else "Char Glide", false, { wordGlide = !wordGlide; renderPanel() }))
            pad.addView(chip("▶", false, { service.moveCursorByChars(1) }))
            host.addView(pad, LayoutParams(LayoutParams.MATCH_PARENT, dp(34)))
        }
    }

    private fun drawSuggestions() {
        val row = suggestionHost ?: return
        row.removeAllViews()
        if (!suggestionsEnabled) {
            row.addView(label("Suggestions off", 11, 0xFF888888.toInt()), LayoutParams(0, dp(30), 1f)); return
        }
        if (lastSuggestion.candidates.isEmpty()) {
            val typed = lastSuggestion.typedLiteral.ifBlank { "Ready" }
            row.addView(label(typed, 11, 0xFF888888.toInt()), LayoutParams(0, dp(30), 1f)); return
        }
        val values = if (lastSuggestion.isComposingWord) {
            listOf(lastSuggestion.typedLiteral) + lastSuggestion.candidates.take(2).map { it.word }
        } else lastSuggestion.candidates.take(3).map { it.word }
        values.forEachIndexed { index, word ->
            row.addView(chip(word, index == 1, {
                service.commitWordFromSuggestion(word, appendSpace = true)
                longPressedWord = null
                requestSuggestions()
            }, longClick = { longPressedWord = word; renderPanel() }),
                LinearLayout.LayoutParams(0, dp(30), 1f).apply { marginEnd = dp(4) })
        }
    }

    private fun requestSuggestions() {
        if (panel != Panel.KEYS || !suggestionsEnabled || service.isSensitiveField || service.isNoSuggestionsEditor) return
        val (current, previous, startsNew) = service.getSentenceContext()
        service.predictionEngine.predictAsync(
            currentWord = current,
            precedingWords = previous,
            endsWithSentencePunctuation = startsNew,
            languagePref = service.languagePreference,
            aggressiveness = service.autocorrectAggressiveness,
            isSensitiveField = service.isSensitiveField
        ) { result ->
            post {
                lastSuggestion = result
                drawSuggestions()
            }
        }
    }

    private fun renderEmoji(host: LinearLayout) {
        panelHeader(host, "EMOJI", "ABC") { setPanel(Panel.KEYS) }
        host.addView(chip(if (emojiQuery.isEmpty()) "Tap to search emojis" else "Search: $emojiQuery", true, {
            textTarget = if (textTarget == TextTarget.EMOJI_SEARCH) TextTarget.NONE else TextTarget.EMOJI_SEARCH
            renderPanel()
        }), LayoutParams(LayoutParams.MATCH_PARENT, dp(34)))
        val cats = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val catRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        (listOf("Recent") + EmojiRepository.categories.keys).forEach { category ->
            catRow.addView(chip(category, emojiCategory == category, { emojiCategory = category; renderPanel() }),
                LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(28)).apply { marginEnd = dp(4) })
        }
        cats.addView(catRow)
        host.addView(cats, LayoutParams(LayoutParams.MATCH_PARENT, dp(32)))
        val matches = if (emojiQuery.isNotBlank()) EmojiRepository.search(emojiQuery)
        else if (emojiCategory == "Recent") recentEmojis.map { char -> EmojiRepository.allEmojis.firstOrNull { it.char == char } ?: com.devforgelabs.ghosttype.engine.EmojiItem(char, "recent") }
        else EmojiRepository.categories[emojiCategory].orEmpty()
        if (matches.isEmpty()) {
            host.addView(label(if (emojiCategory == "Recent") "No recent emojis yet" else "No matching emojis", 12, 0xFF888888.toInt()),
                LayoutParams(LayoutParams.MATCH_PARENT, dp(42)))
        } else {
            val scroll = ScrollView(context)
            val grid = LinearLayout(context).apply { orientation = VERTICAL }
            matches.take(80).chunked(8).forEach { chunk ->
                val line = LinearLayout(context).apply { orientation = HORIZONTAL }
                chunk.forEach { item ->
                    line.addView(keyView(item.char, 21, false, 0xFF1A1A1A.toInt()) {
                        service.commitRawText(item.char)
                        recentEmojis.remove(item.char)
                        recentEmojis.add(0, item.char)
                        if (recentEmojis.size > 32) recentEmojis.removeLast()
                        setPanel(Panel.KEYS)
                    }, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(2) })
                }
                grid.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, dp(38)))
            }
            scroll.addView(grid)
            host.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }
    }

    private fun renderClipboard(host: LinearLayout) {
        panelHeader(host, "BOUNDED CLIPBOARD (${clips.size}/50)", "Close") { setPanel(Panel.KEYS) }
        if (service.isIncognito || service.isSensitiveField) {
            host.addView(label("Clipboard hidden while Incognito or Sensitive Field is active.", 12, 0xFF888888.toInt()),
                LayoutParams(LayoutParams.MATCH_PARENT, dp(60)))
            return
        }
        val controls = LinearLayout(context).apply { orientation = HORIZONTAL }
        controls.addView(chip("Clear all", false, { service.clearClipboardHistory() }))
        host.addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, dp(32)))
        if (clips.isEmpty()) {
            host.addView(label("No saved clips yet", 12, 0xFF888888.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, dp(50)))
            return
        }
        val scroll = ScrollView(context)
        val list = LinearLayout(context).apply { orientation = VERTICAL }
        clips.forEach { clip ->
            val line = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6), dp(3), dp(4), dp(3)) }
            line.background = rounded(0xFF1A1A1A.toInt(), dp(6))
            line.addView(label(clip.content, 11, Color.WHITE), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            line.addView(chip("Paste", false, { service.commitRawText(clip.content); setPanel(Panel.KEYS) }))
            line.addView(chip(if (clip.isPinned) "★" else "☆", false, {
                uiScope.launch { service.database.clipDao().togglePin(clip.id) }
            }))
            list.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(4) })
        }
        scroll.addView(list)
        host.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun renderTranslate(host: LinearLayout) {
        panelHeader(host, "TRANSLATE", "Close") { setPanel(Panel.KEYS) }
        val languages = HybridTranslatorEngine.supportedLanguages
        val langRow = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        langRow.addView(chip(languages[sourceIndex].name.take(14), false, { sourceIndex = (sourceIndex + 1) % languages.size; renderPanel() }),
            LinearLayout.LayoutParams(0, dp(32), 1f))
        langRow.addView(chip("⇄", true, { val t = sourceIndex; sourceIndex = targetIndex; targetIndex = t; renderPanel() }))
        langRow.addView(chip(languages[targetIndex].name.take(14), false, { targetIndex = (targetIndex + 1) % languages.size; renderPanel() }),
            LinearLayout.LayoutParams(0, dp(32), 1f))
        host.addView(langRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(35)))
        host.addView(chip(if (textTarget == TextTarget.TRANSLATE) "Input: $translateText  (tap to finish)" else translateText.ifBlank { "Tap here, then type with GhostType keys" }, textTarget == TextTarget.TRANSLATE, {
            textTarget = if (textTarget == TextTarget.TRANSLATE) TextTarget.NONE else TextTarget.TRANSLATE
            renderPanel()
        }), LayoutParams(LayoutParams.MATCH_PARENT, dp(36)))
        host.addView(label("$translateStatus  •  ${translateOutput.ifBlank { "Translation output" }}", 12, 0xFFD9D9D9.toInt()),
            LayoutParams(LayoutParams.MATCH_PARENT, dp(42)))
        val actions = LinearLayout(context).apply { orientation = HORIZONTAL }
        actions.addView(chip("Translate", true, { translate() }), LinearLayout.LayoutParams(0, dp(34), 1f))
        actions.addView(chip("Paste", false, {
            if (translateOutput.isNotBlank()) service.commitRawText(translateOutput)
            setPanel(Panel.KEYS)
        }), LinearLayout.LayoutParams(0, dp(34), 1f))
        host.addView(actions, LayoutParams(LayoutParams.MATCH_PARENT, dp(36)))
    }

    private fun translate() {
        uiScope.launch {
            val result = HybridTranslatorEngine.translate(
                text = translateText,
                sourceCode = HybridTranslatorEngine.supportedLanguages[sourceIndex].code,
                targetCode = HybridTranslatorEngine.supportedLanguages[targetIndex].code,
                useOnlineNetwork = service.onlineFetchAndTranslateEnabled && !service.isIncognito && !service.isSensitiveField
            )
            translateOutput = result.translatedText
            translateStatus = result.statusLabel
            renderPanel()
        }
    }

    private fun renderSettings(host: LinearLayout) {
        panelHeader(host, "GHOSTTYPE ENGINE SETTINGS", "Done") { setPanel(Panel.KEYS) }
        val scroll = ScrollView(context)
        val settings = LinearLayout(context).apply { orientation = VERTICAL; setPadding(dp(4), 0, dp(4), dp(5)) }
        settings.addView(label("TYPING & SUGGESTIONS", 10, 0xFFA6A6A6.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, dp(24)))
        settings.addView(chip("Predictive Suggestions: ${if (suggestionsEnabled) "On" else "Off"}", suggestionsEnabled, {
            suggestionsEnabled = !suggestionsEnabled; renderPanel(); requestSuggestions()
        }), LayoutParams(LayoutParams.MATCH_PARENT, dp(32)))
        val levels = LinearLayout(context).apply { orientation = HORIZONTAL }
        AutocorrectAggressiveness.entries.forEach { level ->
            levels.addView(chip(level.label, service.autocorrectAggressiveness == level, {
                service.autocorrectAggressiveness = level; renderPanel()
            }), LinearLayout.LayoutParams(0, dp(32), 1f).apply { marginEnd = dp(2) })
        }
        settings.addView(levels, LayoutParams(LayoutParams.MATCH_PARENT, dp(35)))
        settings.addView(label("APPEARANCE & MOUSEPAD", 10, 0xFFA6A6A6.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, dp(24)))
        settings.addView(chip("Adaptive brightness: ${if (service.adaptiveBrightnessEnabled) "On" else "Off"}", service.adaptiveBrightnessEnabled, {
            service.adaptiveBrightnessEnabled = !service.adaptiveBrightnessEnabled; refreshFromService(); renderPanel()
        }), LayoutParams(LayoutParams.MATCH_PARENT, dp(32)))
        settings.addView(chip("VR Mousepad: ${if (mousepadEnabled) "On" else "Off"}", mousepadEnabled, {
            mousepadEnabled = !mousepadEnabled; renderPanel()
        }), LayoutParams(LayoutParams.MATCH_PARENT, dp(32)))
        settings.addView(chip("Language: ${service.languagePreference.label}", false, {
            service.languagePreference = when (service.languagePreference) {
                LanguagePreference.MIXED -> LanguagePreference.ENGLISH_ONLY
                LanguagePreference.ENGLISH_ONLY -> LanguagePreference.HINGLISH_PRIORITY
                LanguagePreference.HINGLISH_PRIORITY -> LanguagePreference.MIXED
            }
            renderPanel()
        }), LayoutParams(LayoutParams.MATCH_PARENT, dp(32)))
        settings.addView(label("OFFLINE LEXICON & ON-DEMAND PACKS", 10, 0xFFA6A6A6.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, dp(24)))
        settings.addView(label(fetchStatus, 10, 0xFF888888.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, dp(26)))
        OnlineDatabaseFetcher.availablePacks.forEach { pack ->
            settings.addView(chip("Fetch ${pack.id.uppercase()}", false, {
                fetchStatus = "Fetching ${pack.title}…"; renderPanel()
                uiScope.launch {
                    fetchStatus = try {
                        val count = OnlineDatabaseFetcher.fetchAndCachePack(pack, service.predictionEngine, service.database.lexiconDao()) { msg -> post { fetchStatus = msg } }
                        "Installed $count words"
                    } catch (e: Exception) { "Fetch failed: ${e.message ?: "offline"}" }
                    renderPanel()
                }
            }), LayoutParams(LayoutParams.MATCH_PARENT, dp(32)))
        }
        settings.addView(label("PRIVACY & LEARNED DATA", 10, 0xFFA6A6A6.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, dp(24)))
        val clear = LinearLayout(context).apply { orientation = HORIZONTAL }
        clear.addView(chip("Clear Learned", false, { service.clearLearnedVocabulary(); requestSuggestions() }), LinearLayout.LayoutParams(0, dp(32), 1f))
        clear.addView(chip("Clear Rejected", false, { service.clearRejectedWords(); requestSuggestions() }), LinearLayout.LayoutParams(0, dp(32), 1f))
        settings.addView(clear, LayoutParams(LayoutParams.MATCH_PARENT, dp(35)))
        scroll.addView(settings)
        host.addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun renderPad(host: LinearLayout) {
        panelHeader(host, "CURSOR PAD", "Close") { setPanel(Panel.KEYS) }
        host.addView(label("Drag controls or tap arrows to move the cursor", 11, 0xFF999999.toInt()), LayoutParams(LayoutParams.MATCH_PARENT, dp(28)))
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
        row.addView(chip("◀ Word", false, { if (wordGlide) service.moveCursorByWords(-1) else service.moveCursorByChars(-1) }))
        row.addView(chip(if (wordGlide) "Word mode" else "Character mode", true, { wordGlide = !wordGlide; renderPanel() }))
        row.addView(chip("Word ▶", false, { if (wordGlide) service.moveCursorByWords(1) else service.moveCursorByChars(1) }))
        host.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))
        val row2 = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER }
        row2.addView(chip("←", false, { service.moveCursorByChars(-1) }))
        row2.addView(chip("→", false, { service.moveCursorByChars(1) }))
        row2.addView(chip("Delete word", false, { service.deleteWholeWord() }))
        host.addView(row2, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)))
    }

    private fun panelHeader(host: LinearLayout, title: String, action: String, onAction: () -> Unit) {
        val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(label(title, 11, 0xFFD9D9D9.toInt(), true), LayoutParams(0, dp(30), 1f))
        row.addView(chip(action, false, onAction))
        host.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, dp(32)))
    }

    private fun handleSpace() {
        if (textTarget != TextTarget.NONE) {
            routeText(" ")
            return
        }
        service.triggerHaptic()
        val (current, previous, _) = service.getSentenceContext()
        val macro = service.predictionEngine.expandMacro(current)
        if (macro != null) {
            service.commitWordFromSuggestion(macro, appendSpace = false)
        } else if (current.isNotEmpty()) {
            val corrected = if (service.isCodeOrAddressField) current else service.predictionEngine.autoCorrectWord(
                current, previous, service.autocorrectAggressiveness, service.isSensitiveField
            )
            service.commitWordFromSuggestion(corrected, appendSpace = true, wasAutoCorrection = corrected != current, originalTyped = current)
        } else service.commitRawText(" ")
        requestSuggestions()
    }

    private fun handleDelete() {
        when (textTarget) {
            TextTarget.EMOJI_SEARCH -> if (emojiQuery.isNotEmpty()) emojiQuery = emojiQuery.dropLast(1)
            TextTarget.TRANSLATE -> if (translateText.isNotEmpty()) translateText = translateText.dropLast(1)
            TextTarget.NONE -> service.deleteChar()
        }
        if (textTarget != TextTarget.NONE) renderPanel() else requestSuggestions()
    }

    private fun sendText(value: String) {
        if (textTarget == TextTarget.NONE) service.typeCharacter(value) else routeText(value)
    }

    private fun routeText(value: String) {
        when (textTarget) {
            TextTarget.EMOJI_SEARCH -> emojiQuery += value
            TextTarget.TRANSLATE -> translateText += value
            TextTarget.NONE -> Unit
        }
        renderPanel()
    }

    private fun keyView(
        text: String,
        textSize: Int,
        whiteText: Boolean,
        color: Int = 0xFF3A3A3A.toInt(),
        action: () -> Unit
    ): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSize.toFloat())
        gravity = Gravity.CENTER
        setTextColor(if (whiteText) Color.WHITE else if (color == 0xFFD9D9D9.toInt() || color == 0xFFA6A6A6.toInt()) Color.BLACK else Color.WHITE)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = rounded(color, dp(7))
        isClickable = true
        isFocusable = false
        setOnClickListener { action() }
    }

    private fun chip(text: String, selected: Boolean, action: () -> Unit, longClick: (() -> Unit)? = null): TextView =
        TextView(context).apply {
            this.text = text
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(if (selected) Color.BLACK else 0xFFD0D0D0.toInt())
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = rounded(if (selected) 0xFFD9D9D9.toInt() else 0xFF1A1A1A.toInt(), dp(7))
            setOnClickListener { service.triggerHaptic(); action() }
            longClick?.let { setOnLongClickListener { it(); true } }
        }

    private fun label(text: String, size: Int, color: Int, bold: Boolean = false): TextView = TextView(context).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(color)
        gravity = Gravity.CENTER_VERTICAL
        if (bold) typeface = Typeface.DEFAULT_BOLD
        maxLines = 2
        setPadding(dp(5), 0, dp(5), 0)
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

}
