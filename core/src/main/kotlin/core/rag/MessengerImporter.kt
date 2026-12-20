package core.rag

import core.db.ChatDatabase
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path

@Serializable
private data class E2eeExport(
    val participants: List<String> = emptyList(),
    val threadName: String = "Untitled Thread",
    val messages: List<E2eeMessage> = emptyList()
)

@Serializable
private data class E2eeMessage(
    val senderName: String = "",
    val timestamp: Long = 0L,
    val text: String? = null,
    val type: String? = null,
    val isUnsent: Boolean = false
)

data class ParsedMessage(
    val senderName: String,
    val timestampMs: Long,
    val content: String
)

data class ParsedThread(
    val title: String,
    val participants: List<String>,
    val messages: List<ParsedMessage>,
    val threadId: String = title
)

data class ImportResult(
    val threadId: String,
    val messageCount: Int,
    val chunkCount: Int,
    val embeddingCount: Int,
    val newMessageCount: Int = messageCount,
    val skippedReindex: Boolean = false,
    val deferred: Boolean = false
)

object MessengerImporter {
    private val MESSAGE_FILE_REGEX = Regex("""^message_(\d+)\.json$""", RegexOption.IGNORE_CASE)
    private val IGNORED_FILES = setOf("export_report.json")
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun parseFile(path: Path, fixMetaEncoding: Boolean = true): ParsedThread {
        val rawJson = Files.readString(path, Charsets.UTF_8)
        val fileStem = path.fileName.toString().removeSuffix(".json")
        val fallbackTitle = if (MESSAGE_FILE_REGEX.matches(path.fileName.toString())) {
            path.parent?.fileName?.toString() ?: fileStem
        } else {
            fileStem
        }
        return parseJson(rawJson, fallbackTitle = fallbackTitle, fixMetaEncoding = fixMetaEncoding)
    }

    fun parseJson(
        rawJson: String,
        fallbackTitle: String = "Imported Thread",
        fixMetaEncoding: Boolean = true
    ): ParsedThread {
        val root = json.parseToJsonElement(rawJson) as? JsonObject
            ?: throw IllegalArgumentException("Expected a Messenger conversation object.")
        val rows = root["messages"] as? JsonArray
            ?: throw IllegalArgumentException("This file has no Messenger messages array.")
        val names = (root["participants"] ?: JsonArray(emptyList())).jsonArray.map { entry ->
            val name = (if (entry is JsonObject) entry["name"] else entry) as? JsonPrimitive
            require(name != null && name.isString) { "Invalid Messenger participant name." }
            name
        }
        // Participant representation varies independently of the message schema.
        val standard = rows.any { it is JsonObject && ("sender_name" in it || "timestamp_ms" in it) }
        val secure = rows.any { it is JsonObject && ("senderName" in it || "timestamp" in it) }
        require(!(standard && secure)) { "Mixed message formats. Import each export separately." }
        if (secure || (!standard && "threadName" in root)) {
            return parseE2eeJson(JsonObject(root + ("participants" to JsonArray(names))), fallbackTitle)
        }

        val participantsJson = JsonArray(names.map { JsonObject(mapOf("name" to it)) })
        val export = json.decodeFromJsonElement(MessengerExport.serializer(),
            JsonObject(root + ("participants" to participantsJson)))
        val clean: (String) -> String = { text ->
            if (fixMetaEncoding) decodeMetaUtf8(text) else text
        }

        val participants = export.participants.map { clean(it.name) }
        val messages = export.messages
            .mapNotNull { msg ->
                val text = msg.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                ParsedMessage(
                    senderName = clean(msg.senderName),
                    timestampMs = msg.timestampMs,
                    content = clean(text)
                )
            }
            .distinctBy { Triple(it.senderName, it.timestampMs, it.content) }
            .sortedBy { it.timestampMs }

        val resolvedTitle = export.title
            .takeIf { it.isNotBlank() && it != "Untitled Thread" }
            ?.let(clean)
            ?: fallbackTitle

        val resolvedThreadId = export.threadPath
            ?.takeIf { it.isNotBlank() }
            ?.let(clean)
            ?: resolvedTitle

        return ParsedThread(
            title = resolvedTitle,
            participants = participants,
            messages = messages,
            threadId = resolvedThreadId
        )
    }

