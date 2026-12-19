package core.rag

import core.db.ChatDatabase
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MessengerImporterTest {

    @Test
    fun `parseFile loads sample-data message_1 json cleanly`() {
        val thread = MessengerImporter.parseFile(sampleDataPath())

        assertEquals("Project Defense Group", thread.title)
        assertEquals(listOf("Alex", "Jamie"), thread.participants)
        assertEquals(4, thread.messages.size)
        assertTrue(thread.messages.first().content.contains("project defense prep"))
        assertTrue(thread.messages.last().content.contains("SQLite"))
    }

    @Test
    fun `parseJson sorts by timestamp skips empty content ignores unknown keys and fixes Meta UTF-8`() {
        val raw = """
            {
              "participants": [{ "name": "Jos\u00c3\u00a9" }, { "name": "Jamie" }],
              "messages": [
                {
                  "sender_name": "Jamie",
                  "timestamp_ms": 2000,
                  "photos": [{ "uri": "photo.jpg" }],
                  "reactions": [{ "reaction": "ok", "actor": "Jos\u00c3\u00a9" }]
                },
                {
                  "sender_name": "Jos\u00c3\u00a9",
                  "timestamp_ms": 3000,
                  "content": "See you at the caf\u00c3\u00a9!"
                },
                {
                  "sender_name": "Jamie",
                  "timestamp_ms": 1000,
                  "content": "Normal text \u2615"
                }
              ],
              "title": "Caf\u00c3\u00a9 Plan",
              "is_still_participant": true
            }
        """.trimIndent()

        val thread = MessengerImporter.parseJson(raw)

        assertEquals("Café Plan", thread.title)
        assertEquals(listOf("José", "Jamie"), thread.participants)
        assertEquals(2, thread.messages.size)
        assertEquals("Normal text ☕", thread.messages[0].content)
        assertEquals("José", thread.messages[1].senderName)
        assertEquals("See you at the café!", thread.messages[1].content)
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_OLLAMA_TESTS", matches = "true")
    fun `live end-to-end import chunk embed and search finds Room 302`() {
        ChatDatabase(":memory:").use { db ->
            val ollama = OllamaClient()
            val result = MessengerImporter.importAndIndex(sampleDataPath(), db, ollama)

            assertEquals("Project Defense Group", result.threadId)
            assertEquals(4, result.messageCount)
            assertTrue(result.chunkCount >= 1)
            assertEquals(result.chunkCount, result.embeddingCount)

            val queryVec = ollama.embedQuery("What time and room is the project defense prep meeting?")
            val (bestChunk, score) = VectorMath.findTopK(queryVec, db.loadAllEmbeddings(), k = 1).single()

            assertTrue(bestChunk.chunkText.contains("Room 302"), "Got chunk:\n${bestChunk.chunkText}")
            assertTrue(bestChunk.chunkText.contains("2:00 PM"), "Got chunk:\n${bestChunk.chunkText}")
            assertTrue(score > 0.0, "Expected positive similarity score, got $score")
        }
    }

    private fun sampleDataPath(): Path {
        val fromCore = Path.of("..", "sample-data", "message_1.json")
        return if (Files.exists(fromCore)) fromCore else Path.of("sample-data", "message_1.json")
    }
}