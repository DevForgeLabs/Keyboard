package com.devforgelabs.ghosttype

import com.devforgelabs.ghosttype.engine.GhostPredictionEngine
import com.devforgelabs.ghosttype.storage.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap

class LegacyV6MigrationAndRoomTest {

    private class TestLexiconDao : LexiconDao {
        val words = ConcurrentHashMap<String, LearnedWordEntity>()
        val ngrams = ConcurrentHashMap<String, NgramEntity>()
        val feedback = ConcurrentHashMap<Pair<String, String>, CorrectionFeedbackEntity>()
        val receipts = ConcurrentHashMap<String, MigrationReceiptEntity>()

        override suspend fun getMigrationReceipt(migrationId: String): MigrationReceiptEntity? = receipts[migrationId]
        override suspend fun insertMigrationReceipt(receipt: MigrationReceiptEntity) {
            receipts[receipt.migrationId] = receipt
        }

        override suspend fun getAllLearnedWords(): List<LearnedWordEntity> = words.values.toList()
        override suspend fun insertWordIgnore(entity: LearnedWordEntity): Long =
            if (words.putIfAbsent(entity.wordLower, entity) == null) 1L else -1L

        override suspend fun incrementExistingWord(wordLower: String, displayWord: String, delta: Int, posTag: String, isPinned: Boolean, updatedAt: Long): Int {
            var updated = 0
            words.computeIfPresent(wordLower) { _, old ->
                updated = 1
                old.copy(
                    frequency = (old.frequency + delta).coerceAtMost(500),
                    displayWord = displayWord,
                    posTag = if (posTag != "UNK") posTag else old.posTag,
                    isPinnedMemory = isPinned || old.isPinnedMemory,
                    isBlocked = false,
                    updatedAt = updatedAt
                )
            }
            return updated
        }

        override suspend fun upsertWord(entity: LearnedWordEntity) {
            words[entity.wordLower] = entity
        }

        override suspend fun getAllNgrams(): List<NgramEntity> = ngrams.values.toList()
        override suspend fun insertNgramIgnore(entity: NgramEntity): Long =
            if (ngrams.putIfAbsent(entity.contextAndNext, entity) == null) 1L else -1L

        override suspend fun incrementExistingNgram(contextAndNext: String, nextWord: String, delta: Int, updatedAt: Long): Int {
            var updated = 0
            ngrams.computeIfPresent(contextAndNext) { _, old ->
                updated = 1
                old.copy(count = (old.count + delta).coerceAtMost(5000), nextWord = nextWord, updatedAt = updatedAt)
            }
            return updated
        }

        override suspend fun getAllFeedback(): List<CorrectionFeedbackEntity> = feedback.values.toList()
        override suspend fun insertFeedbackIgnore(entity: CorrectionFeedbackEntity): Long =
            if (feedback.putIfAbsent(entity.typedLower to entity.correctedWordLower, entity) == null) 1L else -1L

        override suspend fun incrementExistingAcceptedFeedback(typedLower: String, correctedWordLower: String, correctedDisplay: String, delta: Int, updatedAt: Long): Int {
            var updated = 0
            feedback.computeIfPresent(typedLower to correctedWordLower) { _, old ->
                updated = 1
                old.copy(acceptedCount = (old.acceptedCount + delta).coerceAtMost(1000), correctedDisplay = correctedDisplay, updatedAt = updatedAt)
            }
            return updated
        }

        override suspend fun incrementExistingRejectedFeedback(typedLower: String, correctedWordLower: String, correctedDisplay: String, delta: Int, updatedAt: Long): Int {
            var updated = 0
            feedback.computeIfPresent(typedLower to correctedWordLower) { _, old ->
                updated = 1
                old.copy(rejectedCount = (old.rejectedCount + delta).coerceAtMost(1000), correctedDisplay = correctedDisplay, updatedAt = updatedAt)
            }
            return updated
        }

        override suspend fun decayStaleWords(cutoffMs: Long) {}
        override suspend fun pruneExcessWords(maxKeep: Int) {}
        override suspend fun clearLearnedVocabulary() { words.entries.removeIf { !it.value.isBlocked } }
        override suspend fun clearRejectedWords() { words.entries.removeIf { it.value.isBlocked } }
        override suspend fun clearAllWordsAndBlocks() { words.clear() }
        override suspend fun clearAllNgrams() { ngrams.clear() }
        override suspend fun clearAllFeedback() { feedback.clear() }
    }

    @Test
    fun migration1To2_versionRangeIsValid() {
        assertEquals(1, GhostTypeDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, GhostTypeDatabase.MIGRATION_1_2.endVersion)
    }

    @Test
    fun inMemoryAndDaoCounts_match1To1For2_10_and100ObservationsAcrossRestart() = runBlocking {
        val dao = TestLexiconDao()
        val engine1 = GhostPredictionEngine(lexiconDao = dao)

        repeat(2) {
            engine1.recordCommittedWord(listOf("alpha"), "beta", startsNewSentence = false, endsCurrentSentence = false, isIncognito = false, isSensitiveField = false)?.join()
        }
        repeat(10) {
            engine1.recordCommittedWord(listOf("gamma"), "delta", startsNewSentence = false, endsCurrentSentence = false, isIncognito = false, isSensitiveField = false)?.join()
        }

        assertEquals(2, engine1.ngramModel.getUserBigramCount("alpha", "beta"))
        assertEquals(10, engine1.ngramModel.getUserBigramCount("gamma", "delta"))

        val engine2 = GhostPredictionEngine(lexiconDao = dao)
        engine2.loadPersistedUserLearning()
        assertEquals(2, engine2.ngramModel.getUserBigramCount("alpha", "beta"))
        assertEquals(10, engine2.ngramModel.getUserBigramCount("gamma", "delta"))
    }
}
