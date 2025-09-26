package com.example.orionai3.rag

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.orionai3.filepicker.SelectedFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Document processor for RAG pipeline
 * Handles text extraction, cleaning, and chunking
 */
class DocumentProcessor(private val context: Context) {

    companion object {
        private const val TAG = "DocumentProcessor"
        private const val DEFAULT_CHUNK_SIZE = 800 // tokens (approx 600 words)
        private const val DEFAULT_OVERLAP = 100 // tokens overlap
        private const val MAX_CHUNK_SIZE = 1500 // maximum chunk size
    }

    /**
     * Process a document for RAG ingestion
     */
    suspend fun processDocument(
        selectedFile: SelectedFile,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
        overlap: Int = DEFAULT_OVERLAP
    ): DocumentProcessingResult = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Processing document: ${selectedFile.name}")

            // Extract text content
            val textContent = extractTextContent(selectedFile)
            if (textContent.isBlank()) {
                return@withContext DocumentProcessingResult.Error("No text content found in document")
            }

            // Clean and normalize text
            val cleanedText = cleanText(textContent)

            // Create document metadata
            val documentMetadata = DocumentMetadata(
                documentId = UUID.randomUUID().toString(),
                fileName = selectedFile.name,
                fileSize = selectedFile.size,
                mimeType = selectedFile.mimeType,
                processedAt = System.currentTimeMillis(),
                totalCharacters = cleanedText.length,
                language = detectLanguage(cleanedText)
            )

            // Chunk the document
            val chunks = chunkDocument(cleanedText, chunkSize, overlap, documentMetadata)

            Log.d(TAG, "Document processed: ${chunks.size} chunks created")

