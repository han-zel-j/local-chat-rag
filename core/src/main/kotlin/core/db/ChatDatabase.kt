package core.db

import core.rag.MessageChunk
import core.rag.ParsedMessage
import core.rag.StoredMessage
import kotlinx.serialization.builtins.FloatArraySerializer
import kotlinx.serialization.json.Json
import java.sql.Connection
import java.sql.DriverManager
import java.sql.Statement

data class StoredChunk(
    val id: Long,
    val threadId: String,
    val startMessageId: Long,
    val endMessageId: Long,
    val chunkText: String,
    val modelName: String
)

data class ThreadSummary(
    val threadId: String,
    val messageCount: Int,
    val chunkCount: Int,
    val firstTimestampMs: Long,
    val lastTimestampMs: Long
)

class ChatDatabase(dbPath: String = "local-chat-rag.db") : AutoCloseable {
    private val connection: Connection = DriverManager.getConnection("jdbc:sqlite:$dbPath")

    init {
        connection.createStatement().use { stmt ->
            stmt.execute("PRAGMA foreign_keys = ON;")
        }
        initSchema()
    }

    private fun initSchema() {
        val sqlStream = javaClass.getResourceAsStream("/db/schema.sql")
            ?: error("Could not find /db/schema.sql on the classpath.")

        val statements = sqlStream.bufferedReader().use { it.readText() }
            .lineSequence()
            .filterNot { it.trimStart().startsWith("--") }
            .joinToString("\n")
            .split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        connection.createStatement().use { stmt ->
            for (sql in statements) {
                stmt.execute(sql)
            }
        }
    }

    // A missing row means setup has never run. An empty string means the user skipped the name.
    fun desktopName(): String? = connection.createStatement().use { stmt ->
        stmt.executeQuery("SELECT display_name FROM desktop_profile WHERE id = 1").use {
            if (it.next()) it.getString(1) else null
        }
    }

    fun saveDesktopName(name: String) {
        connection.prepareStatement("INSERT OR REPLACE INTO desktop_profile(id, display_name) VALUES (1, ?)").use {
            it.setString(1, name)
            it.executeUpdate()
        }
    }

    internal fun deferIndex(thread: String, window: Int, overlap: Int) {
        connection.prepareStatement("INSERT OR REPLACE INTO pending_index VALUES (?, ?, ?)").use {
            it.setString(1, thread)
            it.setInt(2, window)
            it.setInt(3, overlap)
            it.executeUpdate()
        }
    }

    fun pendingIndexes(): List<Triple<String, Int, Int>> = buildList {
        connection.createStatement().use { stmt ->
            stmt.executeQuery("SELECT thread_id, window_size, overlap FROM pending_index").use { rs ->
                while (rs.next()) add(Triple(rs.getString(1), rs.getInt(2), rs.getInt(3)))
            }
        }
    }

    internal fun messageFacts(thread: String?, owner: String?, incoming: Boolean, first: Boolean,
                              window: LongRange?, limit: Int, phrase: String? = null): Pair<Long, List<StoredMessage>> {
        require(limit in 1..40)
        val filters = mutableListOf<String>()
        if (thread != null) filters.add("thread_id = ?")
        if (owner != null) filters.add(if (incoming) "sender_name <> ?" else "sender_name = ?")
        if (window != null) filters.add("timestamp_ms BETWEEN ? AND ?")
        if (phrase != null) filters.add("instr(lower(content), lower(?)) > 0")
        val where = if (filters.isEmpty()) "" else " WHERE " + filters.joinToString(" AND ")
        val order = if (first) "ASC" else "DESC"
        val sql = "SELECT id, thread_id, sender_name, content, timestamp_ms, COUNT(*) OVER () FROM messages" +
            where + " ORDER BY timestamp_ms $order, id $order LIMIT $limit"
        connection.prepareStatement(sql).use { stmt ->
            var index = 1
            listOfNotNull(thread, owner).forEach { stmt.setString(index++, it) }
            if (window != null) {
                stmt.setLong(index++, window.first)
                stmt.setLong(index++, window.last)
            }
            if (phrase != null) stmt.setString(index, phrase)
            stmt.executeQuery().use { rows ->
                val messages = mutableListOf<StoredMessage>()
                var total = 0L
                while (rows.next()) {
                    total = rows.getLong(6)
                    messages.add(StoredMessage(rows.getLong(1), rows.getString(2),
                        rows.getString(3), rows.getString(4), rows.getLong(5)))
                }
                return total to messages
            }
        }
    }

