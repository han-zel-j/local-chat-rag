package server

import core.db.ChatDatabase
import core.rag.MessengerImporter
import core.rag.OllamaClient
import core.rag.RagEngine
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

@Serializable
data class HealthResponse(
    val status: String,
    val dbPath: String,
    val embedModel: String,
    val chatModel: String,
    val pending: Int = 0,
    val needsSetup: Boolean = false
)

@Serializable
data class ErrorResponse(
    val error: String
)

@Serializable
data class ThreadSummaryDto(
    val threadId: String,
    val messageCount: Int,
    val chunkCount: Int,
    val firstTimestampMs: Long,
    val lastTimestampMs: Long
)

@Serializable
data class ImportRequest(
    val path: String,
    val windowSize: Int = 3,
    val overlap: Int = 1,
    val forceReindex: Boolean = false,
    val searchOnly: Boolean = false
)

@Serializable
data class ImportResultDto(
    val threadId: String,
    val messageCount: Int,
    val chunkCount: Int,
    val embeddingCount: Int,
    val newMessageCount: Int,
    val skippedReindex: Boolean
)

@Serializable
data class ImportResponse(
    val results: List<ImportResultDto>,
    val totalThreads: Int,
    val totalNewMessages: Int,
    val totalEmbeddings: Int,
    val skippedCount: Int,
    val deferred: Int = 0
)

@Serializable
data class AskRequest(
    val question: String,
    val topK: Int = 3,
    val minScore: Double = 0.0,
    val threadId: String? = null,
    val searchOnly: Boolean = false
)

@Serializable
data class SourceDto(
    val threadId: String,
    val startMessageId: Long,
    val endMessageId: Long,
    val chunkText: String,
    val modelName: String,
    val score: Double
)

@Serializable
data class AskResponse(
    val question: String,
    val answer: String,
    val sources: List<SourceDto>
)

private data class ServerConfig(
    val host: String = "127.0.0.1",
    val port: Int = 8080,
    val dbPath: String = "local-chat-rag.db",
    val embedModel: String = "nomic-embed-text",
    val chatModel: String = "qwen2.5:1.5b",
    val ollamaUrl: String = "http://localhost:11434"
)

