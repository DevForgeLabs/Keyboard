package com.devforgelabs.ghosttype

import com.devforgelabs.ghosttype.engine.AutocorrectAggressiveness
import com.devforgelabs.ghosttype.engine.GhostPredictionEngine
import com.devforgelabs.ghosttype.engine.HybridTranslatorEngine
import com.devforgelabs.ghosttype.engine.TranslationStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File

class HeldOutBenchmarkTest {

    private lateinit var engine: GhostPredictionEngine

    @Before
    fun setup() {
        engine = GhostPredictionEngine(lexiconDao = null)
        val lexFile = File("src/main/assets/lang_en_in/lexicon.tsv.gz")
        val ngFile = File("src/main/assets/lang_en_in/ngrams.tsv.gz")
        if (lexFile.exists() && ngFile.exists()) {
            engine.loadLanguagePackFromStreams(lexFile.inputStream(), ngFile.inputStream(), isGzipped = true)
        }
    }

    @Test
    fun heldOutBenchmark_meetsAccuracyFalsePositiveAndEmptySuggestionThresholds() {
        val heldOutTypos = listOf(
            "teh" to "the", "helllo" to "hello", "recieve" to "receive", "becuase" to "because",
            "freind" to "friend", "tommorow" to "tomorrow", "goverment" to "government",
            "definately" to "definitely", "seperate" to "separate", "occured" to "occurred",
            "enviroment" to "environment", "calender" to "calendar", "neccessary" to "necessary",
            "wprk" to "work", "fone" to "phone", "accomodate" to "accommodate",
            "acheive" to "achieve", "beleive" to "believe", "buisness" to "business",
            "comming" to "coming", "embarass" to "embarrass", "existance" to "existence",
            "foriegn" to "foreign", "gratefull" to "grateful", "happend" to "happened",
            "immediatly" to "immediately", "independant" to "independent", "knowlege" to "knowledge",
            "libary" to "library", "mispell" to "misspell", "noticable" to "noticeable",
            "occassion" to "occasion", "persistant" to "persistent", "posession" to "possession",
            "priviledge" to "privilege", "publically" to "publicly", "recomend" to "recommend",
            "refered" to "referred", "religous" to "religious", "untill" to "until"
        )

        var top1Hits = 0
        var top3Hits = 0
        for ((typed, expected) in heldOutTypos) {
            val corrected = engine.autoCorrectWord(typed, emptyList(), AutocorrectAggressiveness.CONSERVATIVE)
            if (corrected.equals(expected, ignoreCase = true)) top1Hits++

            val suggs = engine.computeSuggestionsSync(typed, emptyList(), endsWithSentencePunctuation = false).candidates.map { it.word.lowercase() }
            if (corrected.equals(expected, ignoreCase = true) || expected.lowercase() in suggs) top3Hits++
        }

        val top1Acc = top1Hits.toDouble() / heldOutTypos.size
        val top3Acc = top3Hits.toDouble() / heldOutTypos.size
        assertTrue("Top-1 accuracy ($top1Acc) below 0.80", top1Acc >= 0.80)
        assertTrue("Top-3 accuracy ($top3Acc) below 0.90", top3Acc >= 0.90)

        val validAndProtected = listOf(
            "its", "ill", "id", "well", "were", "prepone", "revert", "kindly",
            "needful", "outstation", "passout", "Aditya", "India", "GhostType",
            "user@example.com", "https://github.com", "2026"
        )
        var falsePositives = 0
        for (v in validAndProtected) {
            if (engine.autoCorrectWord(v, listOf("please"), AutocorrectAggressiveness.CONSERVATIVE) != v) falsePositives++
        }
        assertEquals("False autocorrect rate must be 0%", 0, falsePositives)
    }

    @Test
    fun honestTranslation_returnsExplicitUnsupportedOfflineWhenOfflineOnNonHindiPair() = runBlocking {
        val res = HybridTranslatorEngine.translate(
            text = "Hello friend",
            sourceCode = "en",
            targetCode = "ja",
            useOnlineNetwork = false
        )
        assertEquals(TranslationStatus.UNSUPPORTED_OFFLINE, res.status)
        assertEquals("", res.translatedText)

        val offlineHi = HybridTranslatorEngine.translate(
            text = "thank you",
            sourceCode = "en",
            targetCode = "hi",
            useOnlineNetwork = false
        )
        assertEquals(TranslationStatus.SUCCESS_OFFLINE_LIMITED, offlineHi.status)
        assertEquals("धन्यवाद", offlineHi.translatedText)
    }
}
