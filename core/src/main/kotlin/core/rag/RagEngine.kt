package core.rag

import core.db.ChatDatabase
import core.db.StoredChunk

data class RetrievedChunk(
    val chunk: StoredChunk,
    val score: Double
)

data class RagAnswer(
    val question: String,
    val answer: String,
    val sources: List<RetrievedChunk>
)

class RagEngine(
    private val db: ChatDatabase,
    private val ollamaClient: OllamaClient,
    private val systemPrompt: String = DEFAULT_SYSTEM_PROMPT
) {
    fun retrieve(
        question: String,
        topK: Int = 3,
        minScore: Double = 0.0,
        threadId: String? = null
    ): List<RetrievedChunk> {
        require(question.isNotBlank()) { "Question must not be blank." }
        require(topK > 0) { "topK must be greater than 0." }

        val candidates = db.loadAllEmbeddings().filter { (chunk, _) ->
            chunk.modelName == ollamaClient.model &&
                (threadId == null || chunk.threadId == threadId)
        }
        if (candidates.isEmpty()) return emptyList()

        val queryVector = ollamaClient.embedQuery(question)
        return VectorMath.findTopK(queryVector, candidates, k = topK)
            .filter { (_, score) -> score >= minScore }
            .map { (chunk, score) -> RetrievedChunk(chunk = chunk, score = score.toDouble()) }
    }

    fun ask(
        question: String,
        topK: Int = 3,
        minScore: Double = 0.0,
        threadId: String? = null
    ): RagAnswer {
        val sources = retrieve(
            question = question,
            topK = topK,
            minScore = minScore,
            threadId = threadId
        )

        if (sources.isEmpty()) {
            return RagAnswer(
                question = question,
                answer = "I couldn't find any relevant messages in the indexed chats to answer that.",
                sources = emptyList()
            )
        }

        val contextBlock = sources.mapIndexed { index, retrieved ->
            val chunk = retrieved.chunk
            "[Source ${index + 1} | Thread: ${chunk.threadId} | Messages ${chunk.startMessageId}-${chunk.endMessageId}]\n${chunk.chunkText}"
        }.joinToString("\n\n")

        val userPrompt = """
            Chat history excerpts:
            $contextBlock

            Question: $question
        """.trimIndent()

        val answer = ollamaClient.chat(
            listOf(
                OllamaChatMessage(role = "system", content = systemPrompt),
                OllamaChatMessage(role = "user", content = userPrompt)
            )
        )

        return RagAnswer(
            question = question,
            answer = answer,
            sources = sources
        )
    }

    companion object {
        const val DEFAULT_SYSTEM_PROMPT: String =
            "You are a helpful assistant answering questions about the user's private chat history. " +
                "Answer using ONLY the provided chat history excerpts. " +
                "Keep the answer concise and cite source numbers like [Source 1] when possible. " +
                "If the answer is not in the excerpts, say you don't know based on the indexed chats."
    }
}