    fun insertMessage(
        threadId: String,
        senderName: String,
        content: String,
        timestampMs: Long
    ): StoredMessage {
        val sql = """
            INSERT INTO messages (thread_id, sender_name, content, timestamp_ms)
            VALUES (?, ?, ?, ?)
        """.trimIndent()

        connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).use { stmt ->
            stmt.setString(1, threadId)
            stmt.setString(2, senderName)
            stmt.setString(3, content)
            stmt.setLong(4, timestampMs)
            stmt.executeUpdate()

            stmt.generatedKeys.use { keys ->
                check(keys.next()) { "Failed to retrieve generated id for inserted message." }
                return StoredMessage(
                    id = keys.getLong(1),
                    threadId = threadId,
                    senderName = senderName,
                    content = content,
                    timestampMs = timestampMs
                )
            }
        }
    }

    fun insertMessagesIgnoreDuplicates(threadId: String, messages: List<ParsedMessage>): Int {
        if (messages.isEmpty()) return 0

        val sql = """
            INSERT OR IGNORE INTO messages (thread_id, sender_name, content, timestamp_ms)
            VALUES (?, ?, ?, ?)
        """.trimIndent()

        return inTransaction {
            var inserted = 0
            connection.prepareStatement(sql).use { stmt ->
                for (msg in messages) {
                    stmt.setString(1, threadId)
                    stmt.setString(2, msg.senderName)
                    stmt.setString(3, msg.content)
                    stmt.setLong(4, msg.timestampMs)
                    inserted += stmt.executeUpdate()
                }
            }
            inserted
        }
    }

    fun getMessagesByThread(threadId: String): List<StoredMessage> {
        val sql = """
            SELECT id, thread_id, sender_name, content, timestamp_ms
            FROM messages
            WHERE thread_id = ?
            ORDER BY timestamp_ms ASC, id ASC
        """.trimIndent()

        val messages = mutableListOf<StoredMessage>()
        connection.prepareStatement(sql).use { stmt ->
            stmt.setString(1, threadId)
            stmt.executeQuery().use { rs ->
                while (rs.next()) {
                    messages.add(
                        StoredMessage(
                            id = rs.getLong("id"),
                            threadId = rs.getString("thread_id"),
                            senderName = rs.getString("sender_name"),
                            content = rs.getString("content"),
                            timestampMs = rs.getLong("timestamp_ms")
                        )
                    )
                }
            }
        }
        return messages
    }

    fun insertChunk(chunk: MessageChunk): Long {
        val sql = """
            INSERT INTO message_chunks (thread_id, start_message_id, end_message_id, chunk_text)
            VALUES (?, ?, ?, ?)
        """.trimIndent()

        connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS).use { stmt ->
            stmt.setString(1, chunk.threadId)
            stmt.setLong(2, chunk.startMessageId)
            stmt.setLong(3, chunk.endMessageId)
            stmt.setString(4, chunk.chunkText)
            stmt.executeUpdate()

            stmt.generatedKeys.use { keys ->
                check(keys.next()) { "Failed to retrieve generated id for inserted chunk." }
                return keys.getLong(1)
            }
        }
    }

    fun saveEmbedding(chunkId: Long, embedding: FloatArray, modelName: String) {
        val sql = """
            INSERT OR REPLACE INTO chunk_embeddings (chunk_id, embedding_json, model_name)
            VALUES (?, ?, ?)
        """.trimIndent()

        val embeddingJson = Json.encodeToString(FloatArraySerializer(), embedding)
        connection.prepareStatement(sql).use { stmt ->
            stmt.setLong(1, chunkId)
            stmt.setString(2, embeddingJson)
            stmt.setString(3, modelName)
            stmt.executeUpdate()
        }
    }

    fun getIndexedChunksByThread(threadId: String): List<StoredChunk> {
        val sql = """
            SELECT c.id, c.thread_id, c.start_message_id, c.end_message_id, c.chunk_text, e.model_name
            FROM message_chunks c
            INNER JOIN chunk_embeddings e ON e.chunk_id = c.id
            WHERE c.thread_id = ?
            ORDER BY c.id ASC
        """.trimIndent()

        val chunks = mutableListOf<StoredChunk>()
        connection.prepareStatement(sql).use { stmt ->
            stmt.setString(1, threadId)
            stmt.executeQuery().use { rs ->
                while (rs.next()) {
                    chunks.add(
                        StoredChunk(
                            id = rs.getLong("id"),
                            threadId = rs.getString("thread_id"),
                            startMessageId = rs.getLong("start_message_id"),
                            endMessageId = rs.getLong("end_message_id"),
                            chunkText = rs.getString("chunk_text"),
                            modelName = rs.getString("model_name")
                        )
                    )
                }
            }
        }
        return chunks
    }

    fun replaceThreadChunksAndEmbeddings(
        threadId: String,
        chunks: List<MessageChunk>,
        embeddings: List<FloatArray>,
        modelName: String
    ) {
        require(chunks.size == embeddings.size) {
            "Chunk count (${chunks.size}) must match embedding count (${embeddings.size})."
        }

        inTransaction {
            connection.prepareStatement("DELETE FROM pending_index WHERE thread_id = ?").use {
                it.setString(1, threadId)
                it.executeUpdate()
            }
            connection.prepareStatement("DELETE FROM message_chunks WHERE thread_id = ?").use { stmt ->
                stmt.setString(1, threadId)
                stmt.executeUpdate()
            }

            val insertChunkSql = """
                INSERT INTO message_chunks (thread_id, start_message_id, end_message_id, chunk_text)
                VALUES (?, ?, ?, ?)
            """.trimIndent()
            val insertEmbeddingSql = """
                INSERT OR REPLACE INTO chunk_embeddings (chunk_id, embedding_json, model_name)
                VALUES (?, ?, ?)
            """.trimIndent()

            connection.prepareStatement(insertChunkSql, Statement.RETURN_GENERATED_KEYS).use { chunkStmt ->
                connection.prepareStatement(insertEmbeddingSql).use { embStmt ->
                    for ((chunk, vector) in chunks.zip(embeddings)) {
                        chunkStmt.setString(1, chunk.threadId)
                        chunkStmt.setLong(2, chunk.startMessageId)
                        chunkStmt.setLong(3, chunk.endMessageId)
                        chunkStmt.setString(4, chunk.chunkText)
                        chunkStmt.executeUpdate()

                        val chunkId = chunkStmt.generatedKeys.use { keys ->
                            check(keys.next()) { "Failed to retrieve generated id for inserted chunk." }
                            keys.getLong(1)
                        }

                        val embeddingJson = Json.encodeToString(FloatArraySerializer(), vector)
                        embStmt.setLong(1, chunkId)
                        embStmt.setString(2, embeddingJson)
                        embStmt.setString(3, modelName)
                        embStmt.executeUpdate()
                    }
                }
            }
        }
    }

    fun loadAllEmbeddings(): List<Pair<StoredChunk, FloatArray>> = buildList {
        forEachEmbedding(null, null) { chunk, vector -> add(chunk to vector) }
    }

    internal fun forEachEmbedding(
        model: String?,
        threadId: String?,
        consume: (StoredChunk, FloatArray) -> Unit
    ) {
        val conditions = listOfNotNull(
            model?.let { "e.model_name = ?" },
            threadId?.let { "c.thread_id = ?" }
        )
        val where = if (conditions.isEmpty()) "" else conditions.joinToString(" AND ", "WHERE ")

        val sql = """
            SELECT c.id, c.thread_id, c.start_message_id, c.end_message_id, c.chunk_text,
                   e.embedding_json, e.model_name
            FROM message_chunks c
            INNER JOIN chunk_embeddings e ON e.chunk_id = c.id
            $where
        """.trimIndent()

        connection.prepareStatement(sql).use { stmt ->
            listOfNotNull(model, threadId).forEachIndexed { i, value -> stmt.setString(i + 1, value) }
            stmt.executeQuery().use { rs ->
                while (rs.next()) {
                    val chunk = StoredChunk(
                        id = rs.getLong("id"),
                        threadId = rs.getString("thread_id"),
                        startMessageId = rs.getLong("start_message_id"),
                        endMessageId = rs.getLong("end_message_id"),
                        chunkText = rs.getString("chunk_text"),
                        modelName = rs.getString("model_name")
                    )
                    val vector = Json.decodeFromString(
                        FloatArraySerializer(),
                        rs.getString("embedding_json")
                    )
                    consume(chunk, vector)
                }
            }
        }
    }

    private fun <T> inTransaction(block: () -> T): T {
        val previousAutoCommit = connection.autoCommit
        connection.autoCommit = false
        try {
            val result = block()
            connection.commit()
            return result
        } catch (e: Throwable) {
            try {
                connection.rollback()
            } catch (rollbackError: Throwable) {
                e.addSuppressed(rollbackError)
            }
            throw e
        } finally {
            connection.autoCommit = previousAutoCommit
        }
    }
    fun listThreads(): List<ThreadSummary> {
        val sql = """
            SELECT
                m.thread_id,
                COUNT(*) AS message_count,
                (SELECT COUNT(*) FROM message_chunks c WHERE c.thread_id = m.thread_id) AS chunk_count,
                MIN(m.timestamp_ms) AS first_timestamp_ms,
                MAX(m.timestamp_ms) AS last_timestamp_ms
            FROM messages m
            GROUP BY m.thread_id
            ORDER BY last_timestamp_ms DESC
        """.trimIndent()

        val threads = mutableListOf<ThreadSummary>()
        connection.createStatement().use { stmt ->
            stmt.executeQuery(sql).use { rs ->
                while (rs.next()) {
                    threads.add(
                        ThreadSummary(
                            threadId = rs.getString("thread_id"),
                            messageCount = rs.getInt("message_count"),
                            chunkCount = rs.getInt("chunk_count"),
                            firstTimestampMs = rs.getLong("first_timestamp_ms"),
                            lastTimestampMs = rs.getLong("last_timestamp_ms")
                        )
                    )
                }
            }
        }
        return threads
    }
    override fun close() {
        connection.close()
    }
}