    private fun parseE2eeJson(root: JsonObject, fallbackTitle: String): ParsedThread {
        val export = json.decodeFromJsonElement(E2eeExport.serializer(), root)
        val participants = export.participants.filter { it.isNotBlank() }
        val messages = export.messages
            .mapNotNull { msg ->
                if (msg.isUnsent) return@mapNotNull null
                if (msg.type != null && msg.type != "text") return@mapNotNull null
                val text = msg.text?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                require(msg.senderName.isNotBlank() && msg.timestamp > 0) {
                    "A secure message is missing its sender or timestamp."
                }
                ParsedMessage(
                    senderName = msg.senderName,
                    timestampMs = msg.timestamp,
                    content = text
                )
            }
            .distinctBy { Triple(it.senderName, it.timestampMs, it.content) }
            .sortedBy { it.timestampMs }

        val resolvedTitle = export.threadName
            .takeIf { it.isNotBlank() && it != "Untitled Thread" }
            ?: fallbackTitle

        return ParsedThread(
            title = resolvedTitle,
            participants = participants,
            messages = messages,
            threadId = resolvedTitle
        )
    }

    fun discoverThreadFileGroups(path: Path): List<List<Path>> {
        if (Files.isRegularFile(path)) {
            return listOf(listOf(path))
        }
        if (!Files.isDirectory(path)) {
            return emptyList()
        }

        val allJsonFiles = Files.walk(path).use { stream ->
            stream
                .filter { Files.isRegularFile(it) }
                .filter { it.fileName.toString().endsWith(".json", ignoreCase = true) }
                .filter { it.fileName.toString().lowercase() !in IGNORED_FILES }
                .toList()
        }

        val standardFiles = allJsonFiles.filter { MESSAGE_FILE_REGEX.matches(it.fileName.toString()) }
        val standardGroups = standardFiles
            .groupBy { it.toAbsolutePath().normalize().parent }
            .entries
            .sortedBy { it.key.toString() }
            .map { (_, files) ->
                files.sortedWith(
                    compareBy<Path> { file ->
                        MESSAGE_FILE_REGEX.matchEntire(file.fileName.toString())
                            ?.groupValues?.get(1)?.toIntOrNull() ?: Int.MAX_VALUE
                    }.thenBy { it.fileName.toString() }
                )
            }

        val standaloneFiles = allJsonFiles
            .filterNot { MESSAGE_FILE_REGEX.matches(it.fileName.toString()) }
            .sortedBy { it.toString() }
            .map { listOf(it) }

        return standardGroups + standaloneFiles
    }

    fun parseThreadFiles(paths: List<Path>, fixMetaEncoding: Boolean = true): ParsedThread {
        require(paths.isNotEmpty()) { "At least one JSON file path is required." }
        val parsedParts = paths.map { parseFile(it, fixMetaEncoding = fixMetaEncoding) }
        val first = parsedParts.first()

        val mergedMessages = parsedParts
            .flatMap { it.messages }
            .distinctBy { Triple(it.senderName, it.timestampMs, it.content) }
            .sortedBy { it.timestampMs }

        val mergedParticipants = parsedParts
            .flatMap { it.participants }
            .distinct()

        val resolvedThreadId = parsedParts.firstOrNull { it.threadId.isNotBlank() }?.threadId
            ?: first.threadId

        return ParsedThread(
            title = first.title,
            participants = mergedParticipants,
            messages = mergedMessages,
            threadId = resolvedThreadId
        )
    }

    fun importAndIndex(
        path: Path,
        db: ChatDatabase,
        ollamaClient: OllamaClient,
        windowSize: Int = 3,
        overlap: Int = 1,
        fixMetaEncoding: Boolean = true,
        batchSize: Int = 32,
        forceReindex: Boolean = false
    ): ImportResult {
        val thread = parseFile(path, fixMetaEncoding = fixMetaEncoding)
        return importThread(
            thread = thread,
            db = db,
            ollamaClient = ollamaClient,
            windowSize = windowSize,
            overlap = overlap,
            batchSize = batchSize,
            forceReindex = forceReindex
        )
    }

    fun finishPending(db: ChatDatabase, client: OllamaClient) {
        for ((id, window, overlap) in db.pendingIndexes()) {
            importThread(ParsedThread(id, emptyList(), emptyList()), db, client, window, overlap, 32, true)
        }
    }

