package core.rag

import com.sun.net.httpserver.HttpServer
import core.db.ChatDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MessengerImporterTest {
    @Test
    fun `secure export without threadName preserves text and ignores unsent messages`() {
        val thread = MessengerImporter.parseJson("""
            {"participants":["Alex","Jamie"],"messages":[
              {"senderName":"Alex","timestamp":20,"text":"Hello"},
              {"senderName":"Jamie","timestamp":10,"text":"Hidden","isUnsent":true}
            ]}
        """, fallbackTitle = "Example")
        assertEquals("Example", thread.threadId)
        assertEquals(listOf("Alex", "Jamie"), thread.participants)
        assertEquals(listOf(ParsedMessage("Alex", 20L, "Hello")), thread.messages)
    }

    @Test
    fun `standard messages with string and object participants retain thread path`() {
        val thread = MessengerImporter.parseJson("""
            {"participants":["Alex",{"name":"Jamie"}],"thread_path":"inbox/demo",
             "messages":[{"sender_name":"Jamie","timestamp_ms":42,"content":"Hi"}]}
        """)
        assertEquals("inbox/demo", thread.threadId)
        assertEquals(listOf("Alex", "Jamie"), thread.participants)
        assertEquals("Hi", thread.messages.single().content)
    }

    @Test
    fun `invalid secure text cannot create a timestamp zero message`() {
        assertFailsWith<IllegalArgumentException> {
            MessengerImporter.parseJson("""{"threadName":"Test","messages":[{"senderName":"Alex","text":"Hi"}]}""")
        }
    }

    @Test
    fun `parseFile loads sample-data message_1 json cleanly`() {
        val thread = MessengerImporter.parseFile(sampleDataPath())

        assertEquals("Project Defense Group", thread.title)
        assertEquals("Project Defense Group", thread.threadId)
        assertEquals(listOf("Alex", "Jamie"), thread.participants)
        assertEquals(4, thread.messages.size)
        assertTrue(thread.messages.first().content.contains("project defense prep"))
        assertTrue(thread.messages.last().content.contains("SQLite"))
    }

    @Test
    fun `parseJson sorts by timestamp uses thread_path skips empty content ignores unknown keys and fixes Meta UTF-8`() {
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
              "thread_path": "inbox/cafeplan_12345",
              "is_still_participant": true
            }
        """.trimIndent()

        val thread = MessengerImporter.parseJson(raw)

        assertEquals("Café Plan", thread.title)
        assertEquals("inbox/cafeplan_12345", thread.threadId)
        assertEquals(listOf("José", "Jamie"), thread.participants)
        assertEquals(2, thread.messages.size)
        assertEquals("Normal text ☕", thread.messages[0].content)
        assertEquals("José", thread.messages[1].senderName)
        assertEquals("See you at the café!", thread.messages[1].content)
    }

    @Test
    fun `importPath merges numbered message files numerically and separates thread folders`(@TempDir tempDir: Path) {
        val chatA = Files.createDirectories(tempDir.resolve("inbox/chat_a"))
        val chatB = Files.createDirectories(tempDir.resolve("inbox/chat_b"))

        Files.writeString(
            chatA.resolve("message_1.json"),
            """
            {
              "thread_path": "inbox/chat_a",
              "title": "Chat A",
              "participants": [{ "name": "Alex" }],
              "messages": [{ "sender_name": "Alex", "timestamp_ms": 3000, "content": "Part 1 (newest)" }]
            }
            """.trimIndent()
        )
        Files.writeString(
            chatA.resolve("message_2.json"),
            """
            {
              "thread_path": "inbox/chat_a",
              "title": "Chat A",
              "participants": [{ "name": "Jamie" }],
              "messages": [{ "sender_name": "Jamie", "timestamp_ms": 2000, "content": "Part 2 (middle)" }]
            }
            """.trimIndent()
        )
        Files.writeString(
            chatA.resolve("message_10.json"),
            """
            {
              "thread_path": "inbox/chat_a",
              "title": "Chat A",
              "participants": [{ "name": "Alex" }],
              "messages": [{ "sender_name": "Alex", "timestamp_ms": 1000, "content": "Part 10 (oldest)" }]
            }
            """.trimIndent()
        )
        Files.writeString(
            chatB.resolve("message_1.json"),
            """
            {
              "thread_path": "inbox/chat_b",
              "title": "Chat B",
              "participants": [{ "name": "Sam" }],
              "messages": [{ "sender_name": "Sam", "timestamp_ms": 500, "content": "Separate thread" }]
            }
            """.trimIndent()
        )

        val discovered = MessengerImporter.discoverThreadFileGroups(tempDir.resolve("inbox"))
        assertEquals(2, discovered.size)
        assertEquals(
            listOf("message_1.json", "message_2.json", "message_10.json"),
            discovered.first().map { it.fileName.toString() }
        )

        withFakeEmbedServer { baseUrl, _, _ ->
            ChatDatabase(":memory:").use { db ->
                val results = MessengerImporter.importPath(
                    path = tempDir.resolve("inbox"),
                    db = db,
                    ollamaClient = OllamaClient(baseUrl = baseUrl),
                    windowSize = 2,
                    overlap = 0
                )

                assertEquals(listOf("inbox/chat_a", "inbox/chat_b"), results.map { it.threadId })
                assertEquals(
                    listOf("Part 10 (oldest)", "Part 2 (middle)", "Part 1 (newest)"),
                    db.getMessagesByThread("inbox/chat_a").map { it.content }
                )
                assertEquals(1, db.getMessagesByThread("inbox/chat_b").size)
            }
        }
    }

    @Test
    fun `re-importing unchanged file skips re-embedding and adding new messages reindexes atomically`(@TempDir tempDir: Path) {
        val jsonFile = tempDir.resolve("message_1.json")
        Files.writeString(
            jsonFile,
            """
            {
              "thread_path": "inbox/dedup_test",
              "title": "Dedup Test",
              "participants": [{ "name": "Alex" }],
              "messages": [
                { "sender_name": "Alex", "timestamp_ms": 1000, "content": "First" },
                { "sender_name": "Alex", "timestamp_ms": 2000, "content": "Second" }
              ]
            }
            """.trimIndent()
        )

        withFakeEmbedServer { baseUrl, embedCalls, _ ->
            ChatDatabase(":memory:").use { db ->
                val client = OllamaClient(baseUrl = baseUrl)

                val first = MessengerImporter.importAndIndex(jsonFile, db, client, windowSize = 2, overlap = 0)
                assertEquals(2, first.newMessageCount)
                assertEquals(2, first.messageCount)
                assertEquals(1, first.chunkCount)
                assertEquals(1, first.embeddingCount)
                assertFalse(first.skippedReindex)
                assertEquals(1, embedCalls.get())

                val second = MessengerImporter.importAndIndex(jsonFile, db, client, windowSize = 2, overlap = 0)
                assertEquals(0, second.newMessageCount)
                assertEquals(2, second.messageCount)
                assertEquals(1, second.chunkCount)
                assertEquals(0, second.embeddingCount)
                assertTrue(second.skippedReindex)
                assertEquals(1, embedCalls.get())

                Files.writeString(
                    jsonFile,
                    """
                    {
                      "thread_path": "inbox/dedup_test",
                      "title": "Dedup Test",
                      "participants": [{ "name": "Alex" }],
                      "messages": [
                        { "sender_name": "Alex", "timestamp_ms": 1000, "content": "First" },
                        { "sender_name": "Alex", "timestamp_ms": 2000, "content": "Second" },
                        { "sender_name": "Alex", "timestamp_ms": 3000, "content": "Third" }
                      ]
                    }
                    """.trimIndent()
                )

                val third = MessengerImporter.importAndIndex(jsonFile, db, client, windowSize = 2, overlap = 0)
                assertEquals(1, third.newMessageCount)
                assertEquals(3, third.messageCount)
                assertEquals(2, third.chunkCount)
                assertEquals(2, third.embeddingCount)
                assertFalse(third.skippedReindex)
                assertEquals(2, embedCalls.get())
                assertEquals(2, db.loadAllEmbeddings().size)
            }
        }
    }

    @Test
    fun `failed embedding during reindex preserves old chunks and recovers on next run`(@TempDir tempDir: Path) {
        val jsonFile = tempDir.resolve("message_1.json")
        Files.writeString(
            jsonFile,
            """
            {
              "thread_path": "inbox/recovery_test",
              "title": "Recovery Test",
              "participants": [{ "name": "Alex" }],
              "messages": [
                { "sender_name": "Alex", "timestamp_ms": 1000, "content": "First" },
                { "sender_name": "Alex", "timestamp_ms": 2000, "content": "Second" }
              ]
            }
            """.trimIndent()
        )

        withFakeEmbedServer { baseUrl, _, statusCode ->
            ChatDatabase(":memory:").use { db ->
                val client = OllamaClient(baseUrl = baseUrl)

                val initial = MessengerImporter.importAndIndex(jsonFile, db, client, windowSize = 2, overlap = 0)
                assertEquals(1, initial.chunkCount)

                Files.writeString(
                    jsonFile,
                    """
                    {
                      "thread_path": "inbox/recovery_test",
                      "title": "Recovery Test",
                      "participants": [{ "name": "Alex" }],
                      "messages": [
                        { "sender_name": "Alex", "timestamp_ms": 1000, "content": "First" },
                        { "sender_name": "Alex", "timestamp_ms": 2000, "content": "Second" },
                        { "sender_name": "Alex", "timestamp_ms": 3000, "content": "Third" }
                      ]
                    }
                    """.trimIndent()
                )

                statusCode.set(500)
                assertFailsWith<IllegalStateException> {
                    MessengerImporter.importAndIndex(jsonFile, db, client, windowSize = 2, overlap = 0)
                }

                val preserved = db.loadAllEmbeddings()
                assertEquals(1, preserved.size)
                assertTrue(preserved.single().first.chunkText.contains("First"))
                assertFalse(preserved.single().first.chunkText.contains("Third"))

                statusCode.set(200)
                val recovered = MessengerImporter.importAndIndex(jsonFile, db, client, windowSize = 2, overlap = 0)
                assertEquals(0, recovered.newMessageCount)
                assertEquals(3, recovered.messageCount)
                assertEquals(2, recovered.chunkCount)
                assertFalse(recovered.skippedReindex)
                assertTrue(db.loadAllEmbeddings().any { it.first.chunkText.contains("Third") })
            }
        }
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

    private fun withFakeEmbedServer(
        block: (baseUrl: String, embedCalls: AtomicInteger, statusCode: AtomicInteger) -> Unit
    ) {
        val embedCalls = AtomicInteger(0)
        val statusCode = AtomicInteger(200)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/embed") { exchange ->
            embedCalls.incrementAndGet()
            val requestBody = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val code = statusCode.get()

            val responseBody = if (code in 200..299) {
                val inputCount = Json.parseToJsonElement(requestBody)
                    .jsonObject["input"]?.jsonArray?.size ?: 0
                val vectors = List(inputCount) { "[1.0, 0.0]" }.joinToString(",")
                """{"model":"nomic-embed-text","embeddings":[$vectors]}"""
            } else {
                """{"error":"simulated server error"}"""
            }

            val bytes = responseBody.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(code, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        try {
            server.start()
            block("http://127.0.0.1:${server.address.port}", embedCalls, statusCode)
        } finally {
            server.stop(0)
        }
    }
}
