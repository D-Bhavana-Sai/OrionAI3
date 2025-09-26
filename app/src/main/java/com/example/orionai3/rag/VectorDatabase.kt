package com.example.orionai3.rag

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

/**
 * Vector database service for storing and retrieving document embeddings
 * Supports both in-memory and persistent storage with similarity search
 */
class VectorDatabase(private val context: Context) {

    private val vectorIndex = ConcurrentHashMap<String, StoredVector>()
    private val documentIndex = ConcurrentHashMap<String, MutableList<String>>() // documentId -> chunkIds
    private val storageDir = File(context.cacheDir, "vector_db")
    private val indexFile = File(storageDir, "vector_index.json")

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }

    companion object {
        private const val TAG = "VectorDatabase"
        private const val DEFAULT_TOP_K = 5
        private const val MIN_SIMILARITY_THRESHOLD = 0.3f
        private const val MAX_RESULTS = 100
    }

    init {
        initializeDatabase()
    }

    /**
     * Initialize the vector database
     */
    private fun initializeDatabase() {
        try {
            if (!storageDir.exists()) {
                storageDir.mkdirs()
                Log.d(TAG, "Created vector database directory: ${storageDir.absolutePath}")
            }

            loadVectorIndex()
            Log.d(TAG, "Vector database initialized with ${vectorIndex.size} vectors")

        } catch (e: Exception) {
            Log.e(TAG, "Error initializing vector database", e)
        }
    }

    /**
     * Store document embeddings in the vector database
     */
    suspend fun storeEmbeddings(embeddings: List<DocumentEmbedding>, chunks: Map<String, DocumentChunk>): StorageResult = withContext(Dispatchers.IO) {
        try {
            var storedCount = 0
            val errors = mutableListOf<String>()

            for (embedding in embeddings) {
                try {
                    val chunk = chunks[embedding.chunkId]
                    if (chunk == null) {
                        errors.add("Missing chunk data for embedding ${embedding.chunkId}")
                        continue
                    }

                    val storedVector = StoredVector(
                        id = embedding.chunkId,
                        documentId = embedding.documentId,
                        vector = embedding.embedding,
                        metadata = VectorMetadata(
                            chunkIndex = chunk.chunkIndex,
                            text = chunk.text,
                            tokenCount = chunk.tokenCount,
                            fileName = chunk.metadata.fileName,
                            mimeType = chunk.metadata.mimeType,
                            language = chunk.metadata.language,
                            createdAt = embedding.createdAt
                        ),
                        model = embedding.model,
                        dimensions = embedding.dimensions
                    )

                    vectorIndex[embedding.chunkId] = storedVector

                    // Update document index
                    documentIndex.getOrPut(embedding.documentId) { mutableListOf() }
                        .add(embedding.chunkId)

                    storedCount++

                } catch (e: Exception) {
                    errors.add("Failed to store embedding ${embedding.chunkId}: ${e.message}")
                    Log.e(TAG, "Error storing embedding ${embedding.chunkId}", e)
                }
            }

            // Persist to disk
            if (storedCount > 0) {
                saveVectorIndex()
            }

            if (storedCount == 0) {
                StorageResult.Error("Failed to store any embeddings")
            } else {
                Log.d(TAG, "Stored $storedCount embeddings with ${errors.size} errors")
                StorageResult.Success(storedCount, errors)
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error storing embeddings", e)
            StorageResult.Error("Failed to store embeddings: ${e.message}")
        }
    }

    /**
     * Search for similar vectors using cosine similarity
     */
    suspend fun searchSimilar(
        queryEmbedding: List<Float>,
        topK: Int = DEFAULT_TOP_K,
        minSimilarity: Float = MIN_SIMILARITY_THRESHOLD,
        documentIds: List<String>? = null,
        filters: SearchFilters? = null
    ): SearchResult = withContext(Dispatchers.IO) {
        try {
            if (vectorIndex.isEmpty()) {
                return@withContext SearchResult.Success(emptyList())
            }

            val similarities = mutableListOf<SimilarityResult>()

            for ((vectorId, storedVector) in vectorIndex) {
                // Apply document filter if specified
                if (documentIds != null && !documentIds.contains(storedVector.documentId)) {
                    continue
                }

                // Apply additional filters
                if (filters != null && !matchesFilters(storedVector, filters)) {
                    continue
                }

                val similarity = cosineSimilarity(queryEmbedding, storedVector.vector)

                if (similarity >= minSimilarity) {
                    similarities.add(
                        SimilarityResult(
                            vectorId = vectorId,
                            similarity = similarity,
                            vector = storedVector
                        )
                    )
                }
            }

            // Sort by similarity (descending) and take top-k
            val topResults = similarities
                .sortedByDescending { it.similarity }
                .take(minOf(topK, MAX_RESULTS))

            Log.d(TAG, "Found ${topResults.size} similar vectors (threshold: $minSimilarity)")
            SearchResult.Success(topResults)

        } catch (e: Exception) {
            Log.e(TAG, "Error searching similar vectors", e)
            SearchResult.Error("Search failed: ${e.message}")
        }
    }

    /**
     * Advanced search with re-ranking using MMR (Maximal Marginal Relevance)
     */
    suspend fun searchWithMMR(
        queryEmbedding: List<Float>,
        topK: Int = DEFAULT_TOP_K,
        lambda: Float = 0.7f, // Balance between relevance and diversity
        minSimilarity: Float = MIN_SIMILARITY_THRESHOLD,
        documentIds: List<String>? = null
    ): SearchResult = withContext(Dispatchers.IO) {
        try {
            // First, get more candidates than we need
            val candidateResult = searchSimilar(
                queryEmbedding = queryEmbedding,
                topK = topK * 3, // Get 3x more candidates
                minSimilarity = minSimilarity,
                documentIds = documentIds
            )

            when (candidateResult) {
                is SearchResult.Error -> return@withContext candidateResult
                is SearchResult.Success -> {
                    val candidates = candidateResult.results
                    if (candidates.isEmpty()) {
                        return@withContext SearchResult.Success(emptyList())
                    }

                    // Apply MMR re-ranking
                    val rerankedResults = applyMMR(candidates, queryEmbedding, topK, lambda)

                    Log.d(TAG, "MMR re-ranking: ${candidates.size} candidates -> ${rerankedResults.size} results")
                    SearchResult.Success(rerankedResults)
                }
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error in MMR search", e)
            SearchResult.Error("MMR search failed: ${e.message}")
        }
    }

    /**
     * Apply Maximal Marginal Relevance re-ranking
     */
    private fun applyMMR(
        candidates: List<SimilarityResult>,
        queryEmbedding: List<Float>,
        topK: Int,
        lambda: Float
    ): List<SimilarityResult> {
        if (candidates.isEmpty()) return emptyList()

        val selected = mutableListOf<SimilarityResult>()
        val remaining = candidates.toMutableList()

        // Select first result (highest similarity)
        selected.add(remaining.removeAt(0))

        while (selected.size < topK && remaining.isNotEmpty()) {
            var bestScore = Float.NEGATIVE_INFINITY
            var bestIndex = -1

            for (i in remaining.indices) {
                val candidate = remaining[i]
                val relevanceScore = candidate.similarity

                // Calculate max similarity to already selected items
                val maxSimilarityToSelected = selected.maxOfOrNull { selectedItem ->
                    cosineSimilarity(candidate.vector.vector, selectedItem.vector.vector)
                } ?: 0f

                // MMR score: λ * relevance - (1-λ) * max_similarity_to_selected
                val mmrScore = lambda * relevanceScore - (1 - lambda) * maxSimilarityToSelected

                if (mmrScore > bestScore) {
                    bestScore = mmrScore
                    bestIndex = i
                }
            }

            if (bestIndex >= 0) {
                selected.add(remaining.removeAt(bestIndex))
            } else {
                break
            }
        }

        return selected
    }

    /**
     * Get stored vectors by document ID
     */
    fun getVectorsByDocument(documentId: String): List<StoredVector> {
        val chunkIds = documentIndex[documentId] ?: return emptyList()
        return chunkIds.mapNotNull { vectorIndex[it] }
    }

    /**
     * Delete vectors by document ID
     */
    suspend fun deleteDocument(documentId: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val chunkIds = documentIndex[documentId] ?: return@withContext false

            // Remove from vector index
            chunkIds.forEach { chunkId ->
                vectorIndex.remove(chunkId)
            }

            // Remove from document index
            documentIndex.remove(documentId)

            // Persist changes
            saveVectorIndex()

            Log.d(TAG, "Deleted ${chunkIds.size} vectors for document $documentId")
            true

        } catch (e: Exception) {
            Log.e(TAG, "Error deleting document vectors", e)
            false
        }
    }

    /**
     * Get database statistics
     */
    fun getStats(): DatabaseStats {
        val totalVectors = vectorIndex.size
        val totalDocuments = documentIndex.size
        val avgVectorsPerDocument = if (totalDocuments > 0) totalVectors.toFloat() / totalDocuments else 0f

        val sizeOnDisk = if (indexFile.exists()) indexFile.length() else 0L

        return DatabaseStats(
            totalVectors = totalVectors,
            totalDocuments = totalDocuments,
            avgVectorsPerDocument = avgVectorsPerDocument,
            sizeOnDisk = sizeOnDisk,
            lastUpdated = if (indexFile.exists()) indexFile.lastModified() else 0L
        )
    }

    /**
     * Clear all vectors
     */
    suspend fun clearAll(): Boolean = withContext(Dispatchers.IO) {
        try {
            vectorIndex.clear()
            documentIndex.clear()

            if (indexFile.exists()) {
                indexFile.delete()
            }

            Log.d(TAG, "Cleared all vectors from database")
            true

        } catch (e: Exception) {
            Log.e(TAG, "Error clearing database", e)
            false
        }
    }

    /**
     * Calculate cosine similarity between two vectors
     */
    private fun cosineSimilarity(vector1: List<Float>, vector2: List<Float>): Float {
        if (vector1.size != vector2.size) return 0f

        val dotProduct = vector1.zip(vector2) { a, b -> a * b }.sum()
        val magnitude1 = sqrt(vector1.sumOf { (it * it).toDouble() }.toFloat())
        val magnitude2 = sqrt(vector2.sumOf { (it * it).toDouble() }.toFloat())

        return if (magnitude1 == 0f || magnitude2 == 0f) 0f else dotProduct / (magnitude1 * magnitude2)
    }

    /**
     * Check if a stored vector matches the given filters
     */
    private fun matchesFilters(vector: StoredVector, filters: SearchFilters): Boolean {
        return (filters.languages.isEmpty() || filters.languages.contains(vector.metadata.language)) &&
               (filters.mimeTypes.isEmpty() || filters.mimeTypes.contains(vector.metadata.mimeType)) &&
               (filters.minTokenCount == null || vector.metadata.tokenCount >= filters.minTokenCount) &&
               (filters.maxTokenCount == null || vector.metadata.tokenCount <= filters.maxTokenCount) &&
               (filters.createdAfter == null || vector.metadata.createdAt >= filters.createdAfter) &&
               (filters.createdBefore == null || vector.metadata.createdAt <= filters.createdBefore)
    }

    /**
     * Save vector index to disk
     */
    private fun saveVectorIndex() {
        try {
            val indexData = VectorIndexData(
                vectors = vectorIndex.values.toList(),
                documentIndex = documentIndex.mapValues { entry -> entry.value.toList() },
                lastUpdated = System.currentTimeMillis()
            )

            val jsonString = json.encodeToString(indexData)
            indexFile.writeText(jsonString)

        } catch (e: Exception) {
            Log.e(TAG, "Error saving vector index", e)
        }
    }

    /**
     * Load vector index from disk
     */
    private fun loadVectorIndex() {
        try {
            if (!indexFile.exists()) {
                Log.d(TAG, "No existing vector index found")
                return
            }

            val jsonString = indexFile.readText()
            val indexData = json.decodeFromString<VectorIndexData>(jsonString)

            vectorIndex.clear()
            documentIndex.clear()

            // Restore vector index
            for (vector in indexData.vectors) {
                vectorIndex[vector.id] = vector
            }

            // Restore document index
            for ((docId, chunkIds) in indexData.documentIndex) {
                documentIndex[docId] = chunkIds.toMutableList()
            }

            Log.d(TAG, "Loaded ${vectorIndex.size} vectors from disk")

        } catch (e: Exception) {
            Log.e(TAG, "Error loading vector index", e)
        }
    }
}