            DocumentProcessingResult.Success(
                documentMetadata = documentMetadata,
                chunks = chunks,
                originalText = cleanedText
            )

        } catch (e: Exception) {
            Log.e(TAG, "Error processing document: ${selectedFile.name}", e)
            DocumentProcessingResult.Error("Failed to process document: ${e.message}")
        }
    }

    /**
     * Extract text content from various file types
     */
    private suspend fun extractTextContent(selectedFile: SelectedFile): String {
        return when {
            selectedFile.mimeType.startsWith("text/") -> extractFromTextFile(selectedFile.uri)
            selectedFile.mimeType == "application/pdf" -> extractFromPDF(selectedFile.uri)
            selectedFile.mimeType.contains("document") -> extractFromDocument(selectedFile.uri)
            selectedFile.mimeType.startsWith("image/") -> extractFromImage(selectedFile.uri)
            else -> ""
        }
    }

    /**
     * Extract text from plain text files
     */
    private suspend fun extractFromTextFile(uri: Uri): String {
        return try {
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                inputStream.bufferedReader().use { it.readText() }
            } ?: ""
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting text from file", e)
            ""
        }
    }

    /**
     * Extract text from PDF files
     * Note: This is a placeholder - in production, use a library like PDFBox or Apache Tika
     */
    private suspend fun extractFromPDF(uri: Uri): String {
        // TODO: Implement PDF text extraction
        // For now, return empty string - you would integrate with PDFBox or send to server
        Log.w(TAG, "PDF text extraction not implemented - consider using PDFBox or server-side processing")
        return ""
    }

    /**
     * Extract text from document files (Word, etc.)
     * Note: This is a placeholder - in production, use Apache Tika or similar
     */
    private suspend fun extractFromDocument(uri: Uri): String {
        // TODO: Implement document text extraction
        Log.w(TAG, "Document text extraction not implemented - consider using Apache Tika")
        return ""
    }

    /**
     * Extract text from images using OCR
     * Note: This is a placeholder - in production, use ML Kit or Tesseract
     */
    private suspend fun extractFromImage(uri: Uri): String {
        // TODO: Implement OCR text extraction
        Log.w(TAG, "OCR text extraction not implemented - consider using ML Kit or Tesseract")
        return ""
    }

    /**
     * Clean and normalize text content
     */
    private fun cleanText(text: String): String {
        return text
            // Remove excessive whitespace
            .replace(Regex("\\s+"), " ")
            // Remove special characters but keep punctuation
            .replace(Regex("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F\\x7F]"), "")
            // Normalize quotes - fix the regex pattern
            .replace(Regex("[\u201C\u201D\u2018\u2019`]"), "\"")
            // Remove multiple consecutive punctuation
            .replace(Regex("([.!?]){2,}"), "$1")
            .trim()
    }

    /**
     * Detect language of the text (simplified implementation)
     */
    private fun detectLanguage(text: String): String {
        // Simple heuristic-based language detection
        // In production, use a proper language detection library
        val sample = text.take(1000).lowercase()

        return when {
            sample.contains(Regex("\\b(the|and|or|but|in|on|at|to|for|of|with|by)\\b")) -> "en"
            sample.contains(Regex("\\b(et|le|la|les|de|du|des|un|une|dans|sur|avec)\\b")) -> "fr"
            sample.contains(Regex("\\b(der|die|das|und|oder|aber|in|auf|an|zu|für|von|mit)\\b")) -> "de"
            sample.contains(Regex("\\b(el|la|los|las|y|o|pero|en|de|con|por|para)\\b")) -> "es"
            else -> "unknown"
        }
    }

    /**
     * Chunk document into smaller pieces for vector storage
     */
    private fun chunkDocument(
        text: String,
        chunkSize: Int,
        overlap: Int,
        documentMetadata: DocumentMetadata
    ): List<DocumentChunk> {
        val chunks = mutableListOf<DocumentChunk>()
        val sentences = splitIntoSentences(text)

        var currentChunk = StringBuilder()
        var currentTokenCount = 0
        var chunkIndex = 0
        var startPosition = 0

        for ((sentenceIndex, sentence) in sentences.withIndex()) {
            val sentenceTokens = estimateTokenCount(sentence)

            // If adding this sentence would exceed chunk size, finalize current chunk
            if (currentTokenCount + sentenceTokens > chunkSize && currentChunk.isNotEmpty()) {
                val chunkText = currentChunk.toString().trim()
                chunks.add(createChunk(chunkText, chunkIndex, startPosition, documentMetadata))

                // Start new chunk with overlap
                val overlapText = getOverlapText(chunkText, overlap)
                currentChunk = StringBuilder(overlapText)
                currentTokenCount = estimateTokenCount(overlapText)
                chunkIndex++
                startPosition += chunkText.length - overlapText.length
            }

            currentChunk.append(sentence).append(" ")
            currentTokenCount += sentenceTokens
        }

        // Add final chunk if not empty
        if (currentChunk.isNotEmpty()) {
            chunks.add(createChunk(currentChunk.toString().trim(), chunkIndex, startPosition, documentMetadata))
        }

        return chunks
    }

    /**
     * Split text into sentences
     */
    private fun splitIntoSentences(text: String): List<String> {
        // Simple sentence splitting - in production, use a proper NLP library
        return text.split(Regex("(?<=[.!?])\\s+(?=[A-Z])"))
            .filter { it.isNotBlank() }
    }

    /**
     * Estimate token count (rough approximation: 1 token ≈ 0.75 words)
     */
    private fun estimateTokenCount(text: String): Int {
        val wordCount = text.split(Regex("\\s+")).size
        return (wordCount * 1.33).toInt() // Approximate token count
    }

    /**
     * Get overlap text from the end of a chunk
     */
    private fun getOverlapText(chunkText: String, overlapTokens: Int): String {
        val words = chunkText.split(Regex("\\s+"))
        val overlapWords = (overlapTokens * 0.75).toInt()

        return if (words.size > overlapWords) {
            words.takeLast(overlapWords).joinToString(" ")
        } else {
            chunkText
        }
    }

    /**
     * Create a document chunk
     */
    private fun createChunk(
        text: String,
        chunkIndex: Int,
        startPosition: Int,
        documentMetadata: DocumentMetadata
    ): DocumentChunk {
        return DocumentChunk(
            chunkId = "${documentMetadata.documentId}_chunk_$chunkIndex",
            documentId = documentMetadata.documentId,
            chunkIndex = chunkIndex,
            text = text,
            tokenCount = estimateTokenCount(text),
            startPosition = startPosition,
            endPosition = startPosition + text.length,
            metadata = ChunkMetadata(
                fileName = documentMetadata.fileName,
                mimeType = documentMetadata.mimeType,
                language = documentMetadata.language,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    /**
     * Batch process multiple documents
     */
    suspend fun processDocuments(
        documents: List<SelectedFile>,
        chunkSize: Int = DEFAULT_CHUNK_SIZE,
        overlap: Int = DEFAULT_OVERLAP
    ): BatchProcessingResult {
        val results = mutableListOf<DocumentProcessingResult>()
        val errors = mutableListOf<String>()

        for (document in documents) {
            val result = processDocument(document, chunkSize, overlap)
            results.add(result)

            if (result is DocumentProcessingResult.Error) {
                errors.add("${document.name}: ${result.message}")
            }
        }

        val successfulResults = results.filterIsInstance<DocumentProcessingResult.Success>()
        val allChunks = successfulResults.flatMap { it.chunks }
        val allDocuments = successfulResults.map { it.documentMetadata }

        return BatchProcessingResult(
            documents = allDocuments,
            chunks = allChunks,
            totalDocuments = documents.size,
            successfulDocuments = successfulResults.size,
            errors = errors
        )
    }
}

/**
 * Document processing result
 */
sealed class DocumentProcessingResult {
    data class Success(
        val documentMetadata: DocumentMetadata,
        val chunks: List<DocumentChunk>,
        val originalText: String
    ) : DocumentProcessingResult()

    data class Error(val message: String) : DocumentProcessingResult()
}

/**
 * Batch processing result
 */
data class BatchProcessingResult(
    val documents: List<DocumentMetadata>,
    val chunks: List<DocumentChunk>,
    val totalDocuments: Int,
    val successfulDocuments: Int,
    val errors: List<String>
)

/**
 * Document metadata
 */
data class DocumentMetadata(
    val documentId: String,
    val fileName: String,
    val fileSize: Long,
    val mimeType: String,
    val processedAt: Long,
    val totalCharacters: Int,
    val language: String
)

/**
 * Document chunk
 */
data class DocumentChunk(
    val chunkId: String,
    val documentId: String,
    val chunkIndex: Int,
    val text: String,
    val tokenCount: Int,
    val startPosition: Int,
    val endPosition: Int,
    val metadata: ChunkMetadata
)

/**
 * Chunk metadata
 */
data class ChunkMetadata(
    val fileName: String,
    val mimeType: String,
    val language: String,
    val createdAt: Long
)