fun Application.configureRagServer(
    db: ChatDatabase,
    ollamaClient: OllamaClient,
    dbPath: String,
    modelPath: Path = Path.of(System.getProperty("user.home"), ".local-chat-rag", "chat-model.txt")
) {
    val jsonFormat = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    val legacyOwner = System.getenv("RAG_OWNER_NAME")?.trim()?.takeIf { it.isNotEmpty() }
    var owner = db.desktopName() ?: legacyOwner
    var engine = RagEngine(db, ollamaClient, ownerName = owner)
    val dbLock = Any()

    install(ContentNegotiation) {
        json(jsonFormat)
    }

    routing {
        get("/profile") {
            if (call.request.headers["X-Local-Chat"] != "desktop") {
                return@get call.respond(HttpStatusCode.BadRequest, ErrorResponse("Missing client header"))
            }
            val name = withContext(Dispatchers.IO) { synchronized(dbLock) { owner.orEmpty() } }
            call.response.headers.append("Cache-Control", "no-store")
            call.respond(mapOf("displayName" to name))
        }

        post("/profile") {
            if (call.request.headers["X-Local-Chat"] != "desktop") {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("Missing client header"))
            }
            val name = call.receiveText().trim()
            if (name.length > 200 || name.any { it.isISOControl() }) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid display name"))
            }
            withContext(Dispatchers.IO) {
                synchronized(dbLock) {
                    db.saveDesktopName(name)
                    owner = name
                    engine = RagEngine(db, ollamaClient, ownerName = name)
                }
            }
            call.respond(HttpStatusCode.OK, mapOf("status" to "ok"))
        }

        get("/models") {
            val menu = try {
                withContext(Dispatchers.IO) { modelMenu(ollamaClient) }
            } catch (e: Exception) {
                return@get call.respond(HttpStatusCode.BadGateway, ErrorResponse("Check Ollama and retry."))
            }
            call.respond(menu)
        }
        post("/models") {
            if (call.request.headers["X-Local-Chat"] != "desktop") {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("Missing client header"))
            }
            val name = call.receiveText().trim()
            if (name.isEmpty() || name.length > 512 || name.any { it.isISOControl() }) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid model"))
            }
            try {
                withContext(Dispatchers.IO) {
                    synchronized(dbLock) {
                        ollamaClient.selectLocalModel(name) { ModelSettings(modelPath).save(name) }
                    }
                }
            } catch (e: IllegalArgumentException) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("Model unavailable"))
            } catch (e: Exception) {
                return@post call.respond(HttpStatusCode.BadGateway, ErrorResponse("Could not select model"))
            }
            call.respond(HttpStatusCode.OK, mapOf("chatModel" to name))
        }

        post("/index-pending") {
            if (call.request.headers["X-Local-Chat"] != "desktop") {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorResponse("Missing client header"))
            }
            try {
                withContext(Dispatchers.IO) {
                    synchronized(dbLock) { MessengerImporter.finishPending(db, ollamaClient) }
                }
            } catch (e: Exception) {
                return@post call.respond(HttpStatusCode.BadGateway,
                    ErrorResponse("Indexing incomplete. Check Ollama and the embedding model, then retry."))
            }
            call.respond(HttpStatusCode.OK, mapOf("status" to "ok"))
        }

        get("/health") {
            val (count, missingProfile) = withContext(Dispatchers.IO) {
                synchronized(dbLock) { db.pendingIndexes().size to (owner == null) }
            }
            call.respond(
                HealthResponse(
                    status = "ok",
                    dbPath = dbPath,
                    embedModel = ollamaClient.model,
                    chatModel = ollamaClient.chatModel,
                    pending = count,
                    needsSetup = missingProfile
                )
            )
        }

        get("/threads") {
            val threads = withContext(Dispatchers.IO) {
                synchronized(dbLock) {
                    db.listThreads().map {
                        ThreadSummaryDto(
                            threadId = it.threadId,
                            messageCount = it.messageCount,
                            chunkCount = it.chunkCount,
                            firstTimestampMs = it.firstTimestampMs,
                            lastTimestampMs = it.lastTimestampMs
                        )
                    }
                }
            }
            call.respond(threads)
        }

        post("/import") {
            val request = try {
                val rawBody = call.receiveText()
                jsonFormat.decodeFromString(ImportRequest.serializer(), rawBody)
            } catch (e: SerializationException) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid JSON body: ${e.message}"))
                return@post
            }

            if (request.path.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("'path' must not be blank."))
                return@post
            }
            if (request.windowSize <= 0) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("'windowSize' must be greater than 0."))
                return@post
            }
            if (request.overlap < 0) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("'overlap' must be non-negative."))
                return@post
            }

            val targetPath = try {
                Path.of(request.path.trim())
            } catch (e: InvalidPathException) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid path: ${e.message}"))
                return@post
            }

            if (!Files.exists(targetPath)) {
                call.respond(HttpStatusCode.NotFound, ErrorResponse("Path not found: $targetPath"))
                return@post
            }

            try {
                val results = withContext(Dispatchers.IO) {
                    synchronized(dbLock) {
                        MessengerImporter.importPath(
                            path = targetPath,
                            db = db,
                            ollamaClient = ollamaClient,
                            windowSize = request.windowSize,
                            overlap = request.overlap,
                            forceReindex = request.forceReindex,
                            searchOnly = request.searchOnly,
                            allowDeferred = true
                        )
                    }
                }

                val dtos = results.map {
                    ImportResultDto(
                        threadId = it.threadId,
                        messageCount = it.messageCount,
                        chunkCount = it.chunkCount,
                        embeddingCount = it.embeddingCount,
                        newMessageCount = it.newMessageCount,
                        skippedReindex = it.skippedReindex
                    )
                }

                call.respond(
                    ImportResponse(
                        results = dtos,
                        totalThreads = dtos.size,
                        totalNewMessages = dtos.sumOf { it.newMessageCount },
                        totalEmbeddings = dtos.sumOf { it.embeddingCount },
                        skippedCount = dtos.count { it.skippedReindex },
                        deferred = results.count { it.deferred }
                    )
                )
            } catch (e: SerializationException) {
                call.respond(HttpStatusCode.UnprocessableEntity, ErrorResponse(
                    "Could not read this Messenger export. Check the JSON format and message fields."
                ))
            } catch (e: IllegalArgumentException) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Invalid import parameters."))
            } catch (e: IllegalStateException) {
                call.respond(HttpStatusCode.BadGateway, ErrorResponse(e.message ?: "Ollama embedding failed."))
            } catch (e: IOException) {
                call.respond(HttpStatusCode.BadGateway, ErrorResponse("Could not reach Ollama: ${e.message}"))
            }
        }

        post("/ask") {
            val request = try {
                val rawBody = call.receiveText()
                jsonFormat.decodeFromString(AskRequest.serializer(), rawBody)
            } catch (e: SerializationException) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid JSON body: ${e.message}"))
                return@post
            }

            if (request.question.isBlank()) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("'question' must not be blank."))
                return@post
            }
            if (request.topK <= 0) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("'topK' must be greater than 0."))
                return@post
            }
            if (!request.minScore.isFinite() || request.minScore !in -1.0..1.0) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse("'minScore' must be between -1.0 and 1.0."))
                return@post
            }

            val threadFilter = request.threadId?.takeIf { it.isNotBlank() }

            try {
                val ragAnswer = withContext(Dispatchers.IO) {
                    synchronized(dbLock) {
                        engine.ask(
                            question = request.question.trim(),
                            topK = request.topK,
                            minScore = request.minScore,
                            threadId = threadFilter,
                            searchOnly = request.searchOnly
                        )
                    }
                }

                call.respond(
                    AskResponse(
                        question = ragAnswer.question,
                        answer = ragAnswer.answer,
                        sources = ragAnswer.sources.map { retrieved ->
                            val chunk = retrieved.chunk
                            SourceDto(
                                threadId = chunk.threadId,
                                startMessageId = chunk.startMessageId,
                                endMessageId = chunk.endMessageId,
                                chunkText = chunk.chunkText,
                                modelName = chunk.modelName,
                                score = retrieved.score
                            )
                        }
                    )
                )
            } catch (e: IllegalArgumentException) {
                call.respond(HttpStatusCode.BadRequest, ErrorResponse(e.message ?: "Invalid question parameters."))
            } catch (e: IllegalStateException) {
                call.respond(HttpStatusCode.BadGateway, ErrorResponse(e.message ?: "Ollama request failed."))
            } catch (e: IOException) {
                call.respond(HttpStatusCode.BadGateway, ErrorResponse("Could not reach Ollama: ${e.message}"))
            }
        }
    }
}

