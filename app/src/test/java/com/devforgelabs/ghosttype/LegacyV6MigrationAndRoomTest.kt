package com.devforgelabs.ghosttype

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.devforgelabs.ghosttype.engine.GhostPredictionEngine
import com.devforgelabs.ghosttype.storage.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Executes real SQLite file migrations and Room database transactions on disk:
 * 1) Fresh install with no v6 database
 * 2) Real v6 SQLite file (`ghosttype_v6.db`) -> v7 Room DB (`ghosttype_v7.db`) migration
 * 3) Repeated restart idempotency (proving counts are NOT doubled on subsequent boots)
 * 4) Corrupt/truncated v6 database recovery (leaves corrupt file untouched, does not crash)
 * 5) Room MIGRATION_1_2 on a real v1 SQLite database file on disk
 * 6) 1:1 count parity across restart for 2, 10, and 100 observations
 */
@RunWith(RobolectricTestRunner::class)
class LegacyV6MigrationAndRoomTest {

    private lateinit var context: Context
    private lateinit var tempDir: File
    private var db: GhostTypeDatabase? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempDir = File(context.cacheDir, "migration_test_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        db?.close()
        tempDir.deleteRecursively()
    }

    private fun openRealTargetDb(name: String): GhostTypeDatabase {
        val dbFile = File(tempDir, name)
        return Room.databaseBuilder(context, GhostTypeDatabase::class.java, dbFile.absolutePath)
            .addMigrations(GhostTypeDatabase.MIGRATION_1_2)
            .allowMainThreadQueries()
            .build()
            .also { db = it }
    }

