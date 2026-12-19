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

class OllamaClient(
    val model: String = "nomic-embed-text",
    baseUrl: String = "http://localhost:11434",
    private val documentPrefix: String = "search_document: ",
    private val queryPrefix: String = "search_query: ",
    private val requestTimeout: Duration = Duration.ofSeconds(60),
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build()
) {
    private val endpoint = URI.create("${baseUrl.trimEnd('/')}/api/embed")
    private val json = Json { ignoreUnknownKeys = true }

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

    private fun requestEmbeddings(inputs: List<String>): List<FloatArray> {
        val payload = json.encodeToString(
            OllamaEmbedRequest.serializer(),
            OllamaEmbedRequest(model = model, input = inputs)
        )

        val request = HttpRequest.newBuilder()
            .uri(endpoint)
            .header("Content-Type", "application/json")
            .timeout(requestTimeout)
            .POST(HttpRequest.BodyPublishers.ofString(payload))
            .build()

        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() in 200..299) {
            "Ollama /api/embed failed (HTTP ${response.statusCode()}): ${response.body()}"
        }

        val parsed = json.decodeFromString(OllamaEmbedResponse.serializer(), response.body())
        check(parsed.embeddings.size == inputs.size) {
            "Expected ${inputs.size} embeddings from Ollama, but got ${parsed.embeddings.size}."
        }
        return parsed.embeddings
    }
}