/**
 * Storage result
 */
sealed class StorageResult {
    data class Success(val storedCount: Int, val errors: List<String>) : StorageResult()
    data class Error(val message: String) : StorageResult()
}

/**
 * Search result
 */
sealed class SearchResult {
    data class Success(val results: List<SimilarityResult>) : SearchResult()
    data class Error(val message: String) : SearchResult()
}

/**
 * Similarity search result
 */
data class SimilarityResult(
    val vectorId: String,
    val similarity: Float,
    val vector: StoredVector
)

/**
 * Search filters
 */
data class SearchFilters(
    val languages: List<String> = emptyList(),
    val mimeTypes: List<String> = emptyList(),
    val minTokenCount: Int? = null,
    val maxTokenCount: Int? = null,
    val createdAfter: Long? = null,
    val createdBefore: Long? = null
)

/**
 * Database statistics
 */
data class DatabaseStats(
    val totalVectors: Int,
    val totalDocuments: Int,
    val avgVectorsPerDocument: Float,
    val sizeOnDisk: Long,
    val lastUpdated: Long
)

/**
 * Stored vector data
 */
@Serializable
data class StoredVector(
    val id: String,
    val documentId: String,
    val vector: List<Float>,
    val metadata: VectorMetadata,
    val model: String,
    val dimensions: Int
)

/**
 * Vector metadata
 */
@Serializable
data class VectorMetadata(
    val chunkIndex: Int,
    val text: String,
    val tokenCount: Int,
    val fileName: String,
    val mimeType: String,
    val language: String,
    val createdAt: Long
)

/**
 * Vector index data for persistence
 */
@Serializable
private data class VectorIndexData(
    val vectors: List<StoredVector>,
    val documentIndex: Map<String, List<String>>,
    val lastUpdated: Long
)
