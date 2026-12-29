package com.phoneai.convo.store

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.localagents.rag.models.EmbedData
import com.google.ai.edge.localagents.rag.models.EmbeddingRequest
import com.google.ai.edge.localagents.rag.models.GeckoEmbeddingModel
import com.google.common.collect.ImmutableMap
import com.phoneai.convo.llm.AppSettings
import com.phoneai.convo.llm.ModelUsageStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

/** Opt-in short-term conversation retrieval backed by SQLite.
 *
 * Local EmbeddingGemma emits 768 values. A configured OpenAI-compatible cloud
 * provider keeps its native returned dimension. Every vector is normalized
 * before cosine comparison; tool/card/attachment text is never indexed.
 */
object ShortTermMemoryStore {
    private const val TAG = "PhoneAI-ShortMemory"
    const val MODEL_NAME = "EmbeddingGemma 300M"
    const val LOCAL_VECTOR_DIMENSION = 768
    const val MODEL_ASSET = "embeddinggemma/embeddinggemma-300M_seq256_mixed-precision.tflite"
    const val TOKENIZER_ASSET = "embeddinggemma/sentencepiece.model"
    private const val LOCAL_EMBEDDING_SCHEMA_ID = "embeddinggemma-retrieval-v3-dim768"
    const val MODEL_PAGE_URL = "https://huggingface.co/litert-community/embeddinggemma-300m"
    private const val MODEL_DOWNLOAD_URL =
        "https://huggingface.co/litert-community/embeddinggemma-300m/resolve/main/embeddinggemma-300M_seq256_mixed-precision.tflite?download=true"
    private const val TOKENIZER_DOWNLOAD_URL =
        "https://huggingface.co/litert-community/embeddinggemma-300m/resolve/main/sentencepiece.model?download=true"
    private const val MODEL_FILE_NAME = "embeddinggemma-300M_seq256_mixed-precision.tflite"
    private const val TOKENIZER_FILE_NAME = "sentencepiece.model"
    private const val DOWNLOAD_MARKER = ".manual_download"
    private const val MIN_MODEL_BYTES = 100_000_000L
    private const val MIN_TOKENIZER_BYTES = 1_000_000L
    private const val INITIAL_EMBEDDING_CODE_POINTS = 220
    private const val MIN_EMBEDDING_CODE_POINTS = 32
    private const val DOCUMENT_USER_CODE_POINTS = 132
    private const val DOCUMENT_ASSISTANT_CODE_POINTS = 72
    private const val DB_NAME = "short_term_memory.db"
    private const val DB_VERSION = 5

    data class SearchHit(val round: ConversationStore.TextRound, val similarity: Float)
    data class Stats(
        val indexedRounds: Int,
        val vectorDimension: Int?,
        val modelAvailable: Boolean,
        val databaseReady: Boolean,
        val modelSource: String,
        val modelBytes: Long,
        val canDeleteModel: Boolean,
    )

    private data class EmbeddingProviderConfig(
        val cloud: Boolean,
        val modelId: String,
        val baseUrl: String = "",
        val apiKey: String = "",
        val modelName: String = MODEL_NAME,
    )

    data class DownloadResult(val bytes: Long)
    data class BenchmarkResult(
        val repetitions: Int,
        val totalMs: Long,
        val averageMs: Long,
        val lastHitCount: Int,
    )

