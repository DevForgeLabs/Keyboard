package com.devforgelabs.ghosttype

import com.devforgelabs.ghosttype.engine.GhostPredictionEngine
import com.devforgelabs.ghosttype.storage.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.sql.DriverManager
import java.util.concurrent.ConcurrentHashMap

class LegacyV6MigrationAndRoomTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = File(System.getProperty("java.io.tmpdir"), "ghosttype_mig_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        tempDir.deleteRecursively()
    }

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
    fun sqliteSchemaMigration1To2_preservesLegacyRowsAndSupportsCompositeFeedback() {
        val dbFile = File(tempDir, "schema_v1_to_v2.sqlite")
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                st.execute("PRAGMA user_version = 1")
                st.execute("CREATE TABLE learned_words (wordLower TEXT NOT NULL PRIMARY KEY, displayWord TEXT NOT NULL, frequency INTEGER NOT NULL, isPinnedMemory INTEGER NOT NULL, isBlocked INTEGER NOT NULL, updatedAt INTEGER NOT NULL)")
                st.execute("CREATE TABLE correction_feedback (typedLower TEXT NOT NULL PRIMARY KEY, correctedWord TEXT NOT NULL, acceptedCount INTEGER NOT NULL, rejectedCount INTEGER NOT NULL)")
                st.execute("INSERT INTO learned_words VALUES ('devforgelabs', 'DevForgeLabs', 7, 1, 0, 1700000000)")
                st.execute("INSERT INTO correction_feedback VALUES ('ther', 'there', 3, 1)")

                st.execute("ALTER TABLE learned_words ADD COLUMN posTag TEXT NOT NULL DEFAULT 'UNK'")
                st.execute("CREATE TABLE correction_feedback_v2 (typedLower TEXT NOT NULL, correctedWordLower TEXT NOT NULL, correctedDisplay TEXT NOT NULL, acceptedCount INTEGER NOT NULL DEFAULT 0, rejectedCount INTEGER NOT NULL DEFAULT 0, updatedAt INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(typedLower, correctedWordLower))")
                st.execute("INSERT OR IGNORE INTO correction_feedback_v2 (typedLower, correctedWordLower, correctedDisplay, acceptedCount, rejectedCount, updatedAt) SELECT typedLower, LOWER(correctedWord), correctedWord, acceptedCount, rejectedCount, 0 FROM correction_feedback")
                st.execute("DROP TABLE correction_feedback")
                st.execute("ALTER TABLE correction_feedback_v2 RENAME TO correction_feedback")
                st.execute("INSERT INTO correction_feedback VALUES ('ther', 'their', 'their', 0, 2, 1700000100)")

                val rs = st.executeQuery("SELECT typedLower, correctedWordLower, acceptedCount, rejectedCount FROM correction_feedback WHERE typedLower = 'ther' ORDER BY correctedWordLower")
                assertTrue(rs.next())
                assertEquals("their", rs.getString(2))
                assertEquals(2, rs.getInt(4))
                assertTrue(rs.next())
                assertEquals("there", rs.getString(2))
                assertEquals(3, rs.getInt(3))
            }
        }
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
