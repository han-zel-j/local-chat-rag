package core.rag

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

@Serializable
private data class OllamaEmbedRequest(
    val model: String,
    val input: List<String>
)

@Serializable
private data class OllamaEmbedResponse(
    val embeddings: List<FloatArray>
)

@Serializable
data class OllamaChatMessage(
    val role: String,
    val content: String
)

@Serializable
private data class OllamaChatRequest(
    val model: String,
    val messages: List<OllamaChatMessage>,
    val stream: Boolean
)

@Serializable
private data class OllamaChatResponse(
    val message: OllamaChatMessage
)

class OllamaClient(
    val model: String = "nomic-embed-text",
    baseUrl: String = "http://localhost:11434",
    private val documentPrefix: String = "search_document: ",
    private val queryPrefix: String = "search_query: ",
    private val requestTimeout: Duration = Duration.ofSeconds(120),
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build(),
    val chatModel: String = "qwen2.5:1.5b"
) {
    private val normalizedBaseUrl = baseUrl.trimEnd('/')
    private val embedEndpoint = URI.create("$normalizedBaseUrl/api/embed")
    private val chatEndpoint = URI.create("$normalizedBaseUrl/api/chat")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun embedDocument(text: String): FloatArray {
        return embedDocuments(listOf(text)).single()
    }

    fun embedDocuments(texts: List<String>): List<FloatArray> {
        if (texts.isEmpty()) return emptyList()
        return requestEmbeddings(texts.map { "$documentPrefix$it" })
    }

    fun embedQuery(query: String): FloatArray {
        return requestEmbeddings(listOf("$queryPrefix$query")).single()
    }

    fun chat(messages: List<OllamaChatMessage>, modelOverride: String = chatModel): String {
        require(messages.isNotEmpty()) { "Chat messages must not be empty." }

        val payload = json.encodeToString(
            OllamaChatRequest.serializer(),
            OllamaChatRequest(
                model = modelOverride,
                messages = messages,
                stream = false
            )
        )

        val responseBody = sendJsonPost(chatEndpoint, "/api/chat", payload)
        val parsed = json.decodeFromString(OllamaChatResponse.serializer(), responseBody)
        return parsed.message.content
    }

    private fun requestEmbeddings(inputs: List<String>): List<FloatArray> {
        val payload = json.encodeToString(
            OllamaEmbedRequest.serializer(),
            OllamaEmbedRequest(model = model, input = inputs)
        )

        val responseBody = sendJsonPost(embedEndpoint, "/api/embed", payload)
        val parsed = json.decodeFromString(OllamaEmbedResponse.serializer(), responseBody)
        check(parsed.embeddings.size == inputs.size) {
            "Expected ${inputs.size} embeddings from Ollama, but got ${parsed.embeddings.size}."
        }
        return parsed.embeddings
    }

    private fun sendJsonPost(endpoint: URI, label: String, payload: String): String {
        val request = HttpRequest.newBuilder()
            .uri(endpoint)
            .header("Content-Type", "application/json")
            .timeout(requestTimeout)
            .POST(HttpRequest.BodyPublishers.ofString(payload))
            .build()

        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() in 200..299) {
            "Ollama $label failed (HTTP ${response.statusCode()}): ${response.body()}"
        }
        return response.body()
    }
}