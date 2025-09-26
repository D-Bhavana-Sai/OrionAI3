package com.example.orionai3.rag

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.math.sqrt

/**
 * Embeddings service for generating and managing vector embeddings
 * Supports multiple providers: Gemini, OpenAI, Cohere, local models
 */
class EmbeddingsService(
    private val provider: EmbeddingProvider = EmbeddingProvider.GEMINI,
    private val apiKey: String
) {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    companion object {
        private const val TAG = "EmbeddingsService"

        // API endpoints
        private const val OPENAI_EMBEDDINGS_URL = "https://api.openai.com/v1/embeddings"
        private const val COHERE_EMBEDDINGS_URL = "https://api.cohere.ai/v1/embed"
        private const val GEMINI_EMBEDDINGS_URL = "https://generativelanguage.googleapis.com/v1beta/models/embedding-001:embedText"

        // Model configurations
        private const val OPENAI_MODEL = "text-embedding-3-small" // 1536 dimensions, cost-effective
        private const val COHERE_MODEL = "embed-english-v3.0"
        private const val GEMINI_MODEL = "models/embedding-001"

        private const val BATCH_SIZE = 100 // Process embeddings in batches
        private const val MAX_TEXT_LENGTH = 8000 // Max characters per embedding request
    }

    /**
     * Generate embeddings for a list of text chunks
     */
    suspend fun generateEmbeddings(chunks: List<DocumentChunk>): EmbeddingResult = withContext(Dispatchers.IO) {
        try {
            val embeddings = mutableListOf<DocumentEmbedding>()
            val errors = mutableListOf<String>()

            // Process in batches to avoid API limits
            chunks.chunked(BATCH_SIZE).forEach { batch ->
                val batchResult = generateEmbeddingBatch(batch)
                when (batchResult) {
                    is BatchEmbeddingResult.Success -> {
                        embeddings.addAll(batchResult.embeddings)
                    }
                    is BatchEmbeddingResult.Error -> {
                        errors.add(batchResult.message)
                        Log.e(TAG, "Batch embedding error: ${batchResult.message}")
                    }
                }
            }

            if (embeddings.isEmpty()) {
                EmbeddingResult.Error("Failed to generate any embeddings")
            } else {
                EmbeddingResult.Success(embeddings, errors)
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error generating embeddings", e)
            EmbeddingResult.Error("Failed to generate embeddings: ${e.message}")
        }
    }

    /**
     * Generate embeddings for a batch of chunks
     */
    private suspend fun generateEmbeddingBatch(chunks: List<DocumentChunk>): BatchEmbeddingResult {
        return when (provider) {
            EmbeddingProvider.GEMINI -> generateGeminiEmbeddings(chunks)
            EmbeddingProvider.OPENAI -> generateOpenAIEmbeddings(chunks)
            EmbeddingProvider.COHERE -> generateCohereEmbeddings(chunks)
            EmbeddingProvider.LOCAL -> generateLocalEmbeddings(chunks)
        }
    }

    /**
     * Generate OpenAI embeddings
     */
    private suspend fun generateOpenAIEmbeddings(chunks: List<DocumentChunk>): BatchEmbeddingResult {
        try {
            val texts = chunks.map { truncateText(it.text) }

            val request = OpenAIEmbeddingRequest(
                input = texts,
                model = OPENAI_MODEL
            )

            val requestBody = json.encodeToString(request)
                .toRequestBody("application/json".toMediaType())

            val httpRequest = Request.Builder()
                .url(OPENAI_EMBEDDINGS_URL)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .post(requestBody)
                .build()

            val response = httpClient.newCall(httpRequest).execute()

            if (!response.isSuccessful) {
                return BatchEmbeddingResult.Error("OpenAI API error: ${response.code} ${response.message}")
            }

            val responseBody = response.body?.string() ?: ""
            val embeddingResponse = json.decodeFromString<OpenAIEmbeddingResponse>(responseBody)

            val embeddings = chunks.mapIndexed { index, chunk ->
                val embedding = embeddingResponse.data.getOrNull(index)?.embedding
                    ?: return BatchEmbeddingResult.Error("Missing embedding for chunk ${chunk.chunkId}")

                DocumentEmbedding(
                    chunkId = chunk.chunkId,
                    documentId = chunk.documentId,
                    embedding = embedding,
                    model = OPENAI_MODEL,
                    dimensions = embedding.size,
                    createdAt = System.currentTimeMillis()
                )
            }

            return BatchEmbeddingResult.Success(embeddings)

        } catch (e: Exception) {
            Log.e(TAG, "OpenAI embedding error", e)
            return BatchEmbeddingResult.Error("OpenAI embedding failed: ${e.message}")
        }
    }

    /**
     * Generate Cohere embeddings
     */
    private suspend fun generateCohereEmbeddings(chunks: List<DocumentChunk>): BatchEmbeddingResult {
        try {
            val texts = chunks.map { truncateText(it.text) }

            val request = CohereEmbeddingRequest(
                texts = texts,
                model = COHERE_MODEL,
                input_type = "search_document"
            )

            val requestBody = json.encodeToString(request)
                .toRequestBody("application/json".toMediaType())

            val httpRequest = Request.Builder()
                .url(COHERE_EMBEDDINGS_URL)
                .addHeader("Authorization", "Bearer $apiKey")
                .addHeader("Content-Type", "application/json")
                .post(requestBody)
                .build()

            val response = httpClient.newCall(httpRequest).execute()

            if (!response.isSuccessful) {
                return BatchEmbeddingResult.Error("Cohere API error: ${response.code} ${response.message}")
            }

            val responseBody = response.body?.string() ?: ""
            val embeddingResponse = json.decodeFromString<CohereEmbeddingResponse>(responseBody)

            val embeddings = chunks.mapIndexed { index, chunk ->
                val embedding = embeddingResponse.embeddings.getOrNull(index)
                    ?: return BatchEmbeddingResult.Error("Missing embedding for chunk ${chunk.chunkId}")

                DocumentEmbedding(
                    chunkId = chunk.chunkId,
                    documentId = chunk.documentId,
                    embedding = embedding,
                    model = COHERE_MODEL,
                    dimensions = embedding.size,
                    createdAt = System.currentTimeMillis()
                )
            }

            return BatchEmbeddingResult.Success(embeddings)

        } catch (e: Exception) {
            Log.e(TAG, "Cohere embedding error", e)
            return BatchEmbeddingResult.Error("Cohere embedding failed: ${e.message}")
        }
    }

    /**
     * Generate Gemini embeddings
     */
    private suspend fun generateGeminiEmbeddings(chunks: List<DocumentChunk>): BatchEmbeddingResult {
        // Gemini API processes one text at a time
        val embeddings = mutableListOf<DocumentEmbedding>()

        for (chunk in chunks) {
            try {
                val request = GeminiEmbeddingRequest(
                    text = GeminiTextInput(text = truncateText(chunk.text))
                )

                val requestBody = json.encodeToString(request)
                    .toRequestBody("application/json".toMediaType())

                val httpRequest = Request.Builder()
                    .url("$GEMINI_EMBEDDINGS_URL?key=$apiKey")
                    .addHeader("Content-Type", "application/json")
                    .post(requestBody)
                    .build()

                val response = httpClient.newCall(httpRequest).execute()

                if (!response.isSuccessful) {
                    return BatchEmbeddingResult.Error("Gemini API error: ${response.code} ${response.message}")
                }

                val responseBody = response.body?.string() ?: ""
                val embeddingResponse = json.decodeFromString<GeminiEmbeddingResponse>(responseBody)

                embeddings.add(
                    DocumentEmbedding(
                        chunkId = chunk.chunkId,
                        documentId = chunk.documentId,
                        embedding = embeddingResponse.embedding.values,
                        model = GEMINI_MODEL,
                        dimensions = embeddingResponse.embedding.values.size,
                        createdAt = System.currentTimeMillis()
                    )
                )

                // Add small delay to respect rate limits
                delay(100)

            } catch (e: Exception) {
                Log.e(TAG, "Gemini embedding error for chunk ${chunk.chunkId}", e)
                return BatchEmbeddingResult.Error("Gemini embedding failed: ${e.message}")
            }
        }

        return BatchEmbeddingResult.Success(embeddings)
    }

    /**
     * Generate local embeddings (placeholder for on-device models)
     */
    private suspend fun generateLocalEmbeddings(chunks: List<DocumentChunk>): BatchEmbeddingResult {
        // TODO: Implement local embedding generation using TensorFlow Lite or similar
        Log.w(TAG, "Local embeddings not implemented - use cloud provider")
        return BatchEmbeddingResult.Error("Local embeddings not implemented")
    }

    /**
     * Generate embedding for a single query text
     */
    suspend fun generateQueryEmbedding(queryText: String): QueryEmbeddingResult = withContext(Dispatchers.IO) {
        try {
            val truncatedText = truncateText(queryText)

            when (provider) {
                EmbeddingProvider.GEMINI -> {
                    val request = GeminiEmbeddingRequest(
                        text = GeminiTextInput(text = truncatedText)
                    )

                    val requestBody = json.encodeToString(request)
                        .toRequestBody("application/json".toMediaType())

                    val httpRequest = Request.Builder()
                        .url("$GEMINI_EMBEDDINGS_URL?key=$apiKey")
                        .addHeader("Content-Type", "application/json")
                        .post(requestBody)
                        .build()

                    val response = httpClient.newCall(httpRequest).execute()

                    if (!response.isSuccessful) {
                        return@withContext QueryEmbeddingResult.Error("Gemini API error: ${response.code}")
                    }

                    val responseBody = response.body?.string() ?: ""
                    val embeddingResponse = json.decodeFromString<GeminiEmbeddingResponse>(responseBody)

                    val embedding = embeddingResponse.embedding.values
                    QueryEmbeddingResult.Success(embedding)
                }

                EmbeddingProvider.OPENAI -> {
                    val request = OpenAIEmbeddingRequest(
                        input = listOf(truncatedText),
                        model = OPENAI_MODEL
                    )

                    val requestBody = json.encodeToString(request)
                        .toRequestBody("application/json".toMediaType())

                    val httpRequest = Request.Builder()
                        .url(OPENAI_EMBEDDINGS_URL)
                        .addHeader("Authorization", "Bearer $apiKey")
                        .addHeader("Content-Type", "application/json")
                        .post(requestBody)
                        .build()

                    val response = httpClient.newCall(httpRequest).execute()

                    if (!response.isSuccessful) {
                        return@withContext QueryEmbeddingResult.Error("OpenAI API error: ${response.code}")
                    }

                    val responseBody = response.body?.string() ?: ""
                    val embeddingResponse = json.decodeFromString<OpenAIEmbeddingResponse>(responseBody)

                    val embedding = embeddingResponse.data.firstOrNull()?.embedding
                        ?: return@withContext QueryEmbeddingResult.Error("No embedding returned")

                    QueryEmbeddingResult.Success(embedding)
                }

                EmbeddingProvider.COHERE -> {
                    val request = CohereEmbeddingRequest(
                        texts = listOf(truncatedText),
                        model = COHERE_MODEL,
                        input_type = "search_query"
                    )

                    val requestBody = json.encodeToString(request)
                        .toRequestBody("application/json".toMediaType())

                    val httpRequest = Request.Builder()
                        .url(COHERE_EMBEDDINGS_URL)
                        .addHeader("Authorization", "Bearer $apiKey")
                        .addHeader("Content-Type", "application/json")
                        .post(requestBody)
                        .build()

                    val response = httpClient.newCall(httpRequest).execute()

                    if (!response.isSuccessful) {
                        return@withContext QueryEmbeddingResult.Error("Cohere API error: ${response.code}")
                    }

                    val responseBody = response.body?.string() ?: ""
                    val embeddingResponse = json.decodeFromString<CohereEmbeddingResponse>(responseBody)

                    val embedding = embeddingResponse.embeddings.firstOrNull()
                        ?: return@withContext QueryEmbeddingResult.Error("No embedding returned")

                    QueryEmbeddingResult.Success(embedding)
                }

                else -> QueryEmbeddingResult.Error("Provider not supported for query embedding")
            }

        } catch (e: Exception) {
            Log.e(TAG, "Query embedding error", e)
            QueryEmbeddingResult.Error("Query embedding failed: ${e.message}")
        }
    }

    /**
     * Calculate cosine similarity between two embeddings
     */
    fun cosineSimilarity(embedding1: List<Float>, embedding2: List<Float>): Float {
        if (embedding1.size != embedding2.size) return 0f

        val dotProduct = embedding1.zip(embedding2) { a, b -> a * b }.sum()
        val magnitude1 = sqrt(embedding1.sumOf { (it * it).toDouble() }.toFloat())
        val magnitude2 = sqrt(embedding2.sumOf { (it * it).toDouble() }.toFloat())

        return if (magnitude1 == 0f || magnitude2 == 0f) 0f else dotProduct / (magnitude1 * magnitude2)
    }

    /**
     * Truncate text to fit within API limits
     */
    private fun truncateText(text: String): String {
        return if (text.length > MAX_TEXT_LENGTH) {
            text.take(MAX_TEXT_LENGTH)
        } else {
            text
        }
    }

    fun cleanup() {
        httpClient.dispatcher.executorService.shutdown()
    }
}

/**
 * Embedding provider options
 */
enum class EmbeddingProvider {
    GEMINI,
    OPENAI,
    COHERE,
    LOCAL
}

/**
 * Embedding results
 */
sealed class EmbeddingResult {
    data class Success(val embeddings: List<DocumentEmbedding>, val errors: List<String>) : EmbeddingResult()
    data class Error(val message: String) : EmbeddingResult()
}

sealed class BatchEmbeddingResult {
    data class Success(val embeddings: List<DocumentEmbedding>) : BatchEmbeddingResult()
    data class Error(val message: String) : BatchEmbeddingResult()
}

sealed class QueryEmbeddingResult {
    data class Success(val embedding: List<Float>) : QueryEmbeddingResult()
    data class Error(val message: String) : QueryEmbeddingResult()
}

/**
 * Document embedding data
 */
data class DocumentEmbedding(
    val chunkId: String,
    val documentId: String,
    val embedding: List<Float>,
    val model: String,
    val dimensions: Int,
    val createdAt: Long
)

// API request/response models
@Serializable
data class OpenAIEmbeddingRequest(
    val input: List<String>,
    val model: String
)

@Serializable
data class OpenAIEmbeddingResponse(
    val data: List<OpenAIEmbeddingData>
)

@Serializable
data class OpenAIEmbeddingData(
    val embedding: List<Float>
)

@Serializable
data class CohereEmbeddingRequest(
    val texts: List<String>,
    val model: String,
    val input_type: String
)

@Serializable
data class CohereEmbeddingResponse(
    val embeddings: List<List<Float>>
)

@Serializable
data class GeminiEmbeddingRequest(
    val text: GeminiTextInput
)

@Serializable
data class GeminiTextInput(
    val text: String
)

@Serializable
data class GeminiEmbeddingResponse(
    val embedding: GeminiEmbedding
)

@Serializable
data class GeminiEmbedding(
    val values: List<Float>
)
