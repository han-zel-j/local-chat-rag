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
    fun `streamed search keeps top scores and ignores unrelated vectors`() {
        withFakeOllama("""{"embeddings":[[1,0]]}""", "{}") { url, _, embeds, _ ->
            ChatDatabase(":memory:").use { db ->
                val engine = RagEngine(db, OllamaClient(baseUrl = url))
                var timestamp = 1000L
                fun add(thread: String, model: String, vector: FloatArray): Long {
                    val msg = db.insertMessage(thread, "Alex", "sample", timestamp++)
                    val id = db.insertChunk(ChatChunker.chunkMessages(listOf(msg)).single())
                    db.saveEmbedding(id, vector, model)
                    return id
                }
                add("B", "nomic-embed-text", floatArrayOf(1f))
                add("A", "other", floatArrayOf(1f))
                assertTrue(engine.retrieve("query", threadId = "A").isEmpty())
                assertEquals(0, embeds.get())
                add("A", "nomic-embed-text", floatArrayOf(0f, 1f))
                val middle = add("A", "nomic-embed-text", floatArrayOf(1f, 1f))
                val high = add("A", "nomic-embed-text", floatArrayOf(1f, 0f))
                assertEquals(listOf(high, middle), engine.retrieve("query", 2, threadId = "A").map { it.chunk.id })
                assertEquals(high, engine.retrieve("query", minScore = 0.9, threadId = "A").single().chunk.id)
            }
        }
    }

    @Test
    fun `early model picks still cover the whole transcript without repeated greetings`() {
        val biased = """{"message":{"role":"assistant","content":"{\"lines\":[1,2,3,4]}"}}"""
        for (response in listOf(biased, "invalid")) {
            withFakeOllama("{}", response) { url, _, _, calls ->
                ChatDatabase(":memory:").use { db ->
                    val lines = MutableList(20) { "wn" }
                    lines[0] = "Kumusta!"
                    lines[1] = "OK"
                    lines[2] = "Did you get home?"
                    lines[3] = "DID YOU GET HOME..."
                    lines[8] = "Kumain kami sa bayan."
                    lines[16] = "I walked to the boarding house."
                    lines.forEachIndexed { i, text ->
                        db.insertMessage("Alex_1", if (i == 8) "Alex" else "Me", text, 1000L + i)
                    }
                    val engine = RagEngine(db, OllamaClient(baseUrl = url), clock = java.time.Clock.systemUTC())
                    for (question in listOf("What did we discuss with Alex", "Ano ang pinag-usapan namin ni Alex")) {
                        val result = engine.ask("$question 1970-01-01")
                        val quotes = result.answer.lines().filter { "[Source " in it }
                        assertEquals(3, quotes.size)
                        assertTrue(quotes[0].endsWith("Did you get home? [Source 1]"))
                        assertTrue(quotes[1].endsWith("Alex: Kumain kami sa bayan. [Source 2]"))
                        assertTrue(quotes[2].endsWith("I walked to the boarding house. [Source 4]"))
                        assertEquals(4, result.sources.size)
                    }
                    assertEquals(2, calls.get())
                }
            }
        }
    }

    @Test
    fun `summary isolates a day and thread and includes earlier messages beyond preview`() {
        withFakeOllama("{}", """{"message":{"role":"assistant","content":"{\"lines\":[19,1,6]}"},"done":true}""") { url, body, embeds, chats ->
            ChatDatabase(":memory:").use { db ->
                val engine = RagEngine(db, OllamaClient(baseUrl = url), clock = java.time.Clock.fixed(
                    java.time.Instant.parse("2026-12-20T00:00:00Z"), java.time.ZoneOffset.UTC))
                val start = java.time.Instant.parse("2026-12-19T00:00:00Z").toEpochMilli()
                repeat(20) { db.insertMessage("JD_26", "JD", "lunch-$it", start + it) }
                db.insertMessage("Other", "Alex", "outside", start)
                db.insertMessage("JD_26", "JD", "otherday", start - 1)
                val answer = engine.ask("Ano ang pinag-usapan namin ni JD kahapon?")
                assertTrue("Mahahalagang mensahe" in answer.answer)
                assertTrue("lunch-0 [Source 1]" in answer.answer)
                assertTrue("lunch-5 [Source 2]" in answer.answer)
                assertTrue("lunch-18 [Source 4]" in answer.answer)
                assertTrue(answer.answer.indexOf("lunch-0") < answer.answer.indexOf("lunch-18"))
                assertEquals(4, answer.sources.size)
                val request = body.get().orEmpty()
                assertEquals("60s", Json.parseToJsonElement(request).jsonObject["keep_alive"]?.jsonPrimitive?.content)
                assertTrue("Filipino" in request && "lunch-0" in request && "lunch-19" in request)
                assertTrue("outside" !in request && "otherday" !in request)
                engine.ask("What did we discuss yesterday?")
                engine.ask("What did we discuss with JD yesterday?", threadId = "Other")
                engine.ask("Show messages with JD yesterday")
                assertEquals(1, chats.get())
                assertEquals(0, embeds.get())
            }
        }
    }

    @Test
    fun `bad summary references and malformed responses fall back to excerpts`() {
        for (response in listOf("invalid", """{"message":{"role":"assistant","content":"{\"lines\":[9]}"},"done":true}""",
            """{"message":{"role":"assistant","content":"{\"lines\":[1,1]}"},"done":true}""",
            """{"message":{"role":"assistant","content":"{\"lines\":[1],\"summary\":\"Wrong flight\"}"},"done":true}""")) {
            withFakeOllama("{}", response) { url, _, _, _ ->
                ChatDatabase(":memory:").use { db ->
                    db.insertMessage("JD_26", "JD", "Original", 1000)
                    val engine = RagEngine(db, OllamaClient(baseUrl = url), clock = java.time.Clock.systemUTC())
                    val single = engine.ask("What did we discuss with JD on 1970-01-01?")
                    assertTrue("1 message\n" in single.answer && "excerpts" !in single.answer)
                    db.insertMessage("JD_26", "Alex", "Second", 2000)
                    val answer = engine.ask("What did we discuss with JD on 1970-01-01?")
                    assertTrue((if (response == "invalid" || "Wrong" in response) "unreadable" else "invalid source") in answer.answer)
                    assertTrue("Original" in answer.answer && "Wrong" !in answer.answer)
                    assertEquals(1, answer.sources.size)
                }
            }
        }
    }

    @Test
    fun `unsupported answer with real citation is replaced by the original messages`() {
        withFakeOllama("""{"embeddings":[[1,0]]}""",
            """{"message":{"role":"assistant","content":"They booked a flight [Source 1]."}}""") { url, _, _, _ ->
            ChatDatabase(":memory:").use { db ->
                val msg = db.insertMessage("Test", "Alex", "Walked home", 1000)
                val id = db.insertChunk(ChatChunker.chunkMessages(listOf(msg)).single())
                db.saveEmbedding(id, floatArrayOf(1f, 0f), "nomic-embed-text")
                val result = RagEngine(db, OllamaClient(baseUrl = url)).ask("How did Alex get home?")
                assertTrue("flight" !in result.answer && "Walked home" in result.answer)
                assertTrue("No verified answer" in result.answer)
            }
        }
    }

    @Test
    fun `dated queries use local midnight and preserve sender and thread filters`() {
        ChatDatabase(":memory:").use { db ->
            val now = java.time.Instant.parse("2026-12-19T16:00:00Z")
            val clock = java.time.Clock.fixed(now, java.time.ZoneId.of("Asia/Manila"))
            val engine = RagEngine(db, OllamaClient(), ownerName = "Me", clock = clock)
            val end = now.toEpochMilli()
            db.insertMessage("JD_1", "Me", "start", end - 86400000)
            db.insertMessage("JD_1", "JD", "reply", end - 1)
            db.insertMessage("JD_1", "Me", "today", end)
            db.insertMessage("Other", "Me", "outside", end - 2)
            fun ask(q: String) = engine.ask(q).answer
            assertTrue(ask("How many messages did I send to JD yesterday?").endsWith(": 1"))
            assertTrue(ask("Latest chat with JD on 2026-12-19").endsWith("JD: reply"))
            assertTrue(ask("Latest chat with JD today").endsWith("Me: today"))
            assertTrue(ask("Ilang mensahe ang ipinadala ko kahapon?").endsWith(": 2"))
            val lines = ask("Show messages with JD yesterday")
            assertTrue("start" in lines && "reply" in lines && "outside" !in lines && "today" !in lines)
            assertTrue(ask("Latest chat with JD on 2026-02-30").contains("valid date"))
            assertTrue(ask("Latest chat with JD on 2026-02-01").startsWith("No matching"))
        }
    }

    @Test
    fun `latest chat includes replies and never crosses threads`() {
        ChatDatabase(":memory:").use { db ->
            val engine = RagEngine(db, OllamaClient(), ownerName = "Me")
            db.insertMessage("JD Example_26", "JD", "reply", 3000)
            db.insertMessage("JD Example_26", "Me", "question", 2000)
            db.insertMessage("Other", "Other", "unrelated", 4000)
            assertTrue(engine.ask("What's My latest chat with JD").answer.endsWith("JD: reply"))
            assertTrue(engine.ask("What's my latest message with JD?").answer.endsWith("Me: question"))
            assertTrue(engine.ask("Last conversation with JD").answer.endsWith("JD: reply"))
            assertTrue(engine.ask("Latest chat with JD", threadId = "Other").answer.contains("does not match"))
        }
    }

    @Test
    fun `facts respect chronology owner and selected scope without Ollama`() {
        ChatDatabase(":memory:").use { db ->
            val engine = RagEngine(db, OllamaClient(), ownerName = "Me")
            db.insertMessage("Alex Smith_1", "Alex", "incoming", 4000)
            db.insertMessage("Alex Smith_1", "Me", "new", 3000)
            db.insertMessage("Alex Smith_1", "Me", "old", 1000)
            db.insertMessage("Other", "Me", "outside", 5000)
            assertTrue(engine.ask("What's my latest message with Alex?").answer.endsWith("Me: new"))
            assertTrue(engine.ask("My first message").answer.endsWith("Me: old"))
            assertTrue(engine.ask("Who messaged me first?").answer.endsWith("Alex: incoming"))
            assertTrue(engine.ask("How many messages did I send?", threadId = "Alex Smith_1").answer.endsWith(": 2"))
            assertTrue(engine.ask("Ano ang huli niyang sinabi?", threadId = "Alex Smith_1").answer.endsWith("Alex: incoming"))
            db.insertMessage("Alex King_2", "Me", "ambiguous", 6000)
            assertTrue(engine.ask("My latest message with Alex").answer.startsWith("Select"))
            assertTrue(engine.ask("My latest message with Alex", threadId = "Other").answer.contains("does not match"))
        }
    }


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