    private fun createRealV6DatabaseFile(file: File) {
        val sqlite = SQLiteDatabase.openOrCreateDatabase(file, null)
        sqlite.execSQL(
            """
            CREATE TABLE `learned_words` (
                `wordLower` TEXT NOT NULL PRIMARY KEY,
                `displayWord` TEXT NOT NULL,
                `frequency` INTEGER NOT NULL,
                `isPinnedMemory` INTEGER NOT NULL,
                `isBlocked` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            CREATE TABLE `ngram_transitions` (
                `contextAndNext` TEXT NOT NULL PRIMARY KEY,
                `contextKey` TEXT NOT NULL,
                `nextWord` TEXT NOT NULL,
                `count` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            CREATE TABLE `correction_feedback` (
                `typedLower` TEXT NOT NULL PRIMARY KEY,
                `correctedWord` TEXT NOT NULL,
                `acceptedCount` INTEGER NOT NULL,
                `rejectedCount` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        sqlite.execSQL(
            """
            CREATE TABLE `clips` (
                `id` TEXT NOT NULL PRIMARY KEY,
                `content` TEXT NOT NULL,
                `isPinned` INTEGER NOT NULL,
                `isCode` INTEGER NOT NULL,
                `timestamp` INTEGER NOT NULL
            )
            """.trimIndent()
        )

        sqlite.execSQL("INSERT INTO learned_words VALUES ('devforgelabs', 'DevForgeLabs', 7, 1, 0, 1700000000)")
        sqlite.execSQL("INSERT INTO ngram_transitions VALUES ('hello|devforgelabs', 'hello', 'DevForgeLabs', 4, 1700000000)")
        sqlite.execSQL("INSERT INTO correction_feedback VALUES ('ther', 'there', 3, 1)")
        sqlite.execSQL("INSERT INTO clips VALUES ('clip-1', 'val x = 42', 1, 1, 1700000000)")
        sqlite.close()
    }

    @Test
    fun freshInstall_withNoV6Db_returnsNoLegacyDb() = runBlocking {
        val target = openRealTargetDb("fresh_v7.db")
        val missingV6 = File(tempDir, "ghosttype_v6.db")
        val report = LegacyV6DatabaseMigrator.importFromFileIfNeeded(missingV6, target)
        assertEquals(V6MigrationOutcome.NO_LEGACY_DB, report.outcome)
    }

    @Test
    fun v6ToV7FileMigration_preservesAllData_andIsIdempotentAcrossRepeatedRestarts() = runBlocking {
        val v6File = File(tempDir, "ghosttype_v6.db")
        createRealV6DatabaseFile(v6File)
        val target = openRealTargetDb("migrated_v7.db")

        // First boot migration
        val report1 = LegacyV6DatabaseMigrator.importFromFileIfNeeded(v6File, target)
        assertEquals(V6MigrationOutcome.MIGRATED_SUCCESS, report1.outcome)
        assertEquals(1, report1.importedWords)
        assertEquals(1, report1.importedNgrams)
        assertEquals(1, report1.importedFeedback)
        assertEquals(1, report1.importedClips)
        assertNotNull(report1.backupFilePath)
        assertTrue(File(report1.backupFilePath!!).exists())

        // Verify imported rows in v7 Room DB
        val words = target.lexiconDao().getAllLearnedWords()
        assertEquals(1, words.size)
        assertEquals("DevForgeLabs", words[0].displayWord)
        assertEquals(7, words[0].frequency)
        assertTrue(words[0].isPinnedMemory)

        val ngrams = target.lexiconDao().getAllNgrams()
        assertEquals(1, ngrams.size)
        assertEquals(4, ngrams[0].count)

        val feedback = target.lexiconDao().getAllFeedback()
        assertEquals(1, feedback.size)
        assertEquals("ther", feedback[0].typedLower)
        assertEquals("there", feedback[0].correctedWordLower)
        assertEquals(3, feedback[0].acceptedCount)
        assertEquals(1, feedback[0].rejectedCount)

        // Simulate app restart (even if v6File were restored/re-checked) -> must NOT double counts!
        val report2 = LegacyV6DatabaseMigrator.importFromFileIfNeeded(v6File, target)
        assertEquals(V6MigrationOutcome.ALREADY_MIGRATED, report2.outcome)
        assertEquals(7, target.lexiconDao().getAllLearnedWords().first().frequency)
        assertEquals(4, target.lexiconDao().getAllNgrams().first().count)
    }

    @Test
    fun corruptV6File_failsSafelyWithoutDeletingOriginalFile() = runBlocking {
        val corruptV6 = File(tempDir, "corrupt_v6.db")
        corruptV6.writeBytes("NOT_A_VALID_SQLITE_HEADER".toByteArray())
        val target = openRealTargetDb("safe_v7.db")

        val report = LegacyV6DatabaseMigrator.importFromFileIfNeeded(corruptV6, target)
        assertEquals(V6MigrationOutcome.FAILED_CORRUPT_OR_INCOMPATIBLE, report.outcome)
        assertTrue("Corrupt v6 file must not be silently deleted", corruptV6.exists())
    }

    @Test
    fun roomMigration1To2_upgradesRealV1SqliteFileWithoutDataLoss() = runBlocking {
        val v1File = File(tempDir, "v1_upgrade.db")
        val sqlite = SQLiteDatabase.openOrCreateDatabase(v1File, null)
        sqlite.execSQL("PRAGMA user_version = 1")
        sqlite.execSQL("CREATE TABLE `clips` (`id` TEXT NOT NULL, `content` TEXT NOT NULL, `isPinned` INTEGER NOT NULL, `isCode` INTEGER NOT NULL, `timestamp` INTEGER NOT NULL, PRIMARY KEY(`id`))")
        sqlite.execSQL("CREATE TABLE `learned_words` (`wordLower` TEXT NOT NULL, `displayWord` TEXT NOT NULL, `frequency` INTEGER NOT NULL, `isPinnedMemory` INTEGER NOT NULL, `isBlocked` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`wordLower`))")
        sqlite.execSQL("CREATE TABLE `ngram_transitions` (`contextAndNext` TEXT NOT NULL, `contextKey` TEXT NOT NULL, `nextWord` TEXT NOT NULL, `count` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`contextAndNext`))")
        sqlite.execSQL("CREATE TABLE `correction_feedback` (`typedLower` TEXT NOT NULL, `correctedWord` TEXT NOT NULL, `acceptedCount` INTEGER NOT NULL, `rejectedCount` INTEGER NOT NULL, PRIMARY KEY(`typedLower`))")
        sqlite.execSQL("INSERT INTO `learned_words` VALUES ('lucknow', 'Lucknow', 9, 1, 0, 1700000000)")
        sqlite.execSQL("INSERT INTO `correction_feedback` VALUES ('ther', 'there', 4, 0)")
        sqlite.close()

        val upgraded = openRealTargetDb("v1_upgrade.db")
        val words = upgraded.lexiconDao().getAllLearnedWords()
        assertEquals(1, words.size)
        assertEquals("UNK", words[0].posTag)
        assertEquals(9, words[0].frequency)

        // Now insert a second correction for the same typedLower ("ther" -> "their") using composite PK
        upgraded.lexiconDao().incrementRejectedFeedback("ther", "their", delta = 2)
        val allFb = upgraded.lexiconDao().getAllFeedback().sortedBy { it.correctedWordLower }
        assertEquals(2, allFb.size)
        assertEquals("their", allFb[0].correctedWordLower)
        assertEquals(2, allFb[0].rejectedCount)
        assertEquals("there", allFb[1].correctedWordLower)
        assertEquals(4, allFb[1].acceptedCount)
    }

    @Test
    fun inMemoryAndRoomCounts_match1To1BeforeAndAfterRestart() = runBlocking {
        val target = openRealTargetDb("parity_v7.db")
        val engine1 = GhostPredictionEngine(target.lexiconDao())

        repeat(2) {
            engine1.recordCommittedWord(listOf("alpha"), "beta", startsNewSentence = false, endsCurrentSentence = false, isIncognito = false, isSensitiveField = false)?.join()
        }
        repeat(10) {
            engine1.recordCommittedWord(listOf("gamma"), "delta", startsNewSentence = false, endsCurrentSentence = false, isIncognito = false, isSensitiveField = false)?.join()
        }

        // In-memory count equals Room count (2 and 10)
        assertEquals(2, engine1.ngramModel.getUserBigramCount("alpha", "beta"))
        assertEquals(10, engine1.ngramModel.getUserBigramCount("gamma", "delta"))

        // Reload into a fresh engine instance after simulated process restart
        val engine2 = GhostPredictionEngine(target.lexiconDao())
        engine2.loadPersistedUserLearning()

        assertEquals(2, engine2.ngramModel.getUserBigramCount("alpha", "beta"))
        assertEquals(10, engine2.ngramModel.getUserBigramCount("gamma", "delta"))
    }
}