fun main(args: Array<String>) {
    val config = try {
        parseArgs(args)
    } catch (e: IllegalArgumentException) {
        System.err.println("Error: ${e.message}")
        println(
            "Usage: server [--host <addr>] [--port <n>] [--db <path>] " +
                "[--model <embed>] [--chat-model <model>] [--ollama-url <url>]"
        )
        return
    }

    val ollama = OllamaClient(
        model = config.embedModel,
        baseUrl = config.ollamaUrl,
        chatModel = config.chatModel
    )

    val modelPath = Path.of(System.getProperty("user.home"), ".local-chat-rag", "chat-model.txt")
    if ("--chat-model" !in args) ModelSettings(modelPath).restore(ollama)

    ChatDatabase(config.dbPath).use { db ->
        println(
            "Local Chat RAG server listening on http://${config.host}:${config.port} " +
                "(db=${config.dbPath}, embed=${config.embedModel}, chat=${ollama.chatModel})"
        )
        embeddedServer(CIO, port = config.port, host = config.host) {
            configureRagServer(db = db, ollamaClient = ollama, dbPath = config.dbPath, modelPath = modelPath)
        }.start(wait = true)
    }
}

private fun parseArgs(args: Array<String>): ServerConfig {
    var config = ServerConfig()
    var i = 0

    while (i < args.size) {
        when (val arg = args[i]) {
            "--host" -> config = config.copy(host = requireValue(args, i, arg))
            "--port" -> {
                val raw = requireValue(args, i, arg)
                val port = raw.toIntOrNull()
                if (port == null || port !in 1..65535) {
                    throw IllegalArgumentException("Expected port between 1 and 65535, got '$raw'")
                }
                config = config.copy(port = port)
            }
            "--db" -> config = config.copy(dbPath = requireValue(args, i, arg))
            "--model" -> config = config.copy(embedModel = requireValue(args, i, arg))
            "--chat-model" -> config = config.copy(chatModel = requireValue(args, i, arg))
            "--ollama-url" -> config = config.copy(ollamaUrl = requireValue(args, i, arg))
            else -> throw IllegalArgumentException("Unknown option: $arg")
        }
        i += 2
    }

    return config
}

private fun requireValue(args: Array<String>, index: Int, flag: String): String {
    if (index + 1 >= args.size) {
        throw IllegalArgumentException("Missing value for $flag")
    }
    return args[index + 1]
}
