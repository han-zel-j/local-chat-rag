package core.rag

import com.sun.net.httpserver.HttpServer
import core.db.ChatDatabase
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RagEngineTest {

    @Test
    fun `ask filters by model and thread sends numbered excerpts and returns sources`() {
        ChatDatabase(":memory:").use { db ->
            val m1 = db.insertMessage("defense", "Jamie", "Let's meet at 2:00 PM in Room 302.", 1000L)
            val m2 = db.insertMessage("coffee", "Alex", "Try the new espresso bar.", 2000L)
            val m3 = db.insertMessage("defense", "Alex", "Wrong model chunk should be ignored.", 3000L)

            val defenseChunkId = db.insertChunk(ChatChunker.chunkMessages(listOf(m1), windowSize = 1, overlap = 0).single())
            val coffeeChunkId = db.insertChunk(ChatChunker.chunkMessages(listOf(m2), windowSize = 1, overlap = 0).single())
            val otherModelChunkId = db.insertChunk(ChatChunker.chunkMessages(listOf(m3), windowSize = 1, overlap = 0).single())

            db.saveEmbedding(defenseChunkId, floatArrayOf(1.0f, 0.0f), "nomic-embed-text")
            db.saveEmbedding(coffeeChunkId, floatArrayOf(0.95f, 0.05f), "nomic-embed-text")
            db.saveEmbedding(otherModelChunkId, floatArrayOf(1.0f, 0.0f), "other-model")

            withFakeOllama(
                embedResponse = """{"model":"nomic-embed-text","embeddings":[[1.0, 0.0]]}""",
                chatResponse = """{"model":"qwen2.5:1.5b","message":{"role":"assistant","content":"2:00 PM in Room 302 [Source 1]."},"done":true}"""
            ) { baseUrl, capturedChatBody, _, _ ->
                val engine = RagEngine(db, OllamaClient(baseUrl = baseUrl))
                val result = engine.ask("When is the meeting?", topK = 2, threadId = "defense")

                assertEquals("2:00 PM in Room 302 [Source 1].", result.answer)
                assertEquals(listOf(defenseChunkId), result.sources.map { it.chunk.id })
                assertTrue(result.sources.single().score > 0.99)

                val payload = Json.parseToJsonElement(capturedChatBody.get()!!).jsonObject
                val userContent = payload["messages"]?.jsonArray
                    ?.get(1)?.jsonObject?.get("content")?.jsonPrimitive?.content ?: ""
                assertTrue(userContent.contains("[Source 1 | Thread: defense"))
                assertTrue(userContent.contains("Room 302"))
                assertTrue(!userContent.contains("Wrong model chunk"))
                assertTrue(!userContent.contains("espresso bar"))
            }
        }
    }

    @Test
    fun `ask on empty database returns fallback message without calling Ollama`() {
        ChatDatabase(":memory:").use { db ->
            withFakeOllama(
                embedResponse = """{"model":"nomic-embed-text","embeddings":[[1.0, 0.0]]}""",
                chatResponse = """{"model":"qwen2.5:1.5b","message":{"role":"assistant","content":"unused"},"done":true}"""
            ) { baseUrl, _, embedCalls, chatCalls ->
                val engine = RagEngine(db, OllamaClient(baseUrl = baseUrl))
                val result = engine.ask("Any messages?")

                assertEquals(0, embedCalls.get())
                assertEquals(0, chatCalls.get())
                assertTrue(result.sources.isEmpty())
                assertTrue(result.answer.contains("couldn't find any relevant messages"))
            }
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_OLLAMA_TESTS", matches = "true")
    fun `live end-to-end RAG answers defense meeting question from sample-data`() {
        ChatDatabase(":memory:").use { db ->
            val ollama = OllamaClient()
            MessengerImporter.importAndIndex(sampleDataPath(), db, ollama)

            val engine = RagEngine(db, ollama)
            val result = engine.ask("What time and room is the project defense prep meeting?", topK = 2)

            assertTrue(result.sources.isNotEmpty(), "Expected at least one retrieved source.")
            assertTrue(result.answer.contains("2:00"), "Expected time in answer, got: ${result.answer}")
            assertTrue(result.answer.contains("302"), "Expected room in answer, got: ${result.answer}")
        }
    }

    private fun sampleDataPath(): Path {
        val fromCore = Path.of("..", "sample-data", "message_1.json")
        return if (Files.exists(fromCore)) fromCore else Path.of("sample-data", "message_1.json")
    }

    private fun withFakeOllama(
        embedResponse: String,
        chatResponse: String,
        block: (
            baseUrl: String,
            capturedChatBody: AtomicReference<String?>,
            embedCalls: AtomicInteger,
            chatCalls: AtomicInteger
        ) -> Unit
    ) {
        val capturedChatBody = AtomicReference<String?>(null)
        val embedCalls = AtomicInteger(0)
        val chatCalls = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/embed") { exchange ->
            embedCalls.incrementAndGet()
            exchange.requestBody.readBytes()
            val bytes = embedResponse.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/api/chat") { exchange ->
            chatCalls.incrementAndGet()
            capturedChatBody.set(exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })
            val bytes = chatResponse.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        try {
            server.start()
            block("http://127.0.0.1:${server.address.port}", capturedChatBody, embedCalls, chatCalls)
        } finally {
            server.stop(0)
        }
    }
}