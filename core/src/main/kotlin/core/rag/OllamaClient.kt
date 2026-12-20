package core.rag

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

private val inferenceOptions = mapOf(
    "num_thread" to (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 8)
)

@Serializable
private data class OllamaEmbedRequest(
    val model: String,
    val input: List<String>,
    val options: Map<String, Int> = inferenceOptions,
    @kotlinx.serialization.SerialName("keep_alive") val keepAlive: String = "30s"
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

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
private data class OllamaChatRequest(
    val model: String,
    val messages: List<OllamaChatMessage>,
    val stream: Boolean,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val format: kotlinx.serialization.json.JsonElement? = null,
    val options: Map<String, Int> = inferenceOptions,
    @kotlinx.serialization.SerialName("keep_alive") val keepAlive: String = "60s"
)

@Serializable
private data class OllamaChatResponse(
    val message: OllamaChatMessage
)

@Serializable
internal data class DailyDigest(val lines: List<Int>)

class OllamaClient(
    val model: String = "nomic-embed-text",
    baseUrl: String = "http://localhost:11434",
    private val documentPrefix: String = "search_document: ",
    private val queryPrefix: String = "search_query: ",
    private val requestTimeout: Duration = Duration.ofSeconds(120),
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(10))
        .build(),
    chatModel: String = "qwen2.5:1.5b"
) {
    @Volatile var chatModel: String = chatModel
        private set

    data class InstalledModel(val name: String, val bytes: Long)

    private val normalizedBaseUrl = baseUrl.trimEnd('/')
    private val embedEndpoint = URI.create("$normalizedBaseUrl/api/embed")
    private val chatEndpoint = URI.create("$normalizedBaseUrl/api/chat")
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun metadata(request: HttpRequest.Builder): JsonObject {
        val response = httpClient.send(request.timeout(Duration.ofSeconds(5)).build(),
            HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == 200)
        return json.parseToJsonElement(response.body()).jsonObject
    }

    private fun JsonObject.isRemote() = listOf("remote_model", "remote_host").any {
        !get(it)?.jsonPrimitive?.contentOrNull.isNullOrBlank()
    }

    fun localModels(only: String? = null): List<InstalledModel> {
        val tags = metadata(HttpRequest.newBuilder(URI.create("$normalizedBaseUrl/api/tags")).GET())
        return tags.getValue("models").jsonArray.mapNotNull { item ->
            val tag = item.jsonObject
            val name = tag["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            if (only != null && name != only) return@mapNotNull null
            if (tag.isRemote() || name.contains("cloud", ignoreCase = true)) return@mapNotNull null
            val size = tag["size"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            if (size <= 0) return@mapNotNull null
            val body = buildJsonObject { put("model", name) }.toString()
            val info = try {
                metadata(HttpRequest.newBuilder(URI.create("$normalizedBaseUrl/api/show"))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)))
            } catch (e: java.io.IOException) { return@mapNotNull null }
              catch (e: IllegalStateException) { return@mapNotNull null }
            if (info.isRemote() || info["capabilities"]?.jsonArray?.any {
                    it.jsonPrimitive.content == "completion"
                } != true) return@mapNotNull null
            InstalledModel(name, size)
        }.sortedBy { it.bytes }
    }

    fun selectLocalModel(name: String, beforeChange: () -> Unit = {}) {
        require(localModels(name).isNotEmpty()) { "Local chat model unavailable" }
        beforeChange()
        chatModel = name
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

    internal fun summarize(messages: List<OllamaChatMessage>, count: Int): DailyDigest {
        require(count in 1..40)
        val schema = """
            {"type":"object","properties":{
                "lines":{"type":"array","items":{"type":"integer","enum":[${(1..count).joinToString()}]},"maxItems":4}
            },"required":["lines"],"additionalProperties":false}
        """.trimIndent()
        val payload = json.encodeToString(OllamaChatRequest.serializer(),
            OllamaChatRequest(chatModel, messages, false, json.parseToJsonElement(schema),
                inferenceOptions + mapOf("temperature" to 0, "num_predict" to 256)))
        val response = sendJsonPost(chatEndpoint, "/api/chat", payload)
        val text = json.decodeFromString(OllamaChatResponse.serializer(), response).message.content
        return Json.decodeFromString(DailyDigest.serializer(), text)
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