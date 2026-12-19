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
    val messages: List<ParsedMessage>
)

data class ImportResult(
    val threadId: String,
    val messageCount: Int,
    val chunkCount: Int,
    val embeddingCount: Int
)

object MessengerImporter {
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
            .sortedBy { it.timestampMs }

        val resolvedTitle = export.title
            .takeIf { it.isNotBlank() && it != "Untitled Thread" }
            ?.let(clean)
            ?: fallbackTitle

        return ParsedThread(
            title = resolvedTitle,
            participants = participants,
            messages = messages
        )
    }

    fun importAndIndex(
        path: Path,
        db: ChatDatabase,
        ollamaClient: OllamaClient,
        windowSize: Int = 3,
        overlap: Int = 1,
        fixMetaEncoding: Boolean = true
    ): ImportResult {
        val thread = parseFile(path, fixMetaEncoding = fixMetaEncoding)
        val storedMessages = thread.messages.map { msg ->
            db.insertMessage(
                threadId = thread.title,
                senderName = msg.senderName,
                content = msg.content,
                timestampMs = msg.timestampMs
            )
        }

        val chunks = ChatChunker.chunkMessages(
            storedMessages,
            windowSize = windowSize,
            overlap = overlap
        )
        val chunkIds = chunks.map { db.insertChunk(it) }
        val embeddings = ollamaClient.embedDocuments(chunks.map { it.chunkText })

        check(embeddings.size == chunkIds.size) {
            "Expected ${chunkIds.size} embeddings, got ${embeddings.size}."
        }

        for ((chunkId, vector) in chunkIds.zip(embeddings)) {
            db.saveEmbedding(chunkId, vector, ollamaClient.model)
        }

        return ImportResult(
            threadId = thread.title,
            messageCount = storedMessages.size,
            chunkCount = chunks.size,
            embeddingCount = embeddings.size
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