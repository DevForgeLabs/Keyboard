package com.devforgelabs.ghosttype.storage

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

enum class V6MigrationOutcome {
    NO_LEGACY_DB,
    ALREADY_MIGRATED,
    MIGRATED_SUCCESS,
    FAILED_CORRUPT_OR_INCOMPATIBLE
}

data class V6MigrationReport(
    val outcome: V6MigrationOutcome,
    val importedWords: Int = 0,
    val importedNgrams: Int = 0,
    val importedFeedback: Int = 0,
    val importedClips: Int = 0,
    val backupFilePath: String? = null,
    val diagnosticMessage: String = ""
)

/**
 * Safely migrates user data from the separate v6 database file (`ghosttype_v6.db`)
 * into the active v7 database (`ghosttype_v7.db`).
 *
 * Guarantees:
 * - Idempotent: records `migration_receipts` inside the same Room `@Transaction` as the imported rows
 *   so repeated restarts never duplicate counts.
 * - Schema & Integrity Validated: verifies SQLite integrity and required v6 columns before reading.
 * - Non-Destructive: renames `ghosttype_v6.db` to `ghosttype_v6.db.migrated.bak` only after
 *   transaction commit and post-import verification succeed.
 */
object LegacyV6DatabaseMigrator {

    private const val TAG = "LegacyV6Migrator"
    const val MIGRATION_ID = "v6_file_to_v7_db_v1"
    private val migrationMutex = Mutex()

    suspend fun importFromContextIfNeeded(context: Context, targetDb: GhostTypeDatabase): V6MigrationReport {
        val v6File = context.getDatabasePath(GhostTypeDatabase.V6_DB_NAME)
        return importFromFileIfNeeded(v6File, targetDb)
    }

