package com.devforgelabs.ghosttype.storage

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "clips")
data class ClipEntity(
    @PrimaryKey val id: String,
    val content: String,
    val isPinned: Boolean = false,
    val isCode: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "learned_words")
data class LearnedWordEntity(
    @PrimaryKey val wordLower: String,
    val displayWord: String,
    val frequency: Int = 1,
    val posTag: String = "UNK",
    val isPinnedMemory: Boolean = false,
    val isBlocked: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "ngram_transitions")
data class NgramEntity(
    @PrimaryKey val contextAndNext: String,
    val contextKey: String,
    val nextWord: String,
    val count: Int = 1,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "correction_feedback",
    primaryKeys = ["typedLower", "correctedWordLower"]
)
data class CorrectionFeedbackEntity(
    val typedLower: String,
    val correctedWordLower: String,
    val correctedDisplay: String,
    val acceptedCount: Int = 0,
    val rejectedCount: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Records completed cross-file migrations (such as v6 ghosttype_v6.db -> v7 ghosttype_v7.db)
 * inside the same SQLite transaction as the imported rows so imports are 100% idempotent
 * and crash-safe.
 */
@Entity(tableName = "migration_receipts")
data class MigrationReceiptEntity(
    @PrimaryKey val migrationId: String,
    val sourceFileName: String,
    val importedWords: Int,
    val importedNgrams: Int,
    val importedFeedback: Int,
    val importedClips: Int,
    val completedAt: Long = System.currentTimeMillis()
)

@Dao
interface ClipDao {
    @Query("SELECT * FROM clips ORDER BY isPinned DESC, timestamp DESC")
    fun observeAll(): Flow<List<ClipEntity>>

    @Query("SELECT * FROM clips")
    suspend fun getAllClipsOnce(): List<ClipEntity>

    @Query("SELECT * FROM clips WHERE content = :content LIMIT 1")
    suspend fun findByContent(content: String): ClipEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(clip: ClipEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(clip: ClipEntity): Long

    @Query("UPDATE clips SET isPinned = NOT isPinned WHERE id = :id")
    suspend fun togglePin(id: String)

    @Query("DELETE FROM clips WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM clips WHERE isPinned = 0 AND id NOT IN (SELECT id FROM clips WHERE isPinned = 0 ORDER BY timestamp DESC LIMIT :maxUnpinned)")
    suspend fun enforceBoundedLimit(maxUnpinned: Int = 50)

    @Query("DELETE FROM clips")
    suspend fun clearAllClips()
}

@Dao
interface LexiconDao {
    @Query("SELECT * FROM migration_receipts WHERE migrationId = :migrationId LIMIT 1")
    suspend fun getMigrationReceipt(migrationId: String): MigrationReceiptEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMigrationReceipt(receipt: MigrationReceiptEntity)

    @Query("SELECT * FROM learned_words")
    suspend fun getAllLearnedWords(): List<LearnedWordEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertWordIgnore(entity: LearnedWordEntity): Long

    @Query("UPDATE learned_words SET frequency = MIN(500, frequency + :delta), displayWord = :displayWord, posTag = CASE WHEN :posTag != 'UNK' THEN :posTag ELSE posTag END, isPinnedMemory = CASE WHEN :isPinned = 1 THEN 1 ELSE isPinnedMemory END, isBlocked = 0, updatedAt = :updatedAt WHERE wordLower = :wordLower")
    suspend fun incrementExistingWord(
        wordLower: String,
        displayWord: String,
        delta: Int,
        posTag: String,
        isPinned: Boolean,
        updatedAt: Long
    ): Int

    @Transaction
    suspend fun incrementLearnedWord(
        wordLower: String,
        displayWord: String,
        delta: Int = 1,
        posTag: String = "UNK",
        isPinnedMemory: Boolean = false,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        val updated = incrementExistingWord(wordLower, displayWord, delta, posTag, isPinnedMemory, updatedAt)
        if (updated == 0) {
            val inserted = insertWordIgnore(
                LearnedWordEntity(
                    wordLower = wordLower,
                    displayWord = displayWord,
                    frequency = delta.coerceAtMost(500),
                    posTag = posTag,
                    isPinnedMemory = isPinnedMemory,
                    isBlocked = false,
                    updatedAt = updatedAt
                )
            )
            if (inserted == -1L) {
                incrementExistingWord(wordLower, displayWord, delta, posTag, isPinnedMemory, updatedAt)
            }
        }
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertWord(entity: LearnedWordEntity)

    @Query("SELECT * FROM ngram_transitions ORDER BY count DESC, updatedAt DESC LIMIT 25000")
    suspend fun getAllNgrams(): List<NgramEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertNgramIgnore(entity: NgramEntity): Long

    @Query("UPDATE ngram_transitions SET count = MIN(5000, count + :delta), nextWord = :nextWord, updatedAt = :updatedAt WHERE contextAndNext = :contextAndNext")
    suspend fun incrementExistingNgram(
        contextAndNext: String,
        nextWord: String,
        delta: Int,
        updatedAt: Long
    ): Int

    @Transaction
    suspend fun incrementNgram(
        contextKey: String,
        nextWord: String,
        delta: Int = 1,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        val key = "${contextKey.lowercase()}|${nextWord.lowercase()}"
        val updated = incrementExistingNgram(key, nextWord, delta, updatedAt)
        if (updated == 0) {
            val inserted = insertNgramIgnore(
                NgramEntity(
                    contextAndNext = key,
                    contextKey = contextKey.lowercase(),
                    nextWord = nextWord,
                    count = delta.coerceAtMost(5000),
                    updatedAt = updatedAt
                )
            )
            if (inserted == -1L) {
                incrementExistingNgram(key, nextWord, delta, updatedAt)
            }
        }
    }

    @Query("SELECT * FROM correction_feedback")
    suspend fun getAllFeedback(): List<CorrectionFeedbackEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFeedbackIgnore(entity: CorrectionFeedbackEntity): Long

    @Query("UPDATE correction_feedback SET acceptedCount = MIN(1000, acceptedCount + :delta), correctedDisplay = :correctedDisplay, updatedAt = :updatedAt WHERE typedLower = :typedLower AND correctedWordLower = :correctedWordLower")
    suspend fun incrementExistingAcceptedFeedback(
        typedLower: String,
        correctedWordLower: String,
        correctedDisplay: String,
        delta: Int,
        updatedAt: Long
    ): Int

    @Transaction
    suspend fun incrementAcceptedFeedback(
        typedLower: String,
        correctedDisplay: String,
        delta: Int = 1,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        val cLow = correctedDisplay.lowercase()
        val updated = incrementExistingAcceptedFeedback(typedLower, cLow, correctedDisplay, delta, updatedAt)
        if (updated == 0) {
            val inserted = insertFeedbackIgnore(
                CorrectionFeedbackEntity(
                    typedLower = typedLower,
                    correctedWordLower = cLow,
                    correctedDisplay = correctedDisplay,
                    acceptedCount = delta.coerceAtMost(1000),
                    rejectedCount = 0,
                    updatedAt = updatedAt
                )
            )
            if (inserted == -1L) {
                incrementExistingAcceptedFeedback(typedLower, cLow, correctedDisplay, delta, updatedAt)
            }
        }
    }

    @Query("UPDATE correction_feedback SET rejectedCount = MIN(1000, rejectedCount + :delta), correctedDisplay = :correctedDisplay, updatedAt = :updatedAt WHERE typedLower = :typedLower AND correctedWordLower = :correctedWordLower")
    suspend fun incrementExistingRejectedFeedback(
        typedLower: String,
        correctedWordLower: String,
        correctedDisplay: String,
        delta: Int,
        updatedAt: Long
    ): Int

    @Transaction
    suspend fun incrementRejectedFeedback(
        typedLower: String,
        correctedDisplay: String,
        delta: Int = 1,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        val cLow = correctedDisplay.lowercase()
        val updated = incrementExistingRejectedFeedback(typedLower, cLow, correctedDisplay, delta, updatedAt)
        if (updated == 0) {
            val inserted = insertFeedbackIgnore(
                CorrectionFeedbackEntity(
                    typedLower = typedLower,
                    correctedWordLower = cLow,
                    correctedDisplay = correctedDisplay,
                    acceptedCount = 0,
                    rejectedCount = delta.coerceAtMost(1000),
                    updatedAt = updatedAt
                )
            )
            if (inserted == -1L) {
                incrementExistingRejectedFeedback(typedLower, cLow, correctedDisplay, delta, updatedAt)
            }
        }
    }

    @Query("UPDATE learned_words SET frequency = MAX(1, frequency / 2) WHERE isPinnedMemory = 0 AND updatedAt < :cutoffMs")
    suspend fun decayStaleWords(cutoffMs: Long)

    @Query("DELETE FROM learned_words WHERE isPinnedMemory = 0 AND isBlocked = 0 AND wordLower NOT IN (SELECT wordLower FROM learned_words ORDER BY frequency DESC, updatedAt DESC LIMIT :maxKeep)")
    suspend fun pruneExcessWords(maxKeep: Int = 25000)

    @Query("DELETE FROM learned_words WHERE isBlocked = 0")
    suspend fun clearLearnedVocabulary()

    @Query("DELETE FROM learned_words WHERE isBlocked = 1")
    suspend fun clearRejectedWords()

    @Query("DELETE FROM learned_words")
    suspend fun clearAllWordsAndBlocks()

    @Query("DELETE FROM ngram_transitions")
    suspend fun clearAllNgrams()

    @Query("DELETE FROM correction_feedback")
    suspend fun clearAllFeedback()
}

@Database(
    entities = [
        ClipEntity::class,
        LearnedWordEntity::class,
        NgramEntity::class,
        CorrectionFeedbackEntity::class,
        MigrationReceiptEntity::class
    ],
    version = 2,
    exportSchema = true
)
abstract class GhostTypeDatabase : RoomDatabase() {
    abstract fun clipDao(): ClipDao
    abstract fun lexiconDao(): LexiconDao

    companion object {
        const val V6_DB_NAME = "ghosttype_v6.db"
        const val V7_DB_NAME = "ghosttype_v7.db"

        @Volatile private var INSTANCE: GhostTypeDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `learned_words` ADD COLUMN `posTag` TEXT NOT NULL DEFAULT 'UNK'")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `correction_feedback_v2` (
                        `typedLower` TEXT NOT NULL,
                        `correctedWordLower` TEXT NOT NULL,
                        `correctedDisplay` TEXT NOT NULL,
                        `acceptedCount` INTEGER NOT NULL DEFAULT 0,
                        `rejectedCount` INTEGER NOT NULL DEFAULT 0,
                        `updatedAt` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`typedLower`, `correctedWordLower`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR IGNORE INTO `correction_feedback_v2`
                        (`typedLower`, `correctedWordLower`, `correctedDisplay`, `acceptedCount`, `rejectedCount`, `updatedAt`)
                    SELECT
                        `typedLower`,
                        LOWER(`correctedWord`),
                        `correctedWord`,
                        `acceptedCount`,
                        `rejectedCount`,
                        0
                    FROM `correction_feedback`
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE `correction_feedback`")
                db.execSQL("ALTER TABLE `correction_feedback_v2` RENAME TO `correction_feedback`")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `migration_receipts` (
                        `migrationId` TEXT NOT NULL,
                        `sourceFileName` TEXT NOT NULL,
                        `importedWords` INTEGER NOT NULL,
                        `importedNgrams` INTEGER NOT NULL,
                        `importedFeedback` INTEGER NOT NULL,
                        `importedClips` INTEGER NOT NULL,
                        `completedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`migrationId`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun get(context: Context): GhostTypeDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    GhostTypeDatabase::class.java,
                    V7_DB_NAME
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
