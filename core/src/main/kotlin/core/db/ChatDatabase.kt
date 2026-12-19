package core.db

import core.rag.MessageChunk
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

    fun loadAllEmbeddings(): List<Pair<StoredChunk, FloatArray>> {
        val sql = """
            SELECT c.id, c.thread_id, c.start_message_id, c.end_message_id, c.chunk_text,
                   e.embedding_json, e.model_name
            FROM message_chunks c
            INNER JOIN chunk_embeddings e ON e.chunk_id = c.id
        """.trimIndent()

        val results = mutableListOf<Pair<StoredChunk, FloatArray>>()
        connection.createStatement().use { stmt ->
            stmt.executeQuery(sql).use { rs ->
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
                    results.add(chunk to vector)
                }
            }
        }
        return results
    }

    override fun close() {
        connection.close()
    }
}