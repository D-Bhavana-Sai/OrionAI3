package com.example.orionai3.rag

import android.content.Context
import android.util.Log
import com.example.orionai3.filepicker.SelectedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Main RAG service that orchestrates document processing, embedding generation,
 * vector storage, and retrieval-augmented generation using Gemini AI
 */
class RAGService(
    private val context: Context,
    private val geminiApiKey: String
) {
    private val documentProcessor = DocumentProcessor(context)
    private val embeddingsService = EmbeddingsService(EmbeddingProvider.GEMINI, geminiApiKey)
    private val vectorDatabase = VectorDatabase(context)

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _processingStatus = MutableStateFlow<String?>(null)
    val processingStatus: StateFlow<String?> = _processingStatus.asStateFlow()

    companion object {
        private const val TAG = "RAGService"
        private const val GEMINI_CHAT_URL = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
        private const val DEFAULT_MODEL = "gemini-2.5-flash"
        private const val MAX_CONTEXT_LENGTH = 4000 // tokens
        private const val DEFAULT_TOP_K = 4
    }

    /**
     * Ingest documents into the RAG system
     */
    suspend fun ingestDocuments(documents: List<SelectedFile>): IngestionResult = withContext(Dispatchers.IO) {
        try {
            _isProcessing.value = true
            _processingStatus.value = "Processing documents..."

            // Step 1: Process documents and create chunks
            val batchResult = documentProcessor.processDocuments(documents)
            if (batchResult.successfulDocuments == 0) {
                return@withContext IngestionResult.Error("Failed to process any documents", batchResult.errors)
            }

            _processingStatus.value = "Generating embeddings..."

            // Step 2: Generate embeddings for all chunks
            val embeddingResult = embeddingsService.generateEmbeddings(batchResult.chunks)
            val embeddings = when (embeddingResult) {
                is EmbeddingResult.Success -> embeddingResult.embeddings
                is EmbeddingResult.Error -> {
                    return@withContext IngestionResult.Error("Failed to generate embeddings: ${embeddingResult.message}")
                }
            }

            _processingStatus.value = "Storing in vector database..."

            // Step 3: Store embeddings in vector database
            val chunksMap = batchResult.chunks.associateBy { it.chunkId }
            val storageResult = vectorDatabase.storeEmbeddings(embeddings, chunksMap)

            when (storageResult) {
                is StorageResult.Success -> {
                    Log.d(TAG, "Ingestion completed: ${storageResult.storedCount} vectors stored")

                    val stats = IngestionStats(
                        totalDocuments = documents.size,
                        successfulDocuments = batchResult.successfulDocuments,
                        totalChunks = batchResult.chunks.size,
                        storedVectors = storageResult.storedCount,
                        processingErrors = batchResult.errors + (embeddingResult as? EmbeddingResult.Success)?.errors.orEmpty() + storageResult.errors
                    )

                    IngestionResult.Success(stats)
                }
                is StorageResult.Error -> {
                    IngestionResult.Error("Failed to store vectors: ${storageResult.message}")
                }
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error during document ingestion", e)
            IngestionResult.Error("Ingestion failed: ${e.message}")
        } finally {
            _isProcessing.value = false
            _processingStatus.value = null
        }
    }

    /**
     * Generate answer using RAG pipeline
     */
    suspend fun generateAnswer(
        query: String,
        conversationHistory: List<ChatMessage> = emptyList(),
        topK: Int = DEFAULT_TOP_K,
        useMMR: Boolean = true
    ): RAGResult = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Generating RAG answer for query: ${query.take(100)}")

            // Step 1: Generate embedding for the query
            val queryEmbeddingResult = embeddingsService.generateQueryEmbedding(query)
            val queryEmbedding = when (queryEmbeddingResult) {
                is QueryEmbeddingResult.Success -> queryEmbeddingResult.embedding
                is QueryEmbeddingResult.Error -> {
                    return@withContext RAGResult.Error("Failed to generate query embedding: ${queryEmbeddingResult.message}")
                }
            }

            // Step 2: Search for similar document chunks
            val searchResult = if (useMMR) {
                vectorDatabase.searchWithMMR(
                    queryEmbedding = queryEmbedding,
                    topK = topK,
                    lambda = 0.7f
                )
            } else {
                vectorDatabase.searchSimilar(
                    queryEmbedding = queryEmbedding,
                    topK = topK
                )
            }

            val retrievedChunks = when (searchResult) {
                is SearchResult.Success -> searchResult.results
                is SearchResult.Error -> {
                    Log.w(TAG, "Vector search failed: ${searchResult.message}")
                    emptyList()
                }
            }

            // Step 3: Build context from retrieved chunks
            val context = buildContext(retrievedChunks)

            // Step 4: Generate prompt with context and conversation history
            val prompt = buildRAGPrompt(query, context, conversationHistory)

            // Step 5: Call LLM to generate response
            val llmResult = callLLM(prompt)
            when (llmResult) {
                is LLMResult.Success -> {
                    val sources = retrievedChunks.map { result ->
                        SourceReference(
                            chunkId = result.vectorId,
                            fileName = result.vector.metadata.fileName,
                            text = result.vector.metadata.text.take(200) + "...",
                            similarity = result.similarity,
                            chunkIndex = result.vector.metadata.chunkIndex
                        )
                    }

                    RAGResult.Success(
                        answer = llmResult.response,
                        sources = sources,
                        retrievedChunks = retrievedChunks.size,
                        hasContext = context.isNotBlank()
                    )
                }
                is LLMResult.Error -> {
                    RAGResult.Error("Failed to generate response: ${llmResult.message}")
                }
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error in RAG pipeline", e)
            RAGResult.Error("RAG failed: ${e.message}")
        }
    }

    /**
     * Build context string from retrieved chunks
     */
    private fun buildContext(retrievedChunks: List<SimilarityResult>): String {
        if (retrievedChunks.isEmpty()) return ""

        val contextBuilder = StringBuilder()

        retrievedChunks.forEachIndexed { index, result ->
            val chunk = result.vector.metadata
            contextBuilder.append("Source ${index + 1} [${chunk.fileName}]:\n")
            contextBuilder.append(chunk.text.trim())
            contextBuilder.append("\n\n")
        }

        return contextBuilder.toString().trim()
    }

    /**
     * Build RAG prompt with system instructions, context, and query
     */
    private fun buildRAGPrompt(
        query: String,
        context: String,
        conversationHistory: List<ChatMessage>
    ): List<ChatMessage> {
        val messages = mutableListOf<ChatMessage>()

        // System message with RAG instructions
        val systemMessage = if (context.isNotBlank()) {
            """
            You are a helpful AI assistant. Answer the user's question using ONLY the information provided in the context below. 

            IMPORTANT RULES:
            1. Only use information from the provided context to answer questions
            2. If the context doesn't contain enough information to answer the question, say "I don't have enough information in the provided documents to answer that question"
            3. Always cite your sources by mentioning the source file name when referencing information
            4. Be concise but comprehensive in your answers
            5. If you're uncertain about something, acknowledge the uncertainty

            Context:
            $context
            """.trimIndent()
        } else {
            """
            You are a helpful AI assistant. I don't have any specific documents or context to reference for this question, 
            so I'll answer based on my general knowledge. Please note that for document-specific questions, 
            you may want to provide relevant documents first.
            """.trimIndent()
        }

        messages.add(ChatMessage(role = "system", content = systemMessage))

        // Add conversation history (keep it limited to avoid token limits)
        val recentHistory = conversationHistory.takeLast(6) // Keep last 3 exchanges
        messages.addAll(recentHistory)

        // Add current query
        messages.add(ChatMessage(role = "user", content = query))

        return messages
    }

    /**
     * Call Gemini LLM with the constructed prompt
     */
    private suspend fun callLLM(messages: List<ChatMessage>): LLMResult {
        try {
            // Convert ChatMessage format to Gemini format
            val systemMessage = messages.find { it.role == "system" }?.content ?: ""
            val conversationMessages = messages.filter { it.role != "system" }

            // Build the final prompt for Gemini
            val finalPrompt = buildString {
                if (systemMessage.isNotEmpty()) {
                    append(systemMessage)
                    append("\n\n")
                }

                conversationMessages.forEach { message ->
                    when (message.role) {
                        "user" -> append("User: ${message.content}\n\n")
                        "assistant" -> append("Assistant: ${message.content}\n\n")
                    }
                }
            }

            val request = GeminiChatRequest(
                contents = listOf(
                    GeminiContent(
                        parts = listOf(GeminiPart(text = finalPrompt))
                    )
                ),
                generationConfig = GeminiGenerationConfig(
                    temperature = 0.3f, // Lower temperature for more focused, factual responses
                    topP = 0.9f,
                    maxOutputTokens = 1000
                )
            )

            val requestBody = json.encodeToString(request)
                .toRequestBody("application/json".toMediaType())

            val httpRequest = Request.Builder()
                .url("$GEMINI_CHAT_URL?key=$geminiApiKey")
                .addHeader("Content-Type", "application/json")
                .post(requestBody)
                .build()

            val response = httpClient.newCall(httpRequest).execute()

            if (!response.isSuccessful) {
                val errorBody = response.body?.string() ?: ""
                return LLMResult.Error("Gemini API error: ${response.code} - $errorBody")
            }

            val responseBody = response.body?.string() ?: ""
            val chatResponse = json.decodeFromString<GeminiChatResponse>(responseBody)

            val content = chatResponse.candidates?.firstOrNull()?.content?.parts?.firstOrNull()?.text
                ?: return LLMResult.Error("No response content from Gemini")

            return LLMResult.Success(content.trim())

        } catch (e: Exception) {
            Log.e(TAG, "Error calling Gemini LLM", e)
            return LLMResult.Error("Gemini LLM call failed: ${e.message}")
        }
    }

    /**
     * Delete documents from the RAG system
     */
    suspend fun deleteDocument(documentId: String): Boolean {
        return vectorDatabase.deleteDocument(documentId)
    }

    /**
     * Get RAG system statistics
     */
    fun getStats(): RAGStats {
        val dbStats = vectorDatabase.getStats()
        return RAGStats(
            totalDocuments = dbStats.totalDocuments,
            totalChunks = dbStats.totalVectors,
            avgChunksPerDocument = dbStats.avgVectorsPerDocument,
            databaseSize = dbStats.sizeOnDisk,
            lastUpdated = dbStats.lastUpdated
        )
    }

    /**
     * Search documents by content (without LLM generation)
     */
    suspend fun searchDocuments(
        query: String,
        topK: Int = 10,
        useMMR: Boolean = true
    ): DocumentSearchResult = withContext(Dispatchers.IO) {
        try {
            val queryEmbeddingResult = embeddingsService.generateQueryEmbedding(query)
            val queryEmbedding = when (queryEmbeddingResult) {
                is QueryEmbeddingResult.Success -> queryEmbeddingResult.embedding
                is QueryEmbeddingResult.Error -> {
                    return@withContext DocumentSearchResult.Error("Failed to generate query embedding: ${queryEmbeddingResult.message}")
                }
            }

            val searchResult = if (useMMR) {
                vectorDatabase.searchWithMMR(queryEmbedding, topK)
            } else {
                vectorDatabase.searchSimilar(queryEmbedding, topK)
            }

            when (searchResult) {
                is SearchResult.Success -> {
                    val results = searchResult.results.map { result ->
                        DocumentSearchMatch(
                            chunkId = result.vectorId,
                            documentId = result.vector.documentId,
                            fileName = result.vector.metadata.fileName,
                            text = result.vector.metadata.text,
                            similarity = result.similarity,
                            chunkIndex = result.vector.metadata.chunkIndex
                        )
                    }
                    DocumentSearchResult.Success(results)
                }
                is SearchResult.Error -> {
                    DocumentSearchResult.Error(searchResult.message)
                }
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error searching documents", e)
            DocumentSearchResult.Error("Document search failed: ${e.message}")
        }
    }

    /**
     * Clear all documents from the RAG system
     */
    suspend fun clearAllDocuments(): Boolean {
        return vectorDatabase.clearAll()
    }

    /**
     * Clean up resources
     */
    fun cleanup() {
        embeddingsService.cleanup()
        httpClient.dispatcher.executorService.shutdown()
    }
}

/**
 * RAG ingestion result
 */
sealed class IngestionResult {
    data class Success(val stats: IngestionStats) : IngestionResult()
    data class Error(val message: String, val errors: List<String> = emptyList()) : IngestionResult()
}

/**
 * RAG generation result
 */
sealed class RAGResult {
    data class Success(
        val answer: String,
        val sources: List<SourceReference>,
        val retrievedChunks: Int,
        val hasContext: Boolean
    ) : RAGResult()

    data class Error(val message: String) : RAGResult()
}

/**
 * Document search result
 */
sealed class DocumentSearchResult {
    data class Success(val matches: List<DocumentSearchMatch>) : DocumentSearchResult()
    data class Error(val message: String) : DocumentSearchResult()
}

/**
 * LLM call result
 */
sealed class LLMResult {
    data class Success(val response: String) : LLMResult()
    data class Error(val message: String) : LLMResult()
}

/**
 * Ingestion statistics
 */
data class IngestionStats(
    val totalDocuments: Int,
    val successfulDocuments: Int,
    val totalChunks: Int,
    val storedVectors: Int,
    val processingErrors: List<String>
)

/**
 * RAG system statistics
 */
data class RAGStats(
    val totalDocuments: Int,
    val totalChunks: Int,
    val avgChunksPerDocument: Float,
    val databaseSize: Long,
    val lastUpdated: Long
)

/**
 * Source reference for citations
 */
data class SourceReference(
    val chunkId: String,
    val fileName: String,
    val text: String,
    val similarity: Float,
    val chunkIndex: Int
)

/**
 * Document search match
 */
data class DocumentSearchMatch(
    val chunkId: String,
    val documentId: String,
    val fileName: String,
    val text: String,
    val similarity: Float,
    val chunkIndex: Int
)

/**
 * Chat message for conversation
 */
@Serializable
data class ChatMessage(
    val role: String, // "system", "user", "assistant"
    val content: String
)

// Gemini Chat API models
@Serializable
data class GeminiChatRequest(
    val contents: List<GeminiContent>,
    val generationConfig: GeminiGenerationConfig? = null
)

@Serializable
data class GeminiContent(
    val parts: List<GeminiPart>
)

@Serializable
data class GeminiPart(
    val text: String
)

@Serializable
data class GeminiGenerationConfig(
    val temperature: Float? = null,
    val topP: Float? = null,
    val maxOutputTokens: Int? = null
)

@Serializable
data class GeminiChatResponse(
    val candidates: List<GeminiCandidate>?
)

@Serializable
data class GeminiCandidate(
    val content: GeminiContent
)

// OpenAI API models
@Serializable
data class OpenAIChatRequest(
    val model: String,
    val messages: List<ChatMessage>,
    val max_tokens: Int,
    val temperature: Float,
    val top_p: Float
)

@Serializable
data class OpenAIChatResponse(
    val choices: List<ChatChoice>
)

@Serializable
data class ChatChoice(
    val message: ChatMessage
)
