package core.rag

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class MessengerExport(
    val participants: List<Participant> = emptyList(),
    val messages: List<MessengerMessage> = emptyList(),
    val title: String = "Untitled Thread",
    @SerialName("thread_path") val threadPath: String? = null
)

@Serializable
data class Participant(
    val name: String
)

@Serializable
data class MessengerMessage(
    @SerialName("sender_name") val senderName: String,
    @SerialName("timestamp_ms") val timestampMs: Long,
    val content: String? = null
)

data class StoredMessage(
    val id: Long,
    val threadId: String,
    val senderName: String,
    val content: String,
    val timestampMs: Long
)

data class MessageChunk(
    val threadId: String,
    val startMessageId: Long,
    val endMessageId: Long,
    val chunkText: String
)

object ChatChunker {
    /**
     * Groups messages into rolling windows so replies keep their conversational context.
     *
     * @param messages Chronologically ordered messages (oldest first).
     * @param windowSize Number of messages per chunk (default: 6).
     * @param overlap Number of messages shared between consecutive chunks (default: 2).
     */
    fun chunkMessages(
        messages: List<StoredMessage>,
        windowSize: Int = 6,
        overlap: Int = 2
    ): List<MessageChunk> {
        if (messages.isEmpty()) return emptyList()

        val step = (windowSize - overlap).coerceAtLeast(1)
        val chunks = mutableListOf<MessageChunk>()
        var startIndex = 0

        while (startIndex < messages.size) {
            val endIndex = (startIndex + windowSize).coerceAtMost(messages.size)
            val window = messages.subList(startIndex, endIndex)

            val formattedText = window.joinToString("\n") { msg ->
                "${msg.senderName}: ${msg.content}"
            }

            chunks.add(
                MessageChunk(
                    threadId = window.first().threadId,
                    startMessageId = window.first().id,
                    endMessageId = window.last().id,
                    chunkText = formattedText
                )
            )

            if (endIndex == messages.size) break
            startIndex += step
        }

        return chunks
    }
}