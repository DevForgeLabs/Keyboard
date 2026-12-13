package com.devforgelabs.ghosttype.engine

import com.devforgelabs.ghosttype.storage.LearnedWordEntity
import com.devforgelabs.ghosttype.storage.LexiconDao
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

data class LexiconPackSpec(
    val id: String,
    val title: String,
    val url: String,
    val maxEntries: Int
)

object OnlineDatabaseFetcher {
    val availablePacks = listOf(
        LexiconPackSpec(
            id = "en_freq_15k",
            title = "Extended English Frequency Pack (15,000 words)",
            url = "https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/en/en_50k.txt",
            maxEntries = 15000
        ),
        LexiconPackSpec(
            id = "hi_freq_8k",
            title = "Hindi Devanagari Frequency Pack (8,000 words)",
            url = "https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/hi/hi_50k.txt",
            maxEntries = 8000
        )
    )

    suspend fun fetchAndCachePack(
        pack: LexiconPackSpec,
        engine: GhostPredictionEngine,
        lexiconDao: LexiconDao,
        onProgress: (String) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        onProgress("Connecting to ${pack.title}...")
        val conn = (URL(pack.url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 15000
        }
        if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")

        var loaded = 0
        val batch = ArrayList<LearnedWordEntity>(500)
        conn.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (loaded >= pack.maxEntries) break
                val parts = line.trim().split(Regex("\\s+"))
                val word = parts.firstOrNull()?.trim() ?: continue
                if (word.length < 2 || !word.any { it.isLetter() }) continue
                val rawCount = parts.getOrNull(1)?.toLongOrNull() ?: 100L
                val normFreq = (200 + (rawCount.coerceAtMost(500000L) / 250L).toInt()).coerceIn(200, 4500)

                engine.insertLexicalEntry(word, normFreq, "NN")
                batch.add(LearnedWordEntity(word.lowercase(), word, (normFreq / 200).coerceAtLeast(1)))
                loaded++
                if (batch.size >= 500) {
                    batch.forEach { lexiconDao.upsertWord(it) }
                    batch.clear()
                    onProgress("Cached $loaded / ${pack.maxEntries} words...")
                }
            }
        }
        batch.forEach { lexiconDao.upsertWord(it) }
        onProgress("Installed $loaded words locally.")
        loaded
    }
}