    private class DbHelper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE IF NOT EXISTS rounds(
                    id TEXT PRIMARY KEY,
                    conversation_id TEXT NOT NULL,
                    turn_id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    user_text TEXT NOT NULL,
                    assistant_text TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    embedding BLOB NOT NULL,
                    embedding_dim INTEGER NOT NULL,
                    model_id TEXT NOT NULL,
                    content_hash TEXT NOT NULL
                )""".trimIndent(),
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS rounds_conversation_idx ON rounds(conversation_id)")
            db.execSQL("CREATE INDEX IF NOT EXISTS rounds_content_hash_idx ON rounds(content_hash)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 3) {
                // v2 made content_hash globally unique. Identical text in two
                // different turns could therefore evict an already indexed
                // row and make incremental synchronization oscillate forever.
                // Preserve all existing rows while changing identity to the
                // stable conversationId + turnId primary key only.
                db.execSQL(
                    """CREATE TABLE rounds_v3(
                        id TEXT PRIMARY KEY,
                        conversation_id TEXT NOT NULL,
                        turn_id TEXT NOT NULL,
                        title TEXT NOT NULL,
                        user_text TEXT NOT NULL,
                        assistant_text TEXT NOT NULL,
                        created_at INTEGER NOT NULL,
                        embedding BLOB NOT NULL,
                        embedding_dim INTEGER NOT NULL,
                        model_id TEXT NOT NULL,
                        content_hash TEXT NOT NULL
                    )""".trimIndent(),
                )
                db.execSQL(
                    "INSERT OR REPLACE INTO rounds_v3 " +
                        "SELECT id, conversation_id, turn_id, title, user_text, assistant_text, " +
                        "created_at, embedding, embedding_dim, model_id, content_hash FROM rounds",
                )
                db.execSQL("DROP TABLE rounds")
                db.execSQL("ALTER TABLE rounds_v3 RENAME TO rounds")
                db.execSQL("CREATE INDEX IF NOT EXISTS rounds_conversation_idx ON rounds(conversation_id)")
                db.execSQL("CREATE INDEX IF NOT EXISTS rounds_content_hash_idx ON rounds(content_hash)")
            }
            if (oldVersion < 4) {
                // v4 fixes duplicate retrieval prompts and changes document
                // composition. Old vectors are not comparable to the new
                // query vectors, so force an incremental rebuild.
                db.delete("rounds", null, null)
            }
            if (oldVersion < 5) {
                // v5 stores EmbeddingGemma's complete 768-dimensional output
                // instead of the earlier truncated 384-dimensional vector.
                // Existing rows must be rebuilt because their scores are not
                // directly comparable to scores from the complete vectors.
                db.delete("rounds", null, null)
            }
        }
    }

    private val modelLock = Any()
    private val databaseMutationLock = Any()
    private val deletedConversationIds = ConcurrentHashMap.newKeySet<String>()
    private val downloadClient = OkHttpClient()
    @Volatile private var model: GeckoEmbeddingModel? = null
    @Volatile private var modelFilesKey: String? = null

    fun stats(context: Context): Stats {
        val app = context.applicationContext
        val provider = providerConfig(app)
        val localFiles = localModelFiles(app)
        val manuallyDownloaded = manualDownloadMarker(app).exists() && validModelFiles(localFiles)
        val packaged = packagedModelAvailable(app)
        val localRuntime = validModelFiles(localFiles)
        val localArtifacts = (localFiles + listOf(
            File(modelDirectory(app), "$MODEL_FILE_NAME.part"),
            File(modelDirectory(app), "$TOKENIZER_FILE_NAME.part"),
            manualDownloadMarker(app),
        )).any { it.exists() }
        val (count, indexedDimension) = DbHelper(app).let { helper ->
            try {
                helper.readableDatabase.rawQuery(
                    "SELECT COUNT(*), MAX(embedding_dim) FROM rounds WHERE model_id = ?",
                    arrayOf(provider.modelId),
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getInt(0) to cursor.getInt(1).takeIf { !cursor.isNull(1) }
                    } else {
                        0 to null
                    }
                }
            } finally {
                helper.close()
            }
        }
        return Stats(
            indexedRounds = count,
            vectorDimension = indexedDimension ?: if (provider.cloud) null else LOCAL_VECTOR_DIMENSION,
            modelAvailable = provider.cloud || localRuntime || packaged,
            databaseReady = true,
            modelSource = when {
                provider.cloud -> "云端 · ${provider.modelName}"
                manuallyDownloaded -> "手动下载"
                packaged -> "APK 内置"
                localRuntime -> "本地缓存"
                else -> "未安装"
            },
            modelBytes = if (!provider.cloud && localRuntime) localFiles.sumOf { it.length() } else 0L,
            canDeleteModel = !provider.cloud && localArtifacts,
        )
    }

    fun clear(context: Context) {
        val helper = DbHelper(context.applicationContext)
        try {
            synchronized(databaseMutationLock) {
                helper.writableDatabase.apply {
                    delete("rounds", null, null)
                    execSQL("VACUUM")
                }
            }
        } finally {
            helper.close()
        }
    }

    /** Deletes the complete vector database when the embedding provider or
     * cloud endpoint/model changes. Original conversation files are retained. */
    fun resetVectorDatabase(context: Context): Long = synchronized(databaseMutationLock) {
        deleteVectorDatabase(context.applicationContext)
    }

    /** Removes every indexed round owned by a deleted conversation. The
     * tombstone also prevents an already-running background snapshot from
     * inserting the same conversation again after this deletion returns. */
    fun deleteConversationEntries(context: Context, conversationId: String): Int {
        val app = context.applicationContext
        deletedConversationIds += conversationId
        if (!app.getDatabasePath(DB_NAME).exists()) return 0
        val helper = DbHelper(app)
        return try {
            synchronized(databaseMutationLock) {
                helper.writableDatabase.delete(
                    "rounds",
                    "conversation_id = ?",
                    arrayOf(conversationId),
                )
            }.also { deleted ->
                Log.i(TAG, "deleted $deleted indexed rounds for conversation=$conversationId")
            }
        } finally {
            helper.close()
        }
    }

    /** Downloads the gated official files using a user-provided Hugging Face
     * read token. The token is used for these requests only and is not stored. */
    suspend fun downloadModel(context: Context, accessToken: String): DownloadResult = withContext(Dispatchers.IO) {
        val token = accessToken.trim()
        require(token.isNotBlank()) { "请输入 Hugging Face Read Token" }
        val app = context.applicationContext
        val directory = modelDirectory(app).apply { mkdirs() }
        val modelPart = File(directory, "$MODEL_FILE_NAME.part")
        val tokenizerPart = File(directory, "$TOKENIZER_FILE_NAME.part")
        modelPart.delete()
        tokenizerPart.delete()
        try {
            downloadToFile(MODEL_DOWNLOAD_URL, token, modelPart)
            require(modelPart.length() >= MIN_MODEL_BYTES) { "模型文件大小异常，请确认已接受官方许可" }
            downloadToFile(TOKENIZER_DOWNLOAD_URL, token, tokenizerPart)
            require(tokenizerPart.length() >= MIN_TOKENIZER_BYTES) { "Tokenizer 文件大小异常" }
            synchronized(modelLock) {
                model = null
                modelFilesKey = null
                replaceDownloadedFile(modelPart, File(directory, MODEL_FILE_NAME))
                replaceDownloadedFile(tokenizerPart, File(directory, TOKENIZER_FILE_NAME))
                manualDownloadMarker(app).writeText("official_huggingface")
            }
            DownloadResult(File(directory, MODEL_FILE_NAME).length() + File(directory, TOKENIZER_FILE_NAME).length())
        } catch (error: Exception) {
            modelPart.delete()
            tokenizerPart.delete()
            throw error
        }
    }

    /** Removes the manually downloaded model and the complete vector database.
     * An APK-bundled model cannot be removed from the installed package. */
    fun deleteDownloadedModel(context: Context): Long {
        val app = context.applicationContext
        val marker = manualDownloadMarker(app)
        return synchronized(modelLock) {
            model = null
            modelFilesKey = null
            val files = localModelFiles(app) + listOf(
                File(modelDirectory(app), "$MODEL_FILE_NAME.part"),
                File(modelDirectory(app), "$TOKENIZER_FILE_NAME.part"),
            )
            val bytes = files.filter { it.exists() }.sumOf { it.length() }
            files.forEach { it.delete() }
            marker.delete()
            bytes + deleteVectorDatabase(app)
        }
    }

    suspend fun rebuild(
        context: Context,
        onProgress: suspend (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): Int = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val provider = providerConfig(app)
        ensureEmbeddingAvailable(app, provider)
        clear(app)
        // System process conversations (每日沉淀/长期记忆整理) are never indexed.
        val rounds = ConversationStore.listTextRounds(app)
            .filterNot { ConversationStore.isSystemConversation(it.conversationTitle) }
        onProgress(0, rounds.size)
        val helper = DbHelper(app)
        val db = helper.writableDatabase
        var inserted = 0
        try {
            rounds.forEachIndexed { index, round ->
                // Embedding is the expensive part and must not run while a
                // database write transaction is open. Keeping each insert as
                // a short autocommit lets the settings page read live stats
                // while the background rebuild continues.
                val vector = embedDocument(app, round, traceLatency = false)
                if (insertRoundUnlessDeleted(db, round, vector, provider.modelId)) inserted++
                onProgress(index + 1, rounds.size)
            }
        } finally {
            helper.close()
        }
        inserted
    }

    /** Adds only text rounds that are not already represented by their stable
     * conversationId + turnId key. A cheap count comparison avoids loading the
     * 300M model at all when the local index already covers every source round. */
    suspend fun syncMissing(
        context: Context,
        onProgress: suspend (completed: Int, total: Int) -> Unit = { _, _ -> },
    ): Int = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val provider = providerConfig(app)
        // Excluding system conversations here also purges any previously
        // indexed 长期记忆整理 rows via purgeOrphanedConversationRows below.
        val rounds = ConversationStore.listTextRounds(app)
            .filterNot { ConversationStore.isSystemConversation(it.conversationTitle) }
        val helper = DbHelper(app)
        try {
            val db = helper.writableDatabase
            purgeOrphanedConversationRows(db, rounds.mapTo(mutableSetOf()) { it.conversationId })
            purgeIncompatibleRows(db, provider.modelId)
            val indexedCount = queryIndexedRoundCount(db, provider.modelId)
            if (indexedCount >= rounds.size) {
                onProgress(0, 0)
                return@withContext 0
            }
            val indexedIds = mutableSetOf<String>()
            db.rawQuery(
                "SELECT id FROM rounds WHERE model_id = ?",
                arrayOf(provider.modelId),
            ).use { cursor ->
                while (cursor.moveToNext()) indexedIds += cursor.getString(0)
            }
            val missing = rounds.filter { round ->
                "${round.conversationId}:${round.turnId}" !in indexedIds
            }
            if (missing.isEmpty()) {
                onProgress(0, 0)
                return@withContext 0
            }
            // Delay native model initialization until after the no-op checks.
            ensureEmbeddingAvailable(app, provider)
            onProgress(0, missing.size)
            var inserted = 0
            missing.forEachIndexed { index, round ->
                val vector = embedDocument(app, round, traceLatency = false)
                if (insertRoundUnlessDeleted(db, round, vector, provider.modelId)) inserted++
                onProgress(index + 1, missing.size)
            }
            inserted
        } finally {
            helper.close()
        }
    }

    suspend fun indexCompletedTurn(context: Context, round: ConversationStore.TextRound) = withContext(Dispatchers.IO) {
        if (ConversationStore.isSystemConversation(round.conversationTitle)) return@withContext
        val app = context.applicationContext
        val provider = providerConfig(app)
        if (!embeddingAvailable(app, provider)) return@withContext
        val totalStarted = SystemClock.elapsedRealtime()
        val vector = embedDocument(app, round, traceLatency = true)
        val writeStarted = SystemClock.elapsedRealtime()
        val helper = DbHelper(app)
        try {
            insertRoundUnlessDeleted(helper.writableDatabase, round, vector, provider.modelId)
        } finally {
            helper.close()
        }
        EmbeddingLatencyTrace.record(
            app,
            "turn_index",
            SystemClock.elapsedRealtime() - totalStarted,
            "db=${SystemClock.elapsedRealtime() - writeStarted}ms turn=${round.turnId.take(8)}",
        )
    }

    suspend fun search(
        context: Context,
        currentConversationId: String?,
        queryText: String,
        recentRoundLimit: Int?,
        topK: Int,
        minSimilarity: Float,
        maxReferenceTokens: Int,
        requireAvailable: Boolean = false,
        startTime: Long? = null,
        endTime: Long? = null,
        applyReferenceBudget: Boolean = true,
    ): List<SearchHit> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val provider = providerConfig(app)
        if (queryText.isBlank()) return@withContext emptyList()
        if (!embeddingAvailable(app, provider)) {
            check(!requireAvailable) { "向量检索不可用，请在设置中配置 embedding 服务或安装本地模型。" }
            return@withContext emptyList()
        }
        val totalStarted = SystemClock.elapsedRealtime()
        val embeddingStarted = SystemClock.elapsedRealtime()
        val query = embedQuery(app, queryText)
        val embeddingMs = SystemClock.elapsedRealtime() - embeddingStarted
        val candidates = mutableListOf<SearchHit>()
        var candidateCount = 0
        val databaseStarted = SystemClock.elapsedRealtime()
        val helper = DbHelper(app)
        try {
            // Null scope/limit searches all indexed history; benchmarks may narrow the scope.
            val selectionArgs = mutableListOf(query.size.toString(), provider.modelId)
            val conversationFilter = if (currentConversationId != null) {
                selectionArgs += currentConversationId
                " AND conversation_id != ?"
            } else ""
            val timeFilter = buildString {
                startTime?.let { append(" AND created_at >= ?"); selectionArgs += it.toString() }
                endTime?.let { append(" AND created_at < ?"); selectionArgs += it.toString() }
            }
            val limitClause = if (recentRoundLimit != null) {
                selectionArgs += recentRoundLimit.coerceIn(1, 100).toString()
                " LIMIT ?"
            } else ""
            helper.readableDatabase.rawQuery(
                "SELECT conversation_id, turn_id, title, user_text, assistant_text, created_at, embedding " +
                    "FROM rounds WHERE embedding_dim = ? AND model_id = ?" +
                    conversationFilter + timeFilter + " ORDER BY created_at DESC" + limitClause,
                selectionArgs.toTypedArray(),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    candidateCount++
                    if (ConversationStore.isSystemConversation(cursor.getString(2))) continue
                    val similarity = cosine(query, fromBlob(cursor.getBlob(6)))
                    if (!similarity.isFinite() || similarity < minSimilarity) continue
                    candidates += SearchHit(
                        ConversationStore.TextRound(
                            conversationId = cursor.getString(0),
                            conversationTitle = cursor.getString(2),
                            turnId = cursor.getString(1),
                            userText = cursor.getString(3),
                            assistantText = cursor.getString(4),
                            createdAt = cursor.getLong(5),
                        ),
                        similarity,
                    )
                    // Keep memory bounded even when scanning the full history index.
                    candidates.sortByDescending { it.similarity }
                    if (candidates.size > topK.coerceIn(1, 40)) candidates.removeAt(candidates.lastIndex)
                }
            }
        } finally {
            helper.close()
        }
        val databaseMs = SystemClock.elapsedRealtime() - databaseStarted
        val maxChars = maxReferenceTokens.coerceIn(256, 8192) * 4
        val selected = candidates.asSequence()
            .filter { it.similarity >= minSimilarity }
            .sortedByDescending { it.similarity }
            .take(topK.coerceIn(1, 40))
            .toList()
            .let { selected ->
                // Fusion needs the whole ranked candidate set; bound text when serializing results.
                if (!applyReferenceBudget) return@let selected
                var used = 0
                selected.filter { hit ->
                    val size = hit.round.userText.length + hit.round.assistantText.length
                    if (used >= maxChars) false else { used += size; true }
                }
            }
        EmbeddingLatencyTrace.record(
            app,
            "memory_search",
            SystemClock.elapsedRealtime() - totalStarted,
            "queryEmbedding=${embeddingMs}ms dbCosine=${databaseMs}ms candidates=$candidateCount " +
                "floor=${"%.4f".format(minSimilarity)} hits=${selected.size}",
        )
        selected
    }

    suspend fun benchmarkSearch(
        context: Context,
        queryText: String,
        recentRoundLimit: Int?,
        topK: Int,
        minSimilarity: Float,
        maxReferenceTokens: Int,
        repetitions: Int = 5,
    ): BenchmarkResult = withContext(Dispatchers.IO) {
        val runs = repetitions.coerceIn(1, 20)
        val started = SystemClock.elapsedRealtime()
        var hitCount = 0
        repeat(runs) {
            hitCount = search(
                context = context,
                currentConversationId = "__embedding_latency_benchmark__",
                queryText = queryText,
                recentRoundLimit = recentRoundLimit,
                topK = topK,
                minSimilarity = minSimilarity,
                maxReferenceTokens = maxReferenceTokens,
            ).size
        }
        val totalMs = SystemClock.elapsedRealtime() - started
        BenchmarkResult(runs, totalMs, totalMs / runs, hitCount)
    }

    private fun insertRound(
        db: SQLiteDatabase,
        round: ConversationStore.TextRound,
        vector: FloatArray,
        modelId: String,
    ) {
        val values = android.content.ContentValues().apply {
            put("id", "${round.conversationId}:${round.turnId}")
            put("conversation_id", round.conversationId)
            put("turn_id", round.turnId)
            put("title", round.conversationTitle)
            put("user_text", round.userText)
            put("assistant_text", round.assistantText)
            put("created_at", round.createdAt)
            put("embedding", toBlob(vector))
            put("embedding_dim", vector.size)
            put("model_id", modelId)
            put("content_hash", contentHash(round))
        }
        db.insertWithOnConflict("rounds", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun insertRoundUnlessDeleted(
        db: SQLiteDatabase,
        round: ConversationStore.TextRound,
        vector: FloatArray,
        modelId: String,
    ): Boolean = synchronized(databaseMutationLock) {
        if (round.conversationId in deletedConversationIds) return@synchronized false
        // If a cloud endpoint changes its native dimension without changing
        // its configured model name, discard the incompatible prior rows.
        db.delete(
            "rounds",
            "model_id = ? AND embedding_dim != ?",
            arrayOf(modelId, vector.size.toString()),
        )
        insertRound(db, round, vector, modelId)
        true
    }

    /** Incremental sync also repairs databases left by an older build or by a
     * process interruption between conversation deletion and vector cleanup. */
    private fun purgeOrphanedConversationRows(db: SQLiteDatabase, activeConversationIds: Set<String>) {
        synchronized(databaseMutationLock) {
            val indexedConversationIds = mutableSetOf<String>()
            db.rawQuery("SELECT DISTINCT conversation_id FROM rounds", null).use { cursor ->
                while (cursor.moveToNext()) indexedConversationIds += cursor.getString(0)
            }
            (indexedConversationIds - activeConversationIds).forEach { conversationId ->
                db.delete("rounds", "conversation_id = ?", arrayOf(conversationId))
            }
        }
    }

    private fun purgeIncompatibleRows(db: SQLiteDatabase, modelId: String) {
        synchronized(databaseMutationLock) {
            db.delete(
                "rounds",
                "model_id != ?",
                arrayOf(modelId),
            )
        }
    }

    private fun queryIndexedRoundCount(db: SQLiteDatabase, modelId: String): Int =
        db.rawQuery(
            "SELECT COUNT(*) FROM rounds WHERE model_id = ?",
            arrayOf(modelId),
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }

    private fun embedDocument(
        context: Context,
        round: ConversationStore.TextRound,
        traceLatency: Boolean,
    ): FloatArray = embed(
        context,
        documentText(round),
        document = true,
        traceLatency = traceLatency,
        documentTitle = meaningfulDocumentTitle(round),
    )

    private fun embedQuery(context: Context, text: String): FloatArray =
        embed(context, text.trim(), document = false, traceLatency = true)

    private fun embed(
        context: Context,
        text: String,
        document: Boolean,
        traceLatency: Boolean,
        documentTitle: String? = null,
    ): FloatArray {
        val provider = providerConfig(context)
        if (provider.cloud) {
            return embedCloud(context, provider, text, document, traceLatency)
        }
        val totalStarted = SystemClock.elapsedRealtime()
        val modelStarted = SystemClock.elapsedRealtime()
        val embedder = ensureModel(context)
        val modelLoadMs = SystemClock.elapsedRealtime() - modelStarted
        val taskType = if (document) {
            EmbedData.TaskType.RETRIEVAL_DOCUMENT
        } else {
            EmbedData.TaskType.RETRIEVAL_QUERY
        }
        var maxCodePoints = INITIAL_EMBEDDING_CODE_POINTS
        var attempts = 0
        while (true) {
            attempts++
            val candidate = abbreviateForEmbedding(text, maxCodePoints)
            try {
                val metadata: ImmutableMap<String, Any> = documentTitle
                    ?.takeIf { document }
                    ?.let { ImmutableMap.of("title", it) }
                    ?: ImmutableMap.of()
                // TaskType is encoded separately by the LiteRT SDK. The native
                // layer adds EmbeddingGemma's task/query or title/text prompt;
                // candidate must contain only the raw query/document prose.
                val data = EmbedData.create(candidate, taskType, metadata)
                val result = embedder.getEmbeddings(EmbeddingRequest.create(listOf(data))).get()
                val raw = result.toFloatArray()
                require(raw.size >= LOCAL_VECTOR_DIMENSION) {
                    "EmbeddingGemma vector dimension ${raw.size} < $LOCAL_VECTOR_DIMENSION"
                }
                val vector = normalize(raw.copyOfRange(0, LOCAL_VECTOR_DIMENSION))
                if (traceLatency) {
                    val totalMs = SystemClock.elapsedRealtime() - totalStarted
                    EmbeddingLatencyTrace.record(
                        context,
                        if (document) "document_embedding" else "query_embedding",
                        totalMs,
                        "modelLoad=${modelLoadMs}ms inference=${(totalMs - modelLoadMs).coerceAtLeast(0)}ms " +
                            "attempts=$attempts inputChars=${candidate.length}",
                    )
                }
                return vector
            } catch (error: Throwable) {
                if (!isEmbeddingTokenLimitError(error) || maxCodePoints <= MIN_EMBEDDING_CODE_POINTS) throw error
                val nextLimit = (maxCodePoints * 3 / 4).coerceAtLeast(MIN_EMBEDDING_CODE_POINTS)
                Log.w(TAG, "Embedding input exceeded seq256; retrying with $nextLimit code points")
                maxCodePoints = nextLimit
            }
        }
    }

    private fun embedCloud(
        context: Context,
        provider: EmbeddingProviderConfig,
        text: String,
        document: Boolean,
        traceLatency: Boolean,
    ): FloatArray {
        val started = SystemClock.elapsedRealtime()
        val candidate = abbreviateForEmbedding(text, INITIAL_EMBEDDING_CODE_POINTS)
        val payload = buildJsonObject {
            put("model", provider.modelName)
            put("input", candidate)
            put("encoding_format", "float")
        }.toString()
        val request = Request.Builder()
            .url(provider.baseUrl.trimEnd('/') + "/embeddings")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Accept", "application/json")
            .apply {
                if (provider.apiKey.isNotBlank()) header("Authorization", "Bearer ${provider.apiKey}")
            }
            .build()
        val vector = downloadClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("云端 embedding 请求失败：HTTP ${response.code} ${body.take(300)}")
            }
            val root = Json.parseToJsonElement(body).jsonObject
            ModelUsageStore.record(context, root, embedding = true)
            val values = root["data"]
                ?.jsonArray
                ?.firstOrNull()
                ?.jsonObject
                ?.get("embedding")
                ?.jsonArray
                ?: error("云端 embedding 响应缺少 data[0].embedding")
            require(values.isNotEmpty()) { "云端 embedding 返回了空向量" }
            normalize(FloatArray(values.size) { index -> values[index].jsonPrimitive.content.toFloat() })
        }
        if (traceLatency) {
            EmbeddingLatencyTrace.record(
                context,
                if (document) "document_embedding_cloud" else "query_embedding_cloud",
                SystemClock.elapsedRealtime() - started,
                "provider=cloud model=${provider.modelName} dimension=${vector.size} inputChars=${candidate.length}",
            )
        }
        return vector
    }

    private fun documentText(round: ConversationStore.TextRound): String = buildString {
        append("用户：")
        append(abbreviateForEmbedding(round.userText, DOCUMENT_USER_CODE_POINTS))
        val assistant = abbreviateForEmbedding(round.assistantText, DOCUMENT_ASSISTANT_CODE_POINTS)
        if (assistant.isNotBlank()) {
            append("\n助手：")
            append(assistant)
        }
    }

    private fun meaningfulDocumentTitle(round: ConversationStore.TextRound): String? {
        val title = round.conversationTitle.trim()
        if (title.isBlank()) return null
        val normalizedTitle = title.replace(Regex("\\s+"), " ").lowercase()
        val normalizedUser = round.userText.trim().replace(Regex("\\s+"), " ").lowercase()
        if (normalizedUser.startsWith(normalizedTitle) || normalizedTitle.startsWith(normalizedUser)) return null
        return abbreviateForEmbedding(title, 64)
    }

    /** EmbeddingGemma's tokenizer is internal to the native model, so there is
     * no public token-count API. Keep a useful head and tail under a
     * conservative Unicode code-point budget, then let [embed] adapt further
     * if SentencePiece still expands the text beyond seq256. */
    private fun abbreviateForEmbedding(text: String, maxCodePoints: Int): String {
        val clean = text.trim()
        val count = clean.codePointCount(0, clean.length)
        if (count <= maxCodePoints) return clean
        val separator = "\n…\n"
        val separatorPoints = separator.codePointCount(0, separator.length)
        val contentBudget = (maxCodePoints - separatorPoints).coerceAtLeast(2)
        val headPoints = contentBudget * 2 / 3
        val tailPoints = contentBudget - headPoints
        val headEnd = clean.offsetByCodePoints(0, headPoints)
        val tailStart = clean.offsetByCodePoints(clean.length, -tailPoints)
        return clean.substring(0, headEnd).trimEnd() + separator + clean.substring(tailStart).trimStart()
    }

    private fun isEmbeddingTokenLimitError(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.any { cause ->
            val message = cause.message.orEmpty()
            "max_input_size" in message ||
                ("tokens.size()" in message && "RET_CHECK" in message)
        }

    private fun ensureModel(context: Context): GeckoEmbeddingModel {
        val key = context.filesDir.absolutePath
        model?.takeIf { modelFilesKey == key }?.let { return it }
        synchronized(modelLock) {
            model?.takeIf { modelFilesKey == key }?.let { return it }
            val (modelFile, tokenizerFile) = ensureModelFiles(context)
            val created = GeckoEmbeddingModel(modelFile.absolutePath, Optional.of(tokenizerFile.absolutePath), false)
            model = created
            modelFilesKey = key
            return created
        }
    }

    private fun ensureModelFiles(context: Context): Pair<File, File> {
        val local = localModelFiles(context)
        if (validModelFiles(local)) return local[0] to local[1]
        check(packagedModelAvailable(context)) {
            "EmbeddingGemma 模型未安装，请在设置页点击“手动下载模型”"
        }
        return copyAsset(context, MODEL_ASSET, local[0]) to copyAsset(context, TOKENIZER_ASSET, local[1])
    }

    private fun copyAsset(context: Context, path: String, target: File): File {
        if (!target.exists()) {
            target.parentFile?.mkdirs()
            context.assets.open(path).use { input -> target.outputStream().use { input.copyTo(it) } }
        }
        return target
    }

    private fun assetExists(context: Context, path: String): Boolean =
        runCatching { context.assets.open(path).close(); true }.getOrDefault(false)

    private fun packagedModelAvailable(context: Context): Boolean =
        assetExists(context, MODEL_ASSET) && assetExists(context, TOKENIZER_ASSET)

    private fun localModelAvailable(context: Context): Boolean =
        validModelFiles(localModelFiles(context)) || packagedModelAvailable(context)

    private fun embeddingAvailable(context: Context, provider: EmbeddingProviderConfig): Boolean =
        provider.cloud || localModelAvailable(context)

    private fun ensureEmbeddingAvailable(context: Context, provider: EmbeddingProviderConfig) {
        if (provider.cloud) {
            require(provider.baseUrl.isNotBlank()) { "请先设置云端 embedding 接口地址" }
            require(provider.modelName.isNotBlank()) { "请先设置云端 embedding 模型名" }
        } else {
            ensureModel(context)
        }
    }

    fun isModelAvailable(context: Context): Boolean {
        val app = context.applicationContext
        return embeddingAvailable(app, providerConfig(app))
    }

    private fun providerConfig(context: Context): EmbeddingProviderConfig {
        val settings = AppSettings(context.applicationContext)
        if (settings.shortTermMemoryEmbeddingProvider != AppSettings.EMBEDDING_PROVIDER_CLOUD) {
            return EmbeddingProviderConfig(cloud = false, modelId = LOCAL_EMBEDDING_SCHEMA_ID)
        }
        val baseUrl = settings.shortTermMemoryCloudEmbeddingBaseUrl.trim()
        val modelName = settings.shortTermMemoryCloudEmbeddingModel.trim()
        require(baseUrl.isNotBlank()) { "云端 embedding 接口地址为空" }
        require(modelName.isNotBlank()) { "云端 embedding 模型名为空" }
        val identity = MessageDigest.getInstance("SHA-256")
            .digest("$baseUrl\u0000$modelName".toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(20)
        return EmbeddingProviderConfig(
            cloud = true,
            modelId = "openai-compatible:$identity",
            baseUrl = baseUrl,
            apiKey = settings.shortTermMemoryCloudEmbeddingApiKey,
            modelName = modelName,
        )
    }

    private fun modelDirectory(context: Context): File = File(context.filesDir, "embeddinggemma")

    private fun localModelFiles(context: Context): List<File> = listOf(
        File(modelDirectory(context), MODEL_FILE_NAME),
        File(modelDirectory(context), TOKENIZER_FILE_NAME),
    )

    private fun manualDownloadMarker(context: Context): File = File(modelDirectory(context), DOWNLOAD_MARKER)

    private fun validModelFiles(files: List<File>): Boolean =
        files.size == 2 && files[0].length() >= MIN_MODEL_BYTES && files[1].length() >= MIN_TOKENIZER_BYTES

    private fun downloadToFile(url: String, token: String, destination: File) {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("User-Agent", "PhoneAI/0.1")
            .build()
        downloadClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                val reason = when (response.code) {
                    401, 403 -> "Hugging Face 授权失败，请先接受模型许可并检查 Read Token"
                    else -> "下载失败：HTTP ${response.code}"
                }
                error(reason)
            }
            val body = response.body ?: error("下载响应为空")
            destination.parentFile?.mkdirs()
            body.byteStream().use { input -> destination.outputStream().use { output -> input.copyTo(output) } }
        }
    }

    private fun replaceDownloadedFile(source: File, target: File) {
        if (target.exists() && !target.delete()) error("无法替换旧模型文件：${target.name}")
        if (!source.renameTo(target)) error("无法保存模型文件：${target.name}")
    }

    private fun deleteVectorDatabase(context: Context): Long {
        val database = context.getDatabasePath(DB_NAME)
        val relatedFiles = listOf(
            database,
            File(database.path + "-wal"),
            File(database.path + "-shm"),
            File(database.path + "-journal"),
        )
        val bytes = relatedFiles.filter { it.exists() }.sumOf { it.length() }
        context.deleteDatabase(DB_NAME)
        relatedFiles.forEach { it.delete() }
        return bytes
    }

    private fun normalize(values: FloatArray): FloatArray {
        var sum = 0.0
        values.forEach { sum += it * it }
        val norm = sqrt(sum).toFloat()
        require(norm > 0f && norm.isFinite()) { "Invalid zero/nonnumeric embedding" }
        return FloatArray(values.size) { values[it] / norm }
    }

    private fun cosine(left: FloatArray, right: FloatArray): Float {
        if (left.size != right.size || left.isEmpty()) return -1f
        var score = 0f
        for (i in left.indices) score += left[i] * right[i]
        return score
    }

    private fun toBlob(values: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { buffer.putFloat(it) }
        return buffer.array()
    }

    private fun fromBlob(bytes: ByteArray): FloatArray {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(bytes.size / 4) { buffer.float }
    }

    private fun contentHash(round: ConversationStore.TextRound): String {
        // Do not include turnId: retries/regenerations can create a new turn
        // identifier for the same prose. Such content should occupy one row.
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${round.conversationId}\u0000${round.userText}\u0000${round.assistantText}".toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}
