package core.rag

import core.db.ChatDatabase
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import java.nio.file.Path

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
    val skippedReindex: Boolean = false
)

object MessengerImporter {
    private val MESSAGE_FILE_REGEX = Regex("""^message_(\d+)\.json$""", RegexOption.IGNORE_CASE)
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun parseFile(path: Path, fixMetaEncoding: Boolean = true): ParsedThread {
        val rawJson = Files.readString(path, Charsets.UTF_8)
        val fallbackTitle = path.parent?.fileName?.toString()
            ?: path.fileName.toString().removeSuffix(".json")
        return parseJson(rawJson, fallbackTitle = fallbackTitle, fixMetaEncoding = fixMetaEncoding)
    }

    fun parseJson(
        rawJson: String,
        fallbackTitle: String = "Imported Thread",
        fixMetaEncoding: Boolean = true
    ): ParsedThread {
        val export = json.decodeFromString(MessengerExport.serializer(), rawJson)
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

    fun discoverThreadFileGroups(path: Path): List<List<Path>> {
        if (Files.isRegularFile(path)) {
            return listOf(listOf(path))
        }
        if (!Files.isDirectory(path)) {
            return emptyList()
        }

        val matchedFiles = Files.walk(path).use { stream ->
            stream
                .filter { Files.isRegularFile(it) }
                .filter { MESSAGE_FILE_REGEX.matches(it.fileName.toString()) }
                .toList()
        }

        return matchedFiles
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

    fun importPath(
        path: Path,
        db: ChatDatabase,
        ollamaClient: OllamaClient,
        windowSize: Int = 3,
        overlap: Int = 1,
        fixMetaEncoding: Boolean = true,
        batchSize: Int = 32,
        forceReindex: Boolean = false
    ): List<ImportResult> {
        return discoverThreadFileGroups(path).map { fileGroup ->
            val thread = parseThreadFiles(fileGroup, fixMetaEncoding = fixMetaEncoding)
            importThread(
                thread = thread,
                db = db,
                ollamaClient = ollamaClient,
                windowSize = windowSize,
                overlap = overlap,
                batchSize = batchSize,
                forceReindex = forceReindex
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
        forceReindex: Boolean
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

        val embeddings = expectedChunks.chunked(batchSize).flatMap { batch ->
            ollamaClient.embedDocuments(batch.map { it.chunkText })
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