    fun importPath(
        path: Path,
        db: ChatDatabase,
        ollamaClient: OllamaClient,
        windowSize: Int = 3,
        overlap: Int = 1,
        fixMetaEncoding: Boolean = true,
        batchSize: Int = 32,
        forceReindex: Boolean = false,
        searchOnly: Boolean = false,
        allowDeferred: Boolean = false
    ): List<ImportResult> {
        var offline = searchOnly
        return discoverThreadFileGroups(path).map { fileGroup ->
            val thread = parseThreadFiles(fileGroup, fixMetaEncoding = fixMetaEncoding)
            importThread(
                thread = thread,
                db = db,
                ollamaClient = ollamaClient,
                windowSize = windowSize,
                overlap = overlap,
                batchSize = batchSize,
                forceReindex = forceReindex,
                searchOnly = offline,
                onUnavailable = if (allowDeferred) ({ offline = true }) else null
            )
        }
    }

    private fun importThread(
        thread: ParsedThread,
        db: ChatDatabase,
        ollamaClient: OllamaClient,
        windowSize: Int,
        overlap: Int,
        batchSize: Int,
        forceReindex: Boolean,
        searchOnly: Boolean = false,
        onUnavailable: (() -> Unit)? = null
    ): ImportResult {
        require(windowSize > 0) { "windowSize must be greater than 0." }
        require(overlap >= 0) { "overlap must be non-negative." }
        require(batchSize > 0) { "batchSize must be greater than 0." }

        val newMessages = db.insertMessagesIgnoreDuplicates(thread.threadId, thread.messages)
        val allMessages = db.getMessagesByThread(thread.threadId)

        if (allMessages.isEmpty()) {
            return ImportResult(
                threadId = thread.threadId,
                messageCount = 0,
                chunkCount = 0,
                embeddingCount = 0,
                newMessageCount = 0,
                skippedReindex = true
            )
        }

        val expectedChunks = ChatChunker.chunkMessages(
            allMessages,
            windowSize = windowSize,
            overlap = overlap
        )
        val existingChunks = db.getIndexedChunksByThread(thread.threadId)

        val alreadyIndexed = !forceReindex &&
            newMessages == 0 &&
            existingChunks.size == expectedChunks.size &&
            existingChunks.zip(expectedChunks).all { (existing, expected) ->
                existing.modelName == ollamaClient.model &&
                    existing.startMessageId == expected.startMessageId &&
                    existing.endMessageId == expected.endMessageId &&
                    existing.chunkText == expected.chunkText
            }

        if (alreadyIndexed) {
            return ImportResult(
                threadId = thread.threadId,
                messageCount = allMessages.size,
                chunkCount = existingChunks.size,
                embeddingCount = 0,
                newMessageCount = 0,
                skippedReindex = true
            )
        }

        fun defer(): ImportResult {
            db.deferIndex(thread.threadId, windowSize, overlap)
            return ImportResult(thread.threadId, allMessages.size, existingChunks.size, 0, newMessages, true, deferred = true)
        }
        if (searchOnly) return defer()
        val embeddings = try {
            expectedChunks.chunked(batchSize).flatMap { batch ->
                ollamaClient.embedDocuments(batch.map { it.chunkText })
            }
        } catch (e: Exception) {
            if (onUnavailable == null || (e !is java.io.IOException && e !is IllegalStateException &&
                    e !is kotlinx.serialization.SerializationException)) throw e
            onUnavailable()
            return defer()
        }

        check(embeddings.size == expectedChunks.size) {
            "Expected ${expectedChunks.size} embeddings, got ${embeddings.size}."
        }

        db.replaceThreadChunksAndEmbeddings(
            threadId = thread.threadId,
            chunks = expectedChunks,
            embeddings = embeddings,
            modelName = ollamaClient.model
        )

        return ImportResult(
            threadId = thread.threadId,
            messageCount = allMessages.size,
            chunkCount = expectedChunks.size,
            embeddingCount = embeddings.size,
            newMessageCount = newMessages,
            skippedReindex = false
        )
    }

    internal fun decodeMetaUtf8(text: String): String {
        if (text.all { it.code < 0x80 }) return text
        if (text.any { it.code > 0xFF }) return text

        val bytes = text.toByteArray(Charsets.ISO_8859_1)
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (_: CharacterCodingException) {
            text
        }
    }
}