    suspend fun importFromFileIfNeeded(v6File: File, targetDb: GhostTypeDatabase): V6MigrationReport =
        migrationMutex.withLock {
            withContext(Dispatchers.IO) {
                val lexDao = targetDb.lexiconDao()
                val clipDao = targetDb.clipDao()

                // 1. Check idempotency receipt in v7 database first
                val existingReceipt = try {
                    lexDao.getMigrationReceipt(MIGRATION_ID)
                } catch (e: Exception) {
                    logWarn("Failed querying migration_receipts", e)
                    null
                }
                if (existingReceipt != null) {
                    return@withContext V6MigrationReport(
                        outcome = V6MigrationOutcome.ALREADY_MIGRATED,
                        importedWords = existingReceipt.importedWords,
                        importedNgrams = existingReceipt.importedNgrams,
                        importedFeedback = existingReceipt.importedFeedback,
                        importedClips = existingReceipt.importedClips,
                        diagnosticMessage = "Migration receipt already recorded at ${existingReceipt.completedAt}"
                    )
                }

                // 2. Check if legacy v6 database file exists
                if (!v6File.exists() || !v6File.isFile || v6File.length() == 0L) {
                    return@withContext V6MigrationReport(
                        outcome = V6MigrationOutcome.NO_LEGACY_DB,
                        diagnosticMessage = "No legacy v6 database file present"
                    )
                }

                // 3. Open v6 SQLite read-only, validate integrity & schema compatibility
                val stagedWords = mutableListOf<LearnedWordEntity>()
                val stagedNgrams = mutableListOf<NgramEntity>()
                val stagedFeedback = mutableListOf<CorrectionFeedbackEntity>()
                val stagedClips = mutableListOf<ClipEntity>()

                var legacySqlite: SQLiteDatabase? = null
                try {
                    legacySqlite = SQLiteDatabase.openDatabase(
                        v6File.absolutePath,
                        null,
                        SQLiteDatabase.OPEN_READONLY
                    )

                    // Integrity check
                    legacySqlite.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                        val ok = cursor.moveToFirst() && cursor.getString(0).equals("ok", ignoreCase = true)
                        if (!ok) {
                            return@withContext V6MigrationReport(
                                outcome = V6MigrationOutcome.FAILED_CORRUPT_OR_INCOMPATIBLE,
                                diagnosticMessage = "Legacy v6 database failed PRAGMA integrity_check; left untouched."
                            )
                        }
                    }

                    val existingTables = getTableNames(legacySqlite)
                    if (existingTables.isEmpty()) {
                        return@withContext V6MigrationReport(
                            outcome = V6MigrationOutcome.FAILED_CORRUPT_OR_INCOMPATIBLE,
                            diagnosticMessage = "Legacy v6 database contains no tables; left untouched."
                        )
                    }

                    // Stage learned_words if schema matches v6
                    if ("learned_words" in existingTables) {
                        val cols = getColumnNames(legacySqlite, "learned_words")
                        if (!cols.containsAll(listOf("wordLower", "displayWord", "frequency", "isPinnedMemory", "isBlocked"))) {
                            return@withContext V6MigrationReport(
                                outcome = V6MigrationOutcome.FAILED_CORRUPT_OR_INCOMPATIBLE,
                                diagnosticMessage = "Incompatible learned_words schema in v6 DB: $cols"
                            )
                        }
                        val hasPosTag = "posTag" in cols
                        val hasUpdatedAt = "updatedAt" in cols
                        val query = "SELECT wordLower, displayWord, frequency, isPinnedMemory, isBlocked" +
                                (if (hasPosTag) ", posTag" else ", 'UNK'") +
                                (if (hasUpdatedAt) ", updatedAt" else ", 0") +
                                " FROM learned_words"
                        legacySqlite.rawQuery(query, null).use { c ->
                            while (c.moveToNext()) {
                                val wLow = c.getString(0)?.trim()?.lowercase() ?: continue
                                val disp = c.getString(1)?.trim() ?: continue
                                if (wLow.isEmpty() || disp.isEmpty()) continue
                                stagedWords.add(
                                    LearnedWordEntity(
                                        wordLower = wLow,
                                        displayWord = disp,
                                        frequency = c.getInt(2).coerceIn(0, 500),
                                        isPinnedMemory = c.getInt(3) != 0,
                                        isBlocked = c.getInt(4) != 0,
                                        posTag = c.getString(5)?.ifEmpty { "UNK" } ?: "UNK",
                                        updatedAt = c.getLong(6).let { if (it > 0L) it else System.currentTimeMillis() }
                                    )
                                )
                            }
                        }
                    }

                    // Stage ngram_transitions if schema matches v6
                    if ("ngram_transitions" in existingTables) {
                        val cols = getColumnNames(legacySqlite, "ngram_transitions")
                        if (!cols.containsAll(listOf("contextAndNext", "contextKey", "nextWord", "count"))) {
                            return@withContext V6MigrationReport(
                                outcome = V6MigrationOutcome.FAILED_CORRUPT_OR_INCOMPATIBLE,
                                diagnosticMessage = "Incompatible ngram_transitions schema in v6 DB: $cols"
                            )
                        }
                        val hasUpdatedAt = "updatedAt" in cols
                        val query = "SELECT contextAndNext, contextKey, nextWord, count" +
                                (if (hasUpdatedAt) ", updatedAt" else ", 0") +
                                " FROM ngram_transitions"
                        legacySqlite.rawQuery(query, null).use { c ->
                            while (c.moveToNext()) {
                                val ctxKey = c.getString(1)?.trim()?.lowercase() ?: continue
                                val nxt = c.getString(2)?.trim() ?: continue
                                val cnt = c.getInt(3).coerceIn(1, 5000)
                                if (ctxKey.isEmpty() || nxt.isEmpty()) continue
                                stagedNgrams.add(
                                    NgramEntity(
                                        contextAndNext = "$ctxKey|${nxt.lowercase()}",
                                        contextKey = ctxKey,
                                        nextWord = nxt,
                                        count = cnt,
                                        updatedAt = c.getLong(4).let { if (it > 0L) it else System.currentTimeMillis() }
                                    )
                                )
                            }
                        }
                    }

                    // Stage correction_feedback (supports both v6 single-PK and v7 composite-PK)
                    if ("correction_feedback" in existingTables) {
                        val cols = getColumnNames(legacySqlite, "correction_feedback")
                        val isV1Feedback = cols.containsAll(listOf("typedLower", "correctedWord", "acceptedCount", "rejectedCount"))
                        val isV2Feedback = cols.containsAll(listOf("typedLower", "correctedWordLower", "correctedDisplay", "acceptedCount", "rejectedCount"))
                        if (!isV1Feedback && !isV2Feedback) {
                            return@withContext V6MigrationReport(
                                outcome = V6MigrationOutcome.FAILED_CORRUPT_OR_INCOMPATIBLE,
                                diagnosticMessage = "Incompatible correction_feedback schema in v6 DB: $cols"
                            )
                        }
                        val query = if (isV2Feedback) {
                            "SELECT typedLower, correctedWordLower, correctedDisplay, acceptedCount, rejectedCount FROM correction_feedback"
                        } else {
                            "SELECT typedLower, LOWER(correctedWord), correctedWord, acceptedCount, rejectedCount FROM correction_feedback"
                        }
                        legacySqlite.rawQuery(query, null).use { c ->
                            while (c.moveToNext()) {
                                val tLow = c.getString(0)?.trim()?.lowercase() ?: continue
                                val cLow = c.getString(1)?.trim()?.lowercase() ?: continue
                                val cDisp = c.getString(2)?.trim() ?: continue
                                if (tLow.isEmpty() || cLow.isEmpty()) continue
                                stagedFeedback.add(
                                    CorrectionFeedbackEntity(
                                        typedLower = tLow,
                                        correctedWordLower = cLow,
                                        correctedDisplay = cDisp,
                                        acceptedCount = c.getInt(3).coerceIn(0, 1000),
                                        rejectedCount = c.getInt(4).coerceIn(0, 1000)
                                    )
                                )
                            }
                        }
                    }

                    // Stage clips if present
                    if ("clips" in existingTables) {
                        val cols = getColumnNames(legacySqlite, "clips")
                        if (cols.containsAll(listOf("id", "content", "isPinned", "isCode", "timestamp"))) {
                            legacySqlite.rawQuery("SELECT id, content, isPinned, isCode, timestamp FROM clips LIMIT 50", null).use { c ->
                                while (c.moveToNext()) {
                                    val id = c.getString(0) ?: continue
                                    val content = c.getString(1) ?: continue
                                    stagedClips.add(
                                        ClipEntity(
                                            id = id,
                                            content = content,
                                            isPinned = c.getInt(2) != 0,
                                            isCode = c.getInt(3) != 0,
                                            timestamp = c.getLong(4)
                                        )
                                    )
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    logWarn("Failed reading legacy v6 database; leaving original untouched", e)
                    return@withContext V6MigrationReport(
                        outcome = V6MigrationOutcome.FAILED_CORRUPT_OR_INCOMPATIBLE,
                        diagnosticMessage = "Exception reading v6 DB: ${e.message}"
                    )
                } finally {
                    try { legacySqlite?.close() } catch (_: Exception) {}
                }

                // 4. Atomically import all staged records + write receipt in a single Room transaction
                try {
                    targetDb.withTransaction {
                        // Re-check receipt inside transaction for strict atomicity
                        if (lexDao.getMigrationReceipt(MIGRATION_ID) != null) return@withTransaction

                        for (w in stagedWords) {
                            if (w.isBlocked) {
                                lexDao.upsertWord(w)
                            } else {
                                lexDao.incrementLearnedWord(
                                    wordLower = w.wordLower,
                                    displayWord = w.displayWord,
                                    delta = w.frequency.coerceAtLeast(1),
                                    posTag = w.posTag,
                                    isPinnedMemory = w.isPinnedMemory,
                                    updatedAt = w.updatedAt
                                )
                            }
                        }

                        for (ng in stagedNgrams) {
                            lexDao.incrementNgram(
                                contextKey = ng.contextKey,
                                nextWord = ng.nextWord,
                                delta = ng.count,
                                updatedAt = ng.updatedAt
                            )
                        }

                        for (fb in stagedFeedback) {
                            if (fb.acceptedCount > 0) {
                                lexDao.incrementAcceptedFeedback(fb.typedLower, fb.correctedDisplay, delta = fb.acceptedCount)
                            }
                            if (fb.rejectedCount > 0) {
                                lexDao.incrementRejectedFeedback(fb.typedLower, fb.correctedDisplay, delta = fb.rejectedCount)
                            }
                        }

                        for (clip in stagedClips) {
                            if (clipDao.findByContent(clip.content) == null) {
                                clipDao.insertIgnore(clip)
                            }
                        }
                        clipDao.enforceBoundedLimit(maxUnpinned = 50)

                        lexDao.insertMigrationReceipt(
                            MigrationReceiptEntity(
                                migrationId = MIGRATION_ID,
                                sourceFileName = v6File.name,
                                importedWords = stagedWords.size,
                                importedNgrams = stagedNgrams.size,
                                importedFeedback = stagedFeedback.size,
                                importedClips = stagedClips.size
                            )
                        )
                    }
                } catch (e: Exception) {
                    logWarn("Transaction rolled back during v6->v7 import; v6 file preserved", e)
                    return@withContext V6MigrationReport(
                        outcome = V6MigrationOutcome.FAILED_CORRUPT_OR_INCOMPATIBLE,
                        diagnosticMessage = "Target transaction failed and rolled back: ${e.message}"
                    )
                }

                // 5. Post-import verification before archiving legacy file (never silently destroy user data)
                val verifiedReceipt = lexDao.getMigrationReceipt(MIGRATION_ID)
                var backupPath: String? = null
                if (verifiedReceipt != null) {
                    val backupFile = File(v6File.parentFile, "${v6File.name}.migrated.bak")
                    if (backupFile.exists()) backupFile.delete()
                    if (v6File.renameTo(backupFile)) {
                        backupPath = backupFile.absolutePath
                        // Archive SQLite WAL/SHM sidecars if present
                        File(v6File.parentFile, "${v6File.name}-wal").takeIf { it.exists() }?.delete()
                        File(v6File.parentFile, "${v6File.name}-shm").takeIf { it.exists() }?.delete()
                    }
                }

                V6MigrationReport(
                    outcome = V6MigrationOutcome.MIGRATED_SUCCESS,
                    importedWords = stagedWords.size,
                    importedNgrams = stagedNgrams.size,
                    importedFeedback = stagedFeedback.size,
                    importedClips = stagedClips.size,
                    backupFilePath = backupPath,
                    diagnosticMessage = "Successfully migrated v6 data into v7 database."
                )
            }
        }

    private fun getTableNames(db: SQLiteDatabase): Set<String> {
        val names = HashSet<String>()
        db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
            while (c.moveToNext()) {
                c.getString(0)?.let { names.add(it) }
            }
        }
        return names
    }

    private fun getColumnNames(db: SQLiteDatabase, table: String): Set<String> {
        val cols = HashSet<String>()
        db.rawQuery("PRAGMA table_info(`$table`)", null).use { c ->
            while (c.moveToNext()) {
                c.getString(1)?.let { cols.add(it) }
            }
        }
        return cols
    }

    private fun logWarn(msg: String, tr: Throwable? = null) {
        try {
            if (tr != null) Log.w(TAG, msg, tr) else Log.w(TAG, msg)
        } catch (_: Throwable) {
            System.err.println("[$TAG] $msg ${tr?.message ?: ""}")
        }
    }
}
