package core.db

import core.rag.ChatChunker
import core.rag.VectorMath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatDatabaseTest {

    @Test
    fun `insert chunk embed and search round trip works in memory`() {
        ChatDatabase(":memory:").use { db ->
            val threadId = "thread-1"

            val m1 = db.insertMessage(threadId, "Alex", "Have you tried the new coffee shop?", 1000L)
            val m2 = db.insertMessage(threadId, "Jamie", "Yes, their espresso is really good.", 2000L)
            val m3 = db.insertMessage(threadId, "Alex", "Nice! Also, are we still hiking Saturday?", 3000L)
            val m4 = db.insertMessage(threadId, "Jamie", "Definitely, let's meet at the trailhead at 6am.", 4000L)
            val m5 = db.insertMessage(threadId, "Alex", "Sounds good, I'll bring extra water.", 5000L)

            val storedMessages = db.getMessagesByThread(threadId)
            assertEquals(listOf(m1.id, m2.id, m3.id, m4.id, m5.id), storedMessages.map { it.id })

            // Window of 3 with overlap of 1 over 5 messages -> 2 chunks overlapping on m3
            val chunks = ChatChunker.chunkMessages(storedMessages, windowSize = 3, overlap = 1)
            assertEquals(2, chunks.size)
            assertEquals(m1.id, chunks[0].startMessageId)
            assertEquals(m3.id, chunks[0].endMessageId)
            assertEquals(m3.id, chunks[1].startMessageId)
            assertEquals(m5.id, chunks[1].endMessageId)
            assertTrue(chunks[0].chunkText.contains(m3.content))
            assertTrue(chunks[1].chunkText.contains(m3.content))

            val chunkIds = chunks.map { db.insertChunk(it) }

            val coffeeVec = floatArrayOf(1.0f, 0.0f, 0.0f)
            val hikingVec = floatArrayOf(0.0f, 1.0f, 0.0f)
            db.saveEmbedding(chunkIds[0], coffeeVec, "test-model-v1")
            db.saveEmbedding(chunkIds[1], hikingVec, "test-model-v1")

            val loaded = db.loadAllEmbeddings()
            assertEquals(2, loaded.size)
            assertEquals(coffeeVec.toList(), loaded.first { it.first.id == chunkIds[0] }.second.toList())
            assertEquals(hikingVec.toList(), loaded.first { it.first.id == chunkIds[1] }.second.toList())

            val queryVec = floatArrayOf(0.0f, 0.9f, 0.1f)
            val (bestChunk, score) = VectorMath.findTopK(queryVec, loaded, k = 1).single()
            assertEquals(chunkIds[1], bestChunk.id)
            assertEquals("test-model-v1", bestChunk.modelName)
            assertTrue(score > 0.99, "Expected high cosine similarity, got $score")
        }
    }

    @Test
    fun `messages are returned oldest first regardless of insert order`() {
        ChatDatabase(":memory:").use { db ->
            val threadId = "thread-order"

            db.insertMessage(threadId, "Jamie", "Later message", 2000L)
            db.insertMessage(threadId, "Alex", "Earlier message", 1000L)

            val messages = db.getMessagesByThread(threadId)
            assertEquals(listOf("Earlier message", "Later message"), messages.map { it.content })
        }
    }
}