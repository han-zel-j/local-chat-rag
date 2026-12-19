package core.rag

import com.sun.net.httpserver.HttpServer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OllamaClientTest {

    @Test
    fun `embedDocuments sends prefixed batch request and preserves order`() {
        val responseBody = """
            {
              "model": "nomic-embed-text",
              "embeddings": [[1.0, 0.0], [0.0, 1.0]],
              "total_duration": 123456,
              "load_duration": 789,
              "prompt_eval_count": 12
            }
        """.trimIndent()

        withFakeServer(responseBody = responseBody) { baseUrl, capturedBody, capturedMethod, _ ->
            val client = OllamaClient(baseUrl = baseUrl)
            val vectors = client.embedDocuments(listOf("First doc", "Second doc"))

            assertEquals("POST", capturedMethod.get())
            val payload = Json.parseToJsonElement(capturedBody.get()!!).jsonObject
            assertEquals("nomic-embed-text", payload["model"]?.jsonPrimitive?.content)
            assertEquals(
                listOf("search_document: First doc", "search_document: Second doc"),
                payload["input"]?.jsonArray?.map { it.jsonPrimitive.content }
            )
            assertEquals(listOf(1.0f, 0.0f), vectors[0].toList())
            assertEquals(listOf(0.0f, 1.0f), vectors[1].toList())
        }
    }

    @Test
    fun `embedQuery sends query prefix and empty batch skips HTTP call`() {
        val responseBody = """
            {
              "model": "nomic-embed-text",
              "embeddings": [[0.5, 0.5]]
            }
        """.trimIndent()

        withFakeServer(responseBody = responseBody) { baseUrl, capturedBody, _, requestCount ->
            val client = OllamaClient(baseUrl = baseUrl)

            assertEquals(emptyList(), client.embedDocuments(emptyList()).map { it.toList() })
            assertEquals(0, requestCount.get())

            val vector = client.embedQuery("coffee shop")
            assertEquals(1, requestCount.get())

            val payload = Json.parseToJsonElement(capturedBody.get()!!).jsonObject
            assertEquals(
                listOf("search_query: coffee shop"),
                payload["input"]?.jsonArray?.map { it.jsonPrimitive.content }
            )
            assertEquals(listOf(0.5f, 0.5f), vector.toList())
        }
    }

    @Test
    fun `non-2xx response throws IllegalStateException with status and body`() {
        val errorBody = """{"error":"model not found"}"""

        withFakeServer(statusCode = 500, responseBody = errorBody) { baseUrl, _, _, _ ->
            val client = OllamaClient(baseUrl = baseUrl)
            val ex = assertFailsWith<IllegalStateException> {
                client.embedDocument("hello")
            }
            assertTrue(ex.message?.contains("HTTP 500") == true)
            assertTrue(ex.message?.contains("model not found") == true)
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "RUN_OLLAMA_TESTS", matches = "true")
    fun `live ollama returns 768-dim embeddings and ranks matching topic first`() {
        val client = OllamaClient()
        val docs = listOf(
            "Alex: Have you tried the new coffee shop?\nJamie: Yes, their espresso is really good.",
            "Alex: Are we still hiking Saturday?\nJamie: Let's meet at the trailhead at 6am."
        )

        val docVectors = client.embedDocuments(docs)
        assertEquals(2, docVectors.size)
        assertTrue(docVectors.all { it.size == 768 })

        val queryVector = client.embedQuery("Where can I get good espresso?")
        assertEquals(768, queryVector.size)

        val (bestTopic, score) = VectorMath.findTopK(
            queryVector,
            listOf("coffee" to docVectors[0], "hiking" to docVectors[1]),
            k = 1
        ).single()

        assertEquals("coffee", bestTopic)
        assertTrue(score > 0.0, "Expected positive cosine similarity, got $score")
    }

    private fun withFakeServer(
        statusCode: Int = 200,
        responseBody: String,
        block: (
            baseUrl: String,
            capturedBody: AtomicReference<String?>,
            capturedMethod: AtomicReference<String?>,
            requestCount: AtomicInteger
        ) -> Unit
    ) {
        val capturedBody = AtomicReference<String?>(null)
        val capturedMethod = AtomicReference<String?>(null)
        val requestCount = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/embed") { exchange ->
            requestCount.incrementAndGet()
            capturedMethod.set(exchange.requestMethod)
            capturedBody.set(exchange.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() })

            val bytes = responseBody.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(statusCode, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        try {
            server.start()
            block("http://127.0.0.1:${server.address.port}", capturedBody, capturedMethod, requestCount)
        } finally {
            server.stop(0)
        }
    }
}