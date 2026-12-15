package com.devforgelabs.ghosttype

import com.devforgelabs.ghosttype.engine.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

class GhostPredictionEngineTest {

    private lateinit var engine: GhostPredictionEngine

    @Before
    fun setup() {
        engine = GhostPredictionEngine(lexiconDao = null)
        val lexFile = File("src/main/assets/lang_en_in/lexicon.tsv.gz")
        val ngFile = File("src/main/assets/lang_en_in/ngrams.tsv.gz")
        if (lexFile.exists() && ngFile.exists()) {
            engine.loadLanguagePackFromStreams(lexFile.inputStream(), ngFile.inputStream(), isGzipped = true)
        } else {
            listOf(
                Triple("the", 80000, "DT"), Triple("hello", 3900, "UH"), Triple("receive", 2800, "VB"),
                Triple("because", 5300, "IN"), Triple("friend", 3600, "NN"), Triple("tomorrow", 3100, "NN"),
                Triple("government", 3800, "NN"), Triple("going", 4800, "VBG"), Triple("doing", 4100, "VBG"),
                Triple("joining", 2200, "VBG"), Triple("go", 5200, "VB"), Triple("know", 5000, "VB"),
                Triple("make", 4800, "VB"), Triple("you", 9200, "PRP"), Triple("things", 3900, "NNS"),
                Triple("we", 7800, "PRP"), Triple("for", 9600, "IN"), Triple("so", 6500, "RB"),
                Triple("very", 6100, "RB"), Triple("its", 6200, "PRP"), Triple("it's", 5800, "PRP"),
                Triple("phone", 3200, "NN"), Triple("work", 4600, "VB"), Triple("like", 7300, "VB"),
                Triple("pizza", 1200, "NN"), Triple("pasta", 900, "NN"),
                Triple("there", 6800, "EX"), Triple("their", 6750, "PRP$"),
                Triple("Aditya", 1800, "NNP"), Triple("India", 3500, "NNP")
            ).forEach { (w, f, p) ->
                engine.insertLexicalEntry(w, f, p, isBaseBundled = true)
                engine.ngramModel.recordBaseUnigram(w.lowercase(), f, w)
            }
            engine.ngramModel.rebuildUnigramFallbackIndex()
        }
    }

    @Test
    fun highConfidenceTypos_areCorrectedAndAnExplicitRejectionIsRespected() {
        assertEquals("the", engine.autoCorrectWord("teh", emptyList(), AutocorrectAggressiveness.CONSERVATIVE))
        assertEquals("tomorrow", engine.autoCorrectWord("tommorow", emptyList(), AutocorrectAggressiveness.CONSERVATIVE))
        assertEquals("phone", engine.autoCorrectWord("fone", emptyList(), AutocorrectAggressiveness.CONSERVATIVE))

        engine.recordCorrectionRejected("teh", "the", isIncognito = false, isSensitiveField = false)
        assertEquals("teh", engine.autoCorrectWord("teh", emptyList(), AutocorrectAggressiveness.CONSERVATIVE))
    }

    @Test
    fun sentenceEndingNgramLearning_learnsExactTransitionsWithoutFalseSentenceStart() {
        // Simulate typing: "I like pizza."
        engine.recordCommittedWord(emptyList(), "I", startsNewSentence = true, endsCurrentSentence = false, isIncognito = false, isSensitiveField = false)
        engine.recordCommittedWord(listOf("I"), "like", startsNewSentence = false, endsCurrentSentence = false, isIncognito = false, isSensitiveField = false)
        engine.recordCommittedWord(listOf("I", "like"), "pizza", startsNewSentence = false, endsCurrentSentence = true, isIncognito = false, isSensitiveField = false)

        assertEquals(1, engine.ngramModel.getUserBigramCount("<s>", "I"))
        assertEquals(1, engine.ngramModel.getUserBigramCount("i", "like"))
        assertEquals(1, engine.ngramModel.getUserBigramCount("like", "pizza"))
        assertEquals(1, engine.ngramModel.getUserTrigramCount("i like", "pizza"))
        // CRITICAL: "pizza" must NEVER be recorded as a sentence-start word!
        assertEquals(0, engine.ngramModel.getUserBigramCount("<s>", "pizza"))
    }

    @Test
    fun incognitoAndSensitiveFields_blockAllInMemoryAndDbLearningMutations() {
        val beforeRejected = engine.getPairRejectedCount("teh", "the")

        // 1. Reject correction in Incognito -> must NOT mutate rejectedPairs
        engine.recordCorrectionRejected("teh", "the", isIncognito = true, isSensitiveField = false)
        assertEquals(beforeRejected, engine.getPairRejectedCount("teh", "the"))

        // 2. Block word in Sensitive field -> must NOT remove from dictionary
        engine.blockSuggestion("hello", isIncognito = false, isSensitiveField = true)
        assertTrue(engine.isWordInDictionary("hello"))

        // 3. Commit word in Incognito -> must NOT add to dictionary or N-grams
        engine.recordCommittedWord(listOf("secret"), "topsecrettoken", startsNewSentence = false, endsCurrentSentence = false, isIncognito = true, isSensitiveField = false)
        assertFalse(engine.isWordInDictionary("topsecrettoken"))
    }

    @Test
    fun clearLearnedVocabulary_completelyRemovesUserAddedWordsAndFeedbackWhileKeepingBaseDictionary() {
        engine.recordCommittedWord(listOf("hello"), "uniquecustomword", startsNewSentence = false, endsCurrentSentence = false, isIncognito = false, isSensitiveField = false)
        engine.recordCorrectionAccepted("ther", "there", isIncognito = false, isSensitiveField = false)
        engine.recordCorrectionRejected("ther", "their", isIncognito = false, isSensitiveField = false)

        assertTrue(engine.isWordInDictionary("uniquecustomword"))
        assertEquals(1, engine.getPairAcceptedCount("ther", "there"))
        assertEquals(1, engine.getPairRejectedCount("ther", "their"))

        engine.clearLearnedVocabulary()

        assertFalse("User-added word must be removed from dictionary & Trie", engine.isWordInDictionary("uniquecustomword"))
        assertEquals(0, engine.getPairAcceptedCount("ther", "there"))
        assertEquals(0, engine.getPairRejectedCount("ther", "their"))
        assertEquals(0, engine.ngramModel.getUserBigramCount("hello", "uniquecustomword"))
        // Base dictionary must remain intact
        assertTrue(engine.isWordInDictionary("hello"))
        assertTrue(engine.isWordInDictionary("the"))
    }

    @Test
    fun concurrentInsertionAndLookup_neverThrowsConcurrentModificationException() {
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val latch = CountDownLatch(threads)
        val failure = AtomicReference<Throwable?>(null)

        for (t in 0 until threads) {
            pool.submit {
                try {
                    for (i in 0 until 300) {
                        if (t % 2 == 0) {
                            engine.insertLexicalEntry("threadword${t}_$i", 500 + i)
                            engine.recordCommittedWord(listOf("hello"), "threadword${t}_$i", false, false, false, false)
                        } else {
                            engine.computeSuggestionsSync("thread", listOf("hello"), endsWithSentencePunctuation = false)
                            engine.autoCorrectWord("recieve", listOf("please"), AutocorrectAggressiveness.CONSERVATIVE)
                        }
                    }
                } catch (tr: Throwable) {
                    failure.compareAndSet(null, tr)
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await()
        pool.shutdownNow()
        assertNull("Concurrent read/write threw exception: ${failure.get()}", failure.get())
    }
}
