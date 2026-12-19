package core.rag

import kotlin.math.sqrt

object VectorMath {
    /**
     * Computes cosine similarity between two embedding vectors.
     * Returns a score between -1.0 (opposite) and 1.0 (identical meaning).
     */
    fun cosineSimilarity(vecA: FloatArray, vecB: FloatArray): Double {
        require(vecA.size == vecB.size) {
            "Vector dimensions must match: ${vecA.size} vs ${vecB.size}"
        }

        var dotProduct = 0.0
        var normA = 0.0
        var normB = 0.0

        for (i in vecA.indices) {
            val a = vecA[i].toDouble()
            val b = vecB[i].toDouble()
            dotProduct += a * b
            normA += a * a
            normB += b * b
        }

        val denominator = sqrt(normA) * sqrt(normB)
        return if (denominator == 0.0) 0.0 else dotProduct / denominator
    }

    /**
     * Ranks candidate chunk embeddings against a query vector and returns the top K.
     */
    fun <T> findTopK(
        queryVector: FloatArray,
        candidates: List<Pair<T, FloatArray>>,
        k: Int = 5
    ): List<Pair<T, Double>> {
        return candidates
            .map { (item, vector) -> item to cosineSimilarity(queryVector, vector) }
            .sortedByDescending { it.second }
            .take(k)
    }
}