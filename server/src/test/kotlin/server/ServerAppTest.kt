package server

import com.sun.net.httpserver.HttpServer
import core.db.ChatDatabase
import core.rag.OllamaClient
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ServerAppTest {
    @Test
    fun `new profile supports skip and later opt in without losing messages`(@TempDir dir: Path) {
        val path = dir.resolve("fresh profile.db").toString()
        ChatDatabase(path).use { db ->
            assertEquals(null, db.desktopName())
            assertTrue(db.listThreads().isEmpty())
            testApplication {
                application { configureRagServer(db, OllamaClient(baseUrl = "http://127.0.0.1:1"), path) }
                suspend fun readName(): String {
                    val response = client.get("/profile") { headers.append("X-Local-Chat", "desktop") }
                    assertEquals("no-store", response.headers["Cache-Control"])
                    return json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("displayName").jsonPrimitive.content
                }
                assertEquals(HttpStatusCode.BadRequest, client.get("/profile").status)
                suspend fun save(name: String) = client.post("/profile") {
                    headers.append("X-Local-Chat", "desktop")
                    setBody(name)
                }.status
                suspend fun sent() = client.post("/ask") {
                    setBody("""{"question":"How many messages did I send?","searchOnly":true}""")
                }.bodyAsText()
                assertEquals(HttpStatusCode.BadRequest, client.post("/profile") { setBody("bad") }.status)
                assertEquals(HttpStatusCode.OK, save(""))
                assertEquals("", readName())
                assertTrue("Profile" in sent())
                assertFalse(json.parseToJsonElement(client.get("/health").bodyAsText()).jsonObject.getValue("needsSetup").jsonPrimitive.boolean)
                db.insertMessage("test", "Alex", "one", 1000L)
                db.insertMessage("test", "Jamie", "two", 2000L)
                assertEquals(HttpStatusCode.OK, save(" Alex "))
                assertEquals("Alex", readName())
                assertTrue("all chats: 1" in sent())
            }
        }
        ChatDatabase(path).use { db ->
            assertEquals("Alex", db.desktopName())
            testApplication {
                application { configureRagServer(db, OllamaClient(), path) }
                val result = client.get("/profile") { headers.append("X-Local-Chat", "desktop") }
                assertEquals("Alex", json.parseToJsonElement(result.bodyAsText()).jsonObject.getValue("displayName").jsonPrimitive.content)
                assertFalse("Alex" in client.get("/health").bodyAsText())
            }
            assertEquals(2, db.listThreads().single().messageCount)
        }
    }

    @Test
    fun `offline imports survive restart and resume without the original file`(@TempDir dir: Path) {
        val file = dir.resolve("sample.json")
        Files.writeString(file, """{"thread_path":"JD_26","messages":[
            {"sender_name":"JD","timestamp_ms":1000,"content":"Meet at 50% Cafe"},
            {"sender_name":"Alex","timestamp_ms":2000,"content":"Sounds good"}]}""")
        val path = dir.resolve("test.db").toString()
        val offline = OllamaClient(baseUrl = "http://127.0.0.1:1")
        ChatDatabase(path).use { db ->
            testApplication {
                application { configureRagServer(db, offline, path) }
                val result = client.post("/import") {
                    setBody(json.encodeToString(ImportRequest.serializer(), ImportRequest(file.toString())))
                }
                assertEquals(HttpStatusCode.OK, result.status)
                assertEquals(1, json.parseToJsonElement(result.bodyAsText()).jsonObject.getValue("deferred").jsonPrimitive.int)
                val engine = core.rag.RagEngine(db, offline, clock = java.time.Clock.systemUTC())
                assertTrue("50% Cafe" in engine.ask("search: 50% cafe").answer)
                assertTrue("No matches" in engine.ask("search: Cafe", threadId = "other").answer)
                assertTrue("AI is off" in engine.ask("What did we discuss with JD on 1970-01-01?", searchOnly = true).answer)
                assertTrue("total" in engine.ask("How many messages?", searchOnly = true).answer)
            }
        }
        withFakeOllama { url ->
            ChatDatabase(path).use { db ->
                testApplication {
                    val online = OllamaClient(baseUrl = url)
                    application { configureRagServer(db, online, path) }
                    assertEquals(1, db.pendingIndexes().size)
                    assertEquals(HttpStatusCode.OK, client.post("/index-pending") {
                        headers.append("X-Local-Chat", "desktop")
                    }.status)
                    assertTrue(db.pendingIndexes().isEmpty())
                    assertEquals(2, db.listThreads().single().messageCount)
                    assertTrue(db.loadAllEmbeddings().isNotEmpty())
                    val q = core.rag.RagEngine(db, offline).ask("Cafe")
                    assertTrue("AI unavailable" in q.answer && "50% Cafe" in q.answer)
                    val response = client.post("/ask") { setBody("""{"question":"Cafe","searchOnly":true}""") }
                    assertTrue("AI is off" in response.bodyAsText())
                    val recovered = core.rag.RagEngine(db, online).ask("Where?")
                    assertTrue("Room 302" !in recovered.answer && "50% Cafe" in recovered.answer)
                    assertTrue(recovered.sources.isNotEmpty())
                }
            }
        }
    }

    @Test
    fun `model picker filters, switches, and restores only local chat models`(@TempDir dir: Path) {
        val fake = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        fake.createContext("/api/") { call ->
            val body = call.requestBody.bufferedReader().readText()
            val response = when {
                call.requestURI.path == "/api/tags" -> """{"models":[{"name":"local","size":100},{"name":"embed","size":20},{"name":"remote","size":50}]}"""
                "embed" in body -> """{"capabilities":["embedding"]}"""
                "remote" in body -> """{"remote_host":"example","capabilities":["completion"]}"""
                else -> """{"capabilities":["completion"]}"""
            }.toByteArray()
            call.sendResponseHeaders(200, response.size.toLong())
            call.responseBody.use { it.write(response) }
        }
        fake.start()
        try {
            val path = dir.resolve("model.txt")
            val url = "http://127.0.0.1:${fake.address.port}"
            val ollama = OllamaClient(baseUrl = url)
            ChatDatabase(":memory:").use { db ->
                testApplication {
                    application { configureRagServer(db, ollama, ":memory:", path) }
                    val menu = json.decodeFromString(ModelMenu.serializer(), client.get("/models").bodyAsText())
                    assertEquals(listOf("local"), menu.models.map { it.name })
                    assertEquals(200L, modelBudget(1000, 4))
                    assertEquals(333L, modelBudget(1000, 8))
                    suspend fun select(name: String) = client.post("/models") {
                        headers.append("X-Local-Chat", "desktop")
                        setBody(name)
                    }.status
                    assertEquals(HttpStatusCode.OK, select("local"))
                    assertEquals(HttpStatusCode.BadRequest, select("remote"))
                    assertEquals(HttpStatusCode.BadRequest, select("missing"))
                    assertEquals("local", ollama.chatModel)
                    assertEquals("nomic-embed-text", ollama.model)
                    val restarted = OllamaClient(baseUrl = url)
                    ModelSettings(path).restore(restarted)
                    assertEquals("local", restarted.chatModel)
                }
            }
        } finally { fake.stop(0) }
    }

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `health returns ok and empty db returns no threads`() {
        ChatDatabase(":memory:").use { db ->
            testApplication {
                val ollama = OllamaClient(baseUrl = "http://127.0.0.1:1")
                application {
                    configureRagServer(db = db, ollamaClient = ollama, dbPath = ":memory:")
                }

                val health = client.get("/health")
                assertEquals(HttpStatusCode.OK, health.status)
                val healthJson = json.parseToJsonElement(health.bodyAsText()).jsonObject
                assertEquals("ok", healthJson["status"]?.jsonPrimitive?.content)
                assertEquals("nomic-embed-text", healthJson["embedModel"]?.jsonPrimitive?.content)
                assertEquals("qwen2.5:1.5b", healthJson["chatModel"]?.jsonPrimitive?.content)

                val threads = client.get("/threads")
                assertEquals(HttpStatusCode.OK, threads.status)
                assertEquals(0, json.parseToJsonElement(threads.bodyAsText()).jsonArray.size)
            }
        }
    }

    @Test
    fun `import threads and ask work end to end against fake Ollama`(@TempDir tempDir: Path) {
        val jsonFile = tempDir.resolve("message_1.json")
        Files.writeString(
            jsonFile,
            """
            {
              "thread_path": "inbox/defense_team",
              "title": "Project Defense Group",
              "participants": [{ "name": "Alex" }, { "name": "Jamie" }],
              "messages": [
                { "sender_name": "Alex", "timestamp_ms": 1000, "content": "When is our defense prep?" },
                { "sender_name": "Jamie", "timestamp_ms": 2000, "content": "Let's meet at 2:00 PM in Room 302." }
              ]
            }
            """.trimIndent()
        )

        withFakeOllama { baseUrl ->
            ChatDatabase(":memory:").use { db ->
                testApplication {
                    val ollama = OllamaClient(baseUrl = baseUrl)
                    application {
                        configureRagServer(db = db, ollamaClient = ollama, dbPath = ":memory:")
                    }

                    val importPayload = json.encodeToString(
                        ImportRequest.serializer(),
                        ImportRequest(path = jsonFile.toString(), windowSize = 2, overlap = 0)
                    )
                    val firstImport = client.post("/import") {
                        contentType(ContentType.Application.Json)
                        setBody(importPayload)
                    }
                    assertEquals(HttpStatusCode.OK, firstImport.status)
                    val firstJson = json.parseToJsonElement(firstImport.bodyAsText()).jsonObject
                    assertEquals(1, firstJson["totalThreads"]?.jsonPrimitive?.int)
                    assertEquals(2, firstJson["totalNewMessages"]?.jsonPrimitive?.int)
                    assertEquals(1, firstJson["totalEmbeddings"]?.jsonPrimitive?.int)
                    assertFalse(firstJson["results"]?.jsonArray?.get(0)?.jsonObject?.get("skippedReindex")?.jsonPrimitive?.boolean ?: true)

                    val secondImport = client.post("/import") {
                        contentType(ContentType.Application.Json)
                        setBody(importPayload)
                    }
                    assertEquals(HttpStatusCode.OK, secondImport.status)
                    val secondJson = json.parseToJsonElement(secondImport.bodyAsText()).jsonObject
                    assertEquals(0, secondJson["totalNewMessages"]?.jsonPrimitive?.int)
                    assertEquals(1, secondJson["skippedCount"]?.jsonPrimitive?.int)

                    val threads = client.get("/threads")
                    assertEquals(HttpStatusCode.OK, threads.status)
                    val threadArr = json.parseToJsonElement(threads.bodyAsText()).jsonArray
                    assertEquals(1, threadArr.size)
                    val threadObj = threadArr[0].jsonObject
                    assertEquals("inbox/defense_team", threadObj["threadId"]?.jsonPrimitive?.content)
                    assertEquals(2, threadObj["messageCount"]?.jsonPrimitive?.int)
                    assertEquals(1, threadObj["chunkCount"]?.jsonPrimitive?.int)

                    val askPayload = json.encodeToString(
                        AskRequest.serializer(),
                        AskRequest(question = "Where is the meeting?", topK = 1)
                    )
                    val ask = client.post("/ask") {
                        contentType(ContentType.Application.Json)
                        setBody(askPayload)
                    }
                    assertEquals(HttpStatusCode.OK, ask.status)
                    val askJson = json.parseToJsonElement(ask.bodyAsText()).jsonObject
                    assertTrue(askJson["answer"]?.jsonPrimitive?.content?.contains("Room 302") == true)
                    assertEquals(1, askJson["sources"]?.jsonArray?.size)
                }
            }
        }
    }

    @Test
    fun `invalid requests return 400 and missing import path returns 404`() {
        ChatDatabase(":memory:").use { db ->
            testApplication {
                val ollama = OllamaClient(baseUrl = "http://127.0.0.1:1")
                application {
                    configureRagServer(db = db, ollamaClient = ollama, dbPath = ":memory:")
                }

                val blankQuestion = client.post("/ask") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"question":"   "}""")
                }
                assertEquals(HttpStatusCode.BadRequest, blankQuestion.status)

                val badJson = client.post("/ask") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"question":""")
                }
                assertEquals(HttpStatusCode.BadRequest, badJson.status)

                val missingFile = client.post("/import") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"path":"does-not-exist-anywhere.json"}""")
                }
                assertEquals(HttpStatusCode.NotFound, missingFile.status)
            }
        }
    }

    private fun withFakeOllama(block: (baseUrl: String) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/embed") { exchange ->
            val requestBody = exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val inputCount = json.parseToJsonElement(requestBody)
                .jsonObject["input"]?.jsonArray?.size ?: 0
            val vectors = List(inputCount) { "[1.0, 0.0]" }.joinToString(",")
            val bytes = """{"model":"nomic-embed-text","embeddings":[$vectors]}""".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/api/chat") { exchange ->
            exchange.requestBody.readBytes()
            val bytes = """{"model":"qwen2.5:1.5b","message":{"role":"assistant","content":"2:00 PM in Room 302 [Source 1]."},"done":true}""".toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        try {
            server.start()
            block("http://127.0.0.1:${server.address.port}")
        } finally {
            server.stop(0)
        }
    }
}