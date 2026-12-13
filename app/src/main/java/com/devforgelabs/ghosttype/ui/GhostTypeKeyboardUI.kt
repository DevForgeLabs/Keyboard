package com.devforgelabs.ghosttype.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.automirrored.filled.KeyboardReturn
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.devforgelabs.ghosttype.engine.*
import com.devforgelabs.ghosttype.ime.GhostTypeService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class ActivePanel { KEYS, EMOJI, CLIPBOARD, TRANSLATE, SETTINGS }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GhostTypeKeyboardUI(service: GhostTypeService) {
    val scope = rememberCoroutineScope()
    val clips by service.database.clipDao().observeAll().collectAsState(initial = emptyList())
    val engineReadiness by service.predictionEngine.readiness.collectAsState()

    var activePanel by remember { mutableStateOf(ActivePanel.KEYS) }
    var shiftState by remember { mutableIntStateOf(0) } // 0=lower, 1=shift, 2=capsLock
    var lastShiftTap by remember { mutableLongStateOf(0L) }
    var symbolPage by remember { mutableIntStateOf(0) } // 0=ABC, 1=?123, 2==\<

    var suggestionsEnabled by remember { mutableStateOf(true) }
    var vrPadEnabled by remember { mutableStateOf(false) }
    var vrPadWordMode by remember { mutableStateOf(true) }
    var vrPadSensitivity by remember { mutableFloatStateOf(1.0f) }
    var devRowEnabled by remember { mutableStateOf(false) }

    // Live engine-generated suggestions (never static demonstration arrays)
    var suggestionResult by remember {
        mutableStateOf(SuggestionResult(typedLiteral = "", candidates = emptyList(), isComposingWord = false))
    }
    var longPressedWord by remember { mutableStateOf<String?>(null) }
    var undoBannerText by remember { mutableStateOf<String?>(null) }

    var translateInput by remember { mutableStateOf("") }
    var translateOutput by remember { mutableStateOf("") }
    var translateModeLabel by remember { mutableStateOf("Ready") }
    var sourceIndex by remember { mutableIntStateOf(0) }
    var targetIndex by remember { mutableIntStateOf(1) }
    val languages = HybridTranslatorEngine.supportedLanguages

    var packFetchStatus by remember { mutableStateOf("Offline Lexicon: ${service.predictionEngine.getIndexedWordCount()} words") }

    var selectedEmojiCategory by remember { mutableStateOf("Smileys") }
    var emojiSearchQuery by remember { mutableStateOf("") }
    val recentEmojis = remember { mutableStateListOf<String>() }

    fun refreshSuggestionsAsync() {
        if (!suggestionsEnabled) {
            suggestionResult = SuggestionResult("", emptyList(), isComposingWord = false)
            return
        }
        if (service.isNoSuggestionsEditor) {
            suggestionResult = SuggestionResult("", emptyList(), isComposingWord = false)
            return
        }
        val (cur, prevWords, endsSentence) = service.getSentenceContext()
        service.predictionEngine.predictAsync(
            currentWord = cur,
            precedingWords = prevWords,
            endsWithSentencePunctuation = endsSentence,
            languagePref = service.languagePreference,
            aggressiveness = service.autocorrectAggressiveness,
            isSensitiveField = service.isSensitiveField
        ) { result ->
            suggestionResult = result
        }
    }

    LaunchedEffect(engineReadiness) {
        packFetchStatus = "Offline Lexicon (${engineReadiness.name}): ${service.predictionEngine.getIndexedWordCount()} words"
        refreshSuggestionsAsync()
    }

    LaunchedEffect(translateInput, sourceIndex, targetIndex, service.onlineFetchAndTranslateEnabled, service.isIncognito, service.isSensitiveField) {
        if (translateInput.isBlank()) {
            translateOutput = ""
            translateModeLabel = "Enter text to translate"
            return@LaunchedEffect
        }
        val allowOnline = service.onlineFetchAndTranslateEnabled && !service.isIncognito && !service.isSensitiveField
        val res = HybridTranslatorEngine.translate(
            text = translateInput,
            sourceCode = languages[sourceIndex].code,
            targetCode = languages[targetIndex].code,
            useOnlineNetwork = allowOnline
        )
        translateOutput = res.translatedText
        translateModeLabel = res.statusLabel
    }

    val brightnessAlpha = if (service.adaptiveBrightnessEnabled) service.ambientBrightnessFactor else 1.0f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.Black)
            .alpha(brightnessAlpha)
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        undoBannerText?.let { banner ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp)
                    .background(Color(0xFF1F1F1F), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(banner, color = Color(0xFFD9D9D9), fontSize = 11.sp)
                Text("Dismiss", color = Color.Gray, fontSize = 11.sp, modifier = Modifier.clickable { undoBannerText = null })
            }
        }

        longPressedWord?.let { target ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp)
                    .background(Color(0xFF1A1A1A), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Word: \"$target\"", color = Color.White, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!service.isIncognito && !service.isSensitiveField) {
                        Text(
                            "★ Save Memory",
                            color = Color(0xFFD9D9D9),
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            modifier = Modifier.clickable {
                                service.predictionEngine.saveToPinnedMemory(target, service.isIncognito, service.isSensitiveField)
                                longPressedWord = null
                                refreshSuggestionsAsync()
                            }
                        )
                    }
                    Text(
                        "Remove",
                        color = Color(0xFFFF6B6B),
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable {
                            service.predictionEngine.blockSuggestion(target, service.isIncognito, service.isSensitiveField)
                            longPressedWord = null
                            refreshSuggestionsAsync()
                        }
                    )
                }
            }
        }

        // ROW 1: Labelled Tool Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val navItems = listOf(
                Triple("⚙ Settings", activePanel == ActivePanel.SETTINGS) {
                    activePanel = if (activePanel == ActivePanel.SETTINGS) ActivePanel.KEYS else ActivePanel.SETTINGS
                },
                Triple("📋 Clip (${if (service.isIncognito || service.isSensitiveField) "Locked" else clips.size})", activePanel == ActivePanel.CLIPBOARD) {
                    activePanel = if (activePanel == ActivePanel.CLIPBOARD) ActivePanel.KEYS else ActivePanel.CLIPBOARD
                },
                Triple("文A Translate", activePanel == ActivePanel.TRANSLATE) {
                    activePanel = if (activePanel == ActivePanel.TRANSLATE) ActivePanel.KEYS else ActivePanel.TRANSLATE
                },
                Triple("🖱️ Pad", vrPadEnabled) { vrPadEnabled = !vrPadEnabled },
                Triple("</> Dev", devRowEnabled) { devRowEnabled = !devRowEnabled; activePanel = ActivePanel.KEYS },
                Triple(if (service.isIncognito) "👻 Incognito ON" else "👻 Incognito", service.isIncognito) {
                    service.isIncognito = !service.isIncognito
                }
            )
            navItems.forEach { (label, isActive, onClick) ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(if (isActive) Color(0xFFD9D9D9) else Color(0xFF1A1A1A))
                        .clickable {
                            service.triggerHaptic()
                            onClick()
                        }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Text(
                        label,
                        color = if (isActive) Color.Black else Color(0xFFD0D0D0),
                        fontSize = 11.sp,
                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }

        // ROW 2: Real Engine Suggestion Strip (only displays genuine ranked candidates—never forces empty filler)
        if (activePanel == ActivePanel.KEYS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .padding(bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (service.isSensitiveField) {
                    Text(
                        "Sensitive field — learning, clipboard & suggestions paused",
                        color = Color(0xFF888888),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                } else if (suggestionsEnabled && suggestionResult.candidates.isNotEmpty()) {
                    // Build pill slots: if composing, show literal on left + up to 2 top ranked candidates;
                    // if next-word prediction, show up to 3 ranked candidates (#1 center highlighted).
                    val displaySlots: List<Pair<String, Boolean>> = if (suggestionResult.isComposingWord) {
                        buildList {
                            add(suggestionResult.typedLiteral to false)
                            suggestionResult.candidates.take(2).forEachIndexed { idx, cand ->
                                add(cand.word to (idx == 0))
                            }
                        }
                    } else {
                        val cands = suggestionResult.candidates.take(3)
                        when (cands.size) {
                            1 -> listOf(cands[0].word to true)
                            2 -> listOf(cands[1].word to false, cands[0].word to true)
                            else -> listOf(cands[1].word to false, cands[0].word to true, cands[2].word to false)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        displaySlots.forEach { (word, isPrimary) ->
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(30.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isPrimary) Color(0xFF262626) else Color(0xFF121212))
                                    .combinedClickable(
                                        onClick = {
                                            service.triggerHaptic()
                                            service.commitWordFromSuggestion(word, appendSpace = true)
                                            undoBannerText = null
                                            refreshSuggestionsAsync()
                                        },
                                        onLongClick = {
                                            service.triggerHaptic()
                                            longPressedWord = word
                                        }
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = word,
                                    color = if (isPrimary) Color.White else Color(0xFFB0B0B0),
                                    fontWeight = if (isPrimary) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 13.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        if (devRowEnabled && activePanel == ActivePanel.KEYS) {
            val devTokens = listOf("{", "}", "(", ")", "[", "]", ";", "=>", "->", "</>", "Tab")
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                devTokens.forEach { tok ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                            .background(Color(0xFF1F1F1F), RoundedCornerShape(5.dp))
                            .clickable {
                                service.triggerHaptic()
                                service.commitRawText(if (tok == "Tab") "    " else tok)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(tok, color = Color(0xFFD9D9D9), fontSize = 10.5.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }

        when (activePanel) {
            ActivePanel.CLIPBOARD -> {
                Column(modifier = Modifier.fillMaxWidth().height(230.dp).background(Color(0xFF0E0E0E), RoundedCornerShape(8.dp)).padding(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("BOUNDED CLIPBOARD (${clips.size}/50)", color = Color.Gray, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Clear All", color = Color(0xFFFF6B6B), fontSize = 11.sp, modifier = Modifier.clickable { service.clearClipboardHistory() })
                            Text("Close", color = Color.White, fontSize = 11.sp, modifier = Modifier.clickable { activePanel = ActivePanel.KEYS })
                        }
                    }
                    if (service.isIncognito || service.isSensitiveField) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Clipboard hidden while Incognito or Sensitive Field is active.", color = Color.Gray, fontSize = 12.sp)
                        }
                    } else if (clips.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("No saved clips yet.", color = Color.Gray, fontSize = 12.sp)
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            items(clips, key = { it.id }) { clip ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().background(Color(0xFF1A1A1A), RoundedCornerShape(6.dp)).padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        clip.content,
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontFamily = if (clip.isCode) FontFamily.Monospace else FontFamily.Default,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).clickable {
                                            service.commitRawText(clip.content)
                                            activePanel = ActivePanel.KEYS
                                        }
                                    )
                                    TextButton(onClick = {
                                        service.commitRawText(clip.content)
                                        activePanel = ActivePanel.KEYS
                                    }) {
                                        Text("Paste", color = Color(0xFFD9D9D9), fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            ActivePanel.TRANSLATE -> {
                Column(modifier = Modifier.fillMaxWidth().background(Color(0xFF121212), RoundedCornerShape(8.dp)).padding(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                languages[sourceIndex].name,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .background(Color(0xFF242424), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .clickable { sourceIndex = (sourceIndex + 1) % languages.size }
                            )
                            Text("⇄", color = Color(0xFFD9D9D9), fontSize = 14.sp, modifier = Modifier.clickable {
                                val tmp = sourceIndex; sourceIndex = targetIndex; targetIndex = tmp
                            })
                            Text(
                                languages[targetIndex].name,
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .background(Color(0xFF242424), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .clickable { targetIndex = (targetIndex + 1) % languages.size }
                            )
                        }
                        Text("Close", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.clickable { activePanel = ActivePanel.KEYS })
                    }
                    Text("Mode: $translateModeLabel", color = Color.Gray, fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
                    OutlinedTextField(
                        value = translateInput,
                        onValueChange = { translateInput = it },
                        placeholder = { Text("Enter text to translate...", fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        singleLine = true
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().background(Color(0xFF1E1E1E), RoundedCornerShape(6.dp)).padding(8.dp)) {
                        Text(translateOutput.ifEmpty { "Translation output..." }, color = Color.White, fontSize = 14.sp, modifier = Modifier.weight(1f))
                        Button(
                            onClick = {
                                if (translateOutput.isNotBlank()) {
                                    service.commitRawText(translateOutput)
                                    translateInput = ""
                                    activePanel = ActivePanel.KEYS
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD9D9D9))
                        ) {
                            Text("Paste", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }
            }

            ActivePanel.EMOJI -> {
                val categoryNames = listOf("Recent") + EmojiRepository.categories.keys.toList()
                val displayedEmojis = remember(selectedEmojiCategory, emojiSearchQuery, recentEmojis.size) {
                    if (emojiSearchQuery.isNotBlank()) EmojiRepository.search(emojiSearchQuery).map { it.char }
                    else if (selectedEmojiCategory == "Recent") recentEmojis.toList()
                    else EmojiRepository.categories[selectedEmojiCategory]?.map { it.char } ?: emptyList()
                }

                Column(modifier = Modifier.fillMaxWidth().height(250.dp).background(Color(0xFF0D0D0D), RoundedCornerShape(8.dp)).padding(6.dp)) {
                    OutlinedTextField(
                        value = emojiSearchQuery,
                        onValueChange = { emojiSearchQuery = it },
                        placeholder = { Text("Search ${EmojiRepository.allEmojis.size} emojis...", fontSize = 11.sp) },
                        singleLine = true,
                        trailingIcon = {
                            if (emojiSearchQuery.isNotEmpty()) {
                                Text("✕", color = Color.White, modifier = Modifier.clickable { emojiSearchQuery = "" }.padding(8.dp))
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        categoryNames.forEach { cat ->
                            val active = selectedEmojiCategory == cat && emojiSearchQuery.isBlank()
                            Text(
                                cat,
                                color = if (active) Color.Black else Color(0xFFB0B0B0),
                                fontSize = 11.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier
                                    .background(if (active) Color(0xFFD9D9D9) else Color(0xFF1E1E1E), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                                    .clickable { emojiSearchQuery = ""; selectedEmojiCategory = cat }
                            )
                        }
                    }
                    if (displayedEmojis.isEmpty()) {
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Text(
                                if (selectedEmojiCategory == "Recent" && emojiSearchQuery.isBlank()) "No recent emojis yet." else "No matching emojis.",
                                color = Color.Gray,
                                fontSize = 12.sp
                            )
                        }
                    } else {
                        LazyVerticalGrid(columns = GridCells.Fixed(8), modifier = Modifier.weight(1f)) {
                            items(displayedEmojis) { em ->
                                Box(
                                    modifier = Modifier.height(38.dp).clickable {
                                        service.triggerHaptic()
                                        service.commitRawText(em)
                                        if (!service.isIncognito && !service.isSensitiveField) {
                                            recentEmojis.remove(em)
                                            recentEmojis.add(0, em)
                                            if (recentEmojis.size > 32) recentEmojis.removeLast()
                                        }
                                    },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(em, fontSize = 21.sp)
                                }
                            }
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { activePanel = ActivePanel.KEYS }) { Text("ABC", color = Color.White, fontWeight = FontWeight.Bold) }
                        Text("${displayedEmojis.size} emojis", color = Color.Gray, fontSize = 10.sp)
                        IconButton(onClick = { service.deleteChar() }) { Icon(Icons.AutoMirrored.Filled.Backspace, "Delete", tint = Color.White) }
                    }
                }
            }

            ActivePanel.SETTINGS -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp)
                        .background(Color(0xFF111111), RoundedCornerShape(8.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("GHOSTTYPE ENGINE SETTINGS", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("Done", color = Color(0xFFD9D9D9), fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.clickable { activePanel = ActivePanel.KEYS })
                    }

                    Text("A. TYPING & SUGGESTIONS", color = Color(0xFFA6A6A6), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Predictive Suggestions", color = Color.White, fontSize = 12.sp)
                        Switch(checked = suggestionsEnabled, onCheckedChange = {
                            suggestionsEnabled = it
                            refreshSuggestionsAsync()
                        })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Autocorrect", color = Color.White, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            AutocorrectAggressiveness.entries.forEach { level ->
                                val selected = service.autocorrectAggressiveness == level
                                Text(
                                    level.label,
                                    color = if (selected) Color.Black else Color.Gray,
                                    fontSize = 10.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                    modifier = Modifier
                                        .background(if (selected) Color(0xFFD9D9D9) else Color(0xFF1F1F1F), RoundedCornerShape(5.dp))
                                        .padding(horizontal = 6.dp, vertical = 3.dp)
                                        .clickable { service.autocorrectAggressiveness = level }
                                )
                            }
                        }
                    }

                    Text("B. APPEARANCE & MOUSEPAD", color = Color(0xFFA6A6A6), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("Adaptive Brightness Sync", color = Color.White, fontSize = 12.sp)
                        Switch(checked = service.adaptiveBrightnessEnabled, onCheckedChange = { service.adaptiveBrightnessEnabled = it })
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("VR Mousepad", color = Color.White, fontSize = 12.sp)
                        Switch(checked = vrPadEnabled, onCheckedChange = { vrPadEnabled = it })
                    }

                    Text("C. OFFLINE LEXICON & ON-DEMAND PACKS", color = Color(0xFFA6A6A6), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    Text(packFetchStatus, color = Color.Gray, fontSize = 10.5.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OnlineDatabaseFetcher.availablePacks.forEach { pack ->
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        try {
                                            OnlineDatabaseFetcher.fetchAndCachePack(pack, service.predictionEngine, service.database.lexiconDao()) { msg ->
                                                packFetchStatus = msg
                                            }
                                        } catch (e: Exception) {
                                            packFetchStatus = "Fetch failed (offline?): ${e.message}"
                                        }
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Fetch ${pack.id.uppercase()}", color = Color(0xFFD9D9D9), fontSize = 10.5.sp)
                            }
                        }
                    }

                    Text("D. PRIVACY & LEARNED DATA", color = Color(0xFFA6A6A6), fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = { service.clearLearnedVocabulary(); refreshSuggestionsAsync() }, modifier = Modifier.weight(1f)) {
                            Text("Clear Learned", color = Color(0xFFFF6B6B), fontSize = 10.sp)
                        }
                        OutlinedButton(onClick = { service.clearRejectedWords(); refreshSuggestionsAsync() }, modifier = Modifier.weight(1f)) {
                            Text("Clear Rejected", color = Color(0xFFFF6B6B), fontSize = 10.sp)
                        }
                    }
                }
            }

            ActivePanel.KEYS -> {
                val rows = when (symbolPage) {
                    0 -> listOf(
                        listOf("q","w","e","r","t","y","u","i","o","p"),
                        listOf("a","s","d","f","g","h","j","k","l"),
                        listOf("z","x","c","v","b","n","m")
                    )
                    1 -> listOf(
                        listOf("1","2","3","4","5","6","7","8","9","0"),
                        listOf("@","#","₹","_","&","-","+","(",")","/"),
                        listOf("*","\"","'",":",";","!","?")
                    )
                    else -> listOf(
                        listOf("~","`","|","•","√","π","÷","×","§","Δ"),
                        listOf("£","¢","€","¥","^","°","=","{","}","\\"),
                        listOf("%","©","®","™","✓","[","]","<",">")
                    )
                }

                val rowColors = listOf(Color(0xFFD9D9D9), Color(0xFFA6A6A6), Color(0xFF666666))
                val rowTextColors = listOf(Color.Black, Color.Black, Color.White)

                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    rows.forEachIndexed { rIdx, keys ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (rIdx == 1 && symbolPage == 0) Spacer(Modifier.width(12.dp))

                            if (rIdx == 2) {
                                Box(
                                    modifier = Modifier
                                        .width(44.dp)
                                        .height(44.dp)
                                        .background(if (symbolPage == 0 && shiftState > 0) Color.White else Color(0xFF4A4A4A), RoundedCornerShape(7.dp))
                                        .clickable {
                                            service.triggerHaptic()
                                            if (symbolPage == 0) {
                                                val now = System.currentTimeMillis()
                                                shiftState = when {
                                                    shiftState == 2 -> 0
                                                    now - lastShiftTap < 350L -> 2
                                                    shiftState == 1 -> 0
                                                    else -> 1
                                                }
                                                lastShiftTap = now
                                            } else {
                                                symbolPage = if (symbolPage == 1) 2 else 1
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    val modLabel = when {
                                        symbolPage == 1 -> "=\\<"
                                        symbolPage == 2 -> "?123"
                                        shiftState == 2 -> "⇪"
                                        else -> "⇧"
                                    }
                                    Text(
                                        modLabel,
                                        color = if (symbolPage == 0 && shiftState > 0) Color.Black else Color.White,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = if (symbolPage == 0) 16.sp else 12.sp
                                    )
                                }
                            }

                            keys.forEach { rawKey ->
                                val label = if (symbolPage == 0 && shiftState > 0) rawKey.uppercase() else rawKey
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .background(rowColors[rIdx], RoundedCornerShape(7.dp))
                                        .clickable {
                                            service.triggerHaptic()
                                            service.typeCharacter(label)
                                            undoBannerText = null
                                            if (symbolPage == 0 && shiftState == 1) shiftState = 0
                                            refreshSuggestionsAsync()
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(label, color = rowTextColors[rIdx], fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                                }
                            }

                            if (rIdx == 2) {
                                var isHoldingDelete by remember { mutableStateOf(false) }
                                var isSwipingDelete by remember { mutableStateOf(false) }

                                LaunchedEffect(isHoldingDelete, isSwipingDelete) {
                                    if (isHoldingDelete && !isSwipingDelete) {
                                        delay(260L)
                                        val holdStart = System.currentTimeMillis()
                                        while (isHoldingDelete && !isSwipingDelete) {
                                            val elapsed = System.currentTimeMillis() - holdStart
                                            service.triggerHaptic()
                                            if (elapsed < 600L) {
                                                service.deleteChar()
                                                refreshSuggestionsAsync()
                                                delay(42L)
                                            } else {
                                                service.deleteWholeWord()
                                                refreshSuggestionsAsync()
                                                delay(115L)
                                            }
                                        }
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .width(44.dp)
                                        .height(44.dp)
                                        .background(if (isSwipingDelete) Color.White else Color(0xFF4A4A4A), RoundedCornerShape(7.dp))
                                        .pointerInput(Unit) {
                                            awaitPointerEventScope {
                                                while (true) {
                                                    val downEvent = awaitPointerEvent()
                                                    val downChange = downEvent.changes.firstOrNull { it.pressed } ?: continue
                                                    val startX = downChange.position.x
                                                    isSwipingDelete = false
                                                    isHoldingDelete = true
                                                    service.triggerHaptic()
                                                    val reverted = service.deleteChar()
                                                    if (reverted) undoBannerText = "Reverted auto-correction"
                                                    refreshSuggestionsAsync()

                                                    while (true) {
                                                        val moveEvent = awaitPointerEvent()
                                                        val active = moveEvent.changes.firstOrNull { it.pressed }
                                                        if (active == null) {
                                                            if (isSwipingDelete) {
                                                                service.commitGestureDelete()
                                                                refreshSuggestionsAsync()
                                                            }
                                                            isHoldingDelete = false
                                                            isSwipingDelete = false
                                                            break
                                                        }
                                                        val dx = active.position.x - startX
                                                        if (dx < -18f) {
                                                            isSwipingDelete = true
                                                            val wordsToSelect = ((-dx - 10f) / 26f).toInt().coerceAtLeast(1)
                                                            service.previewGestureDeleteWords(wordsToSelect)
                                                        } else if (isSwipingDelete) {
                                                            service.previewGestureDeleteWords(0)
                                                        }
                                                    }
                                                }
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.AutoMirrored.Filled.Backspace,
                                        "Delete",
                                        tint = if (isSwipingDelete) Color.Black else Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            if (rIdx == 1 && symbolPage == 0) Spacer(Modifier.width(12.dp))
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.width(46.dp).height(44.dp).background(Color(0xFF3A3A3A), RoundedCornerShape(7.dp))
                                .clickable { symbolPage = if (symbolPage == 0) 1 else 0 },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(if (symbolPage > 0) "ABC" else "?123", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }

                        Box(
                            modifier = Modifier.width(38.dp).height(44.dp).background(Color(0xFF3A3A3A), RoundedCornerShape(7.dp))
                                .clickable { activePanel = ActivePanel.EMOJI },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("☺", color = Color.White, fontSize = 17.sp)
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .background(Color(0xFF424242), RoundedCornerShape(7.dp))
                                .pointerInput(Unit) {
                                    detectHorizontalDragGestures { _, dragAmount ->
                                        if (dragAmount > 14f) service.moveCursorByChars(1)
                                        else if (dragAmount < -14f) service.moveCursorByChars(-1)
                                    }
                                }
                                .clickable {
                                    service.triggerHaptic()
                                    val (cur, prevWords, _) = service.getSentenceContext()
                                    val macro = service.predictionEngine.expandMacro(cur)
                                    if (macro != null) {
                                        service.commitWordFromSuggestion(macro, appendSpace = false)
                                    } else if (cur.isNotEmpty()) {
                                        val corrected = if (service.isCodeOrAddressField) cur else {
                                            service.predictionEngine.autoCorrectWord(
                                                word = cur,
                                                precedingWords = prevWords,
                                                aggressiveness = service.autocorrectAggressiveness,
                                                isSensitiveField = service.isSensitiveField
                                            )
                                        }
                                        val didCorrect = corrected != cur
                                        service.commitWordFromSuggestion(
                                            word = corrected,
                                            appendSpace = true,
                                            wasAutoCorrection = didCorrect,
                                            originalTyped = cur
                                        )
                                        if (didCorrect) {
                                            undoBannerText = "Auto-corrected \"$cur\" → \"$corrected\" (⌫ to undo)"
                                        }
                                    } else {
                                        service.commitRawText(" ")
                                    }
                                    refreshSuggestionsAsync()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "G H O S T M O S T",
                                color = Color(0xFFB5B5B5),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 2.sp
                            )
                        }

                        Box(
                            modifier = Modifier.width(34.dp).height(44.dp).background(Color(0xFF3A3A3A), RoundedCornerShape(7.dp))
                                .clickable {
                                    service.typeCharacter(".")
                                    refreshSuggestionsAsync()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(".", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        }

                        Box(
                            modifier = Modifier.width(48.dp).height(44.dp).background(Color(0xFFD9D9D9), RoundedCornerShape(7.dp))
                                .clickable {
                                    service.triggerHaptic()
                                    service.sendEnter()
                                    refreshSuggestionsAsync()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.AutoMirrored.Filled.KeyboardReturn, "Enter", tint = Color.Black, modifier = Modifier.size(19.dp))
                        }
                    }
                }
            }
        }

        if (vrPadEnabled) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(100.dp)
                    .padding(top = 6.dp)
                    .background(Color(0xFF0A0A0A), RoundedCornerShape(10.dp))
                    .border(1.dp, Color(0xFF2B2B2B), RoundedCornerShape(10.dp))
                    .pointerInput(vrPadWordMode, vrPadSensitivity) {
                        var accumX = 0f
                        detectDragGestures { _, drag ->
                            accumX += drag.x * vrPadSensitivity
                            val step = if (vrPadWordMode) 28f else 12f
                            if (accumX > step) {
                                if (vrPadWordMode) service.moveCursorByWords(1) else service.moveCursorByChars(1)
                                accumX = 0f
                            } else if (accumX < -step) {
                                if (vrPadWordMode) service.moveCursorByWords(-1) else service.moveCursorByChars(-1)
                                accumX = 0f
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Text("愛", color = Color(0xFF2C2C2C), fontSize = 52.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (vrPadWordMode) "Word Glide (${String.format("%.1f", vrPadSensitivity)}x)" else "Char Glide (${String.format("%.1f", vrPadSensitivity)}x)",
                    color = Color(0xFFA6A6A6),
                    fontSize = 10.sp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .background(Color(0xFF1C1C1C), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .clickable { vrPadWordMode = !vrPadWordMode }
                )
            }
        }
    }
}
