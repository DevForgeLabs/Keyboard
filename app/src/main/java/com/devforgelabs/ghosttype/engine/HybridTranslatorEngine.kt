package com.devforgelabs.ghosttype.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder

data class PhraseLanguage(
    val code: String,
    val name: String,
    val supportsOfflineDictionary: Boolean
)

enum class TranslationStatus {
    EMPTY_INPUT,
    SAME_LANGUAGE,
    SUCCESS_ONLINE,
    SUCCESS_OFFLINE_LIMITED,
    UNSUPPORTED_OFFLINE,
    NETWORK_ERROR
}

data class TranslationResult(
    val translatedText: String,
    val status: TranslationStatus,
    val statusLabel: String
)

/**
 * Honest Translation Engine for GhostType v7.1:
 * - Does NOT include an embedded Qwen/Ollama LLM runtime.
 * - Offline capability is explicitly limited to an English <-> Hindi word/phrase dictionary.
 * - Other language pairs require explicit user-enabled online network access inside the Translate panel.
 * - Never returns unchanged source text disguised as a valid translation when offline or unsupported.
 * - Never transmits normal keyboard typing; only translates text explicitly entered into the Translate box.
 */
object HybridTranslatorEngine {

    val supportedLanguages = listOf(
        PhraseLanguage("en", "English", supportsOfflineDictionary = true),
        PhraseLanguage("hi", "Hindi (हिन्दी) [Offline+Online]", supportsOfflineDictionary = true),
        PhraseLanguage("es", "Spanish [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("fr", "French [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("de", "German [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("ja", "Japanese [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("ko", "Korean [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("ar", "Arabic [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("ru", "Russian [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("pt", "Portuguese [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("it", "Italian [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("bn", "Bengali [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("ta", "Tamil [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("te", "Telugu [Online Only]", supportsOfflineDictionary = false),
        PhraseLanguage("mr", "Marathi [Online Only]", supportsOfflineDictionary = false)
    )

    private val offlineEnToHiPhrases = linkedMapOf(
        "how are you" to "आप कैसे हैं",
        "what are you doing" to "आप क्या कर रहे हैं",
        "thank you so much" to "आपका बहुत बहुत धन्यवाद",
        "thank you" to "धन्यवाद",
        "good morning" to "सुप्रभात",
        "good night" to "शुभ रात्रि",
        "see you tomorrow" to "कल मिलते हैं",
        "i am fine" to "मैं ठीक हूँ",
        "please help me" to "कृपया मेरी मदद करें",
        "no problem" to "कोई बात नहीं"
    )

    private val offlineEnToHiWords = mapOf(
        "hello" to "नमस्ते", "hi" to "नमस्ते", "bye" to "अलविदा",
        "yes" to "हाँ", "no" to "नहीं", "please" to "कृपया", "sorry" to "माफ़ कीजिए",
        "thank" to "धन्यवाद", "you" to "आप", "how" to "कैसे", "are" to "हैं",
        "i" to "मैं", "we" to "हम", "my" to "मेरा", "your" to "आपका",
        "what" to "क्या", "where" to "कहाँ", "when" to "कब", "why" to "क्यों",
        "good" to "अच्छा", "morning" to "सुप्रभात", "night" to "शुभ रात्रि",
        "friend" to "दोस्त", "home" to "घर", "water" to "पानी", "food" to "खाना",
        "work" to "काम", "today" to "आज", "tomorrow" to "कल", "now" to "अभी", "help" to "मदद"
    )

    private val offlineHiToEnPhrases = offlineEnToHiPhrases.entries.associate { (k, v) -> v to k }
    private val offlineHiToEnWords = offlineEnToHiWords.entries.associate { (k, v) -> v to k }

    suspend fun translate(
        text: String,
        sourceCode: String,
        targetCode: String,
        useOnlineNetwork: Boolean,
        endpointBaseUrl: String = "https://translate.googleapis.com/translate_a/single"
    ): TranslationResult = withContext(Dispatchers.IO) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            return@withContext TranslationResult("", TranslationStatus.EMPTY_INPUT, "Enter text to translate")
        }
        if (sourceCode == targetCode) {
            return@withContext TranslationResult(trimmed, TranslationStatus.SAME_LANGUAGE, "Source and target language are identical")
        }

        val isOfflineSupportedPair = (sourceCode == "en" && targetCode == "hi") || (sourceCode == "hi" && targetCode == "en")

        if (useOnlineNetwork) {
            try {
                val encoded = URLEncoder.encode(trimmed, "UTF-8")
                val url = URL("$endpointBaseUrl?client=gtx&sl=$sourceCode&tl=$targetCode&dt=t&q=$encoded")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "GhostType-IME/7.1")
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                val code = conn.responseCode
                if (code == 200) {
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
                    val outer = JSONArray(body).getJSONArray(0)
                    val sb = StringBuilder()
                    for (i in 0 until outer.length()) {
                        sb.append(outer.getJSONArray(i).getString(0))
                    }
                    val result = sb.toString().trim()
                    if (result.isNotEmpty()) {
                        return@withContext TranslationResult(
                            translatedText = result,
                            status = TranslationStatus.SUCCESS_ONLINE,
                            statusLabel = "Online Translation ($sourceCode → $targetCode)"
                        )
                    }
                }
                if (!isOfflineSupportedPair) {
                    return@withContext TranslationResult(
                        translatedText = "",
                        status = TranslationStatus.NETWORK_ERROR,
                        statusLabel = "Online translation failed (HTTP $code); offline unavailable for $sourceCode → $targetCode"
                    )
                }
            } catch (_: SocketTimeoutException) {
                if (!isOfflineSupportedPair) {
                    return@withContext TranslationResult(
                        translatedText = "",
                        status = TranslationStatus.NETWORK_ERROR,
                        statusLabel = "Network timeout; offline unavailable for $sourceCode → $targetCode"
                    )
                }
            } catch (_: Exception) {
                if (!isOfflineSupportedPair) {
                    return@withContext TranslationResult(
                        translatedText = "",
                        status = TranslationStatus.NETWORK_ERROR,
                        statusLabel = "Offline/network error; offline unavailable for $sourceCode → $targetCode"
                    )
                }
            }
        }

        if (!isOfflineSupportedPair) {
            return@withContext TranslationResult(
                translatedText = "",
                status = TranslationStatus.UNSUPPORTED_OFFLINE,
                statusLabel = "Offline unavailable for $sourceCode → $targetCode (enable Online Fetch & Translate in Settings)"
            )
        }

        val offlineMatch = lookupOfflineEnHi(trimmed, sourceCode, targetCode)
        return@withContext if (offlineMatch != null) {
            TranslationResult(
                translatedText = offlineMatch,
                status = TranslationStatus.SUCCESS_OFFLINE_LIMITED,
                statusLabel = "Offline EN ↔ HI Word/Phrase Helper (limited dictionary)"
            )
        } else {
            TranslationResult(
                translatedText = "",
                status = TranslationStatus.UNSUPPORTED_OFFLINE,
                statusLabel = "No offline dictionary entry for this phrase (enable Online Translate for full sentences)"
            )
        }
    }

    fun lookupOfflineEnHi(trimmed: String, sourceCode: String, targetCode: String): String? {
        val lower = trimmed.lowercase().trimEnd('.', '!', '?')
        if (sourceCode == "en" && targetCode == "hi") {
            offlineEnToHiPhrases[lower]?.let { return it }
            val tokens = lower.split(Regex("\\s+"))
            var matchedAny = false
            val mapped = tokens.map { tok ->
                val clean = tok.trim(',', '.', '!', '?')
                val hit = offlineEnToHiWords[clean]
                if (hit != null) {
                    matchedAny = true
                    hit
                } else tok
            }
            return if (matchedAny) mapped.joinToString(" ") else null
        }
        if (sourceCode == "hi" && targetCode == "en") {
            offlineHiToEnPhrases[trimmed]?.let { return it.replaceFirstChar { c -> c.uppercase() } }
            val tokens = trimmed.split(Regex("\\s+"))
            var matchedAny = false
            val mapped = tokens.map { tok ->
                val clean = tok.trim(',', '.', '!', '?')
                val hit = offlineHiToEnWords[clean]
                if (hit != null) {
                    matchedAny = true
                    hit
                } else tok
            }
            return if (matchedAny) mapped.joinToString(" ").replaceFirstChar { it.uppercase() } else null
        }
        return null
    }
}
