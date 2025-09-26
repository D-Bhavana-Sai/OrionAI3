package com.example.orionai3 // Must match the folder name

import android.app.Application
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.orionai3.data.ConversationSession
import com.example.orionai3.data.MessageRepository
import com.example.orionai3.filepicker.FilePickerService
import com.example.orionai3.filepicker.SelectedFile
import com.example.orionai3.speech.SpeechState
import com.example.orionai3.speech.SimpleSpeechToTextService
import com.example.orionai3.tts.TextToSpeechService
import com.example.orionai3.tts.TTSState
import com.example.orionai3.rag.RAGService
import com.example.orionai3.rag.RAGResult
import com.example.orionai3.rag.IngestionResult
import com.example.orionai3.rag.ChatMessage
import com.example.orionai3.rag.SourceReference
import com.example.orionai3.vision.ImageLabelerService
import com.example.orionai3.vision.ImageTextService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import retrofit2.HttpException
import java.util.Date
import java.text.SimpleDateFormat
import java.util.Locale

data class Message(
    val text: String,
    val isFromUser: Boolean,
    val timestamp: Date = Date(),
    val id: String = java.util.UUID.randomUUID().toString(),
    val sources: List<SourceReference> = emptyList(), // Added for RAG citations
    val hasContext: Boolean = false // Added to indicate if response used document context
)

class ChatViewModel(application: Application) : AndroidViewModel(application) {

    private val messageRepository = MessageRepository(application)
    private val speechToTextService = SimpleSpeechToTextService(application)
    private val textToSpeechService = TextToSpeechService(application)
    private val filePickerService = FilePickerService(application)

    // ML Kit image labeler (on-device fallback)
    private val imageLabelerService = ImageLabelerService(application)
    private val imageTextService = ImageTextService(application)

    // RAG service initialization - now using Gemini AI
    private val ragService = RAGService(
        context = application,
        geminiApiKey = getGeminiApiKey() // Use safe API key retrieval
    )

    val messages = mutableStateListOf<Message>()
    val isLoading = mutableStateOf(false)
    val conversationHistory: StateFlow<List<ConversationSession>> = messageRepository.conversationHistory

    // RAG-related states
    val isProcessingDocuments = mutableStateOf(false)
    val processingStatus = mutableStateOf<String?>(null)
    val ragStats = mutableStateOf<com.example.orionai3.rag.RAGStats?>(null)

    // Speech-to-Text related states
    val speechState: StateFlow<SpeechState> = speechToTextService.speechState
    val speechError: StateFlow<String?> = speechToTextService.error
    val partialSpeechResults: StateFlow<String> = speechToTextService.partialResults

    // Text-to-Speech related states
    val ttsState: StateFlow<TTSState> = textToSpeechService.ttsState
    val ttsError: StateFlow<String?> = textToSpeechService.error

    // File picker states
    val selectedFiles: StateFlow<List<SelectedFile>> = filePickerService.selectedFiles
    val isPickerProcessing: StateFlow<Boolean> = filePickerService.isProcessing
    val pickerError: StateFlow<String?> = filePickerService.error

    // Rate limiting variables
    private var lastRequestTime = 0L
    private val minDelayBetweenRequests = 1000L // 1 second minimum between requests

    /**
     * Safely get Gemini API key
     */
    private fun getGeminiApiKey(): String {
        // Prefer the generated BuildConfig field (app/build/generated/.../BuildConfig.java)
        val key = BuildConfig.GEMINI_API_KEY
        if (key.isBlank() || key == "your_gemini_api_key_here") {
            Log.w("ChatViewModel", "GEMINI_API_KEY is not configured in BuildConfig or uses placeholder")
            return "your_gemini_api_key_here"
        }
        return key
    }

    init {
        // Load existing messages from repository
        viewModelScope.launch {
            messageRepository.messages.collect { repositoryMessages ->
                messages.clear()
                messages.addAll(repositoryMessages)
            }
        }

        // Listen for completed speech recognition results and connect to LLM
        viewModelScope.launch {
            speechToTextService.recognizedText.collect { recognizedText ->
                if (recognizedText.isNotEmpty()) {
                    Log.d("ChatViewModel", "STT Output received: '$recognizedText' - Sending to LLM...")

                    // Clear the speech recognition result to prevent duplicate sends
                    speechToTextService.clearRecognizedText()

                    // Automatically send the recognized text to LLM
                    sendMessage(recognizedText)
                }
            }
        }

        // Listen for speech errors and provide user feedback (improved handling)
        viewModelScope.launch {
            speechToTextService.error.collect { error ->
                if (error != null) {
                    Log.w("ChatViewModel", "STT Error: $error")

                    // Only show critical errors in chat, not common "no speech detected" errors
                    if (!error.contains("No speech detected") && !error.contains("No speech was recognized")) {
                        val errorMessage = Message("🎤 Speech Error: $error", isFromUser = false)
                        addMessage(errorMessage)
                    }

                    // Auto-clear speech errors after 3 seconds to prevent spam
                    delay(3000)
                    speechToTextService.clearError()
                }
            }
        }

        // Listen for partial speech results to show real-time feedback
        viewModelScope.launch {
            speechToTextService.partialResults.collect { partialText ->
                if (partialText.isNotEmpty()) {
                    Log.d("ChatViewModel", "STT Partial: '$partialText'")
                    // Partial results are shown in UI through speechState
                }
            }
        }

        // Listen for TTS errors and log them
        viewModelScope.launch {
            textToSpeechService.error.collect { error ->
                if (error != null) {
                    Log.e("ChatViewModel", "TTS Error: $error")
                    // Clear TTS error after 3 seconds
                    delay(3000)
                    textToSpeechService.clearError()
                }
            }
        }

        // Observe RAG processing states
        viewModelScope.launch {
            ragService.isProcessing.collect { processing ->
                isProcessingDocuments.value = processing
            }
        }

        viewModelScope.launch {
            ragService.processingStatus.collect { status ->
                processingStatus.value = status
            }
        }

        // Update RAG stats periodically
        updateRAGStats()
    }

    fun sendMessage(userInput: String) {
        if (isLoading.value) {
            val errorMessage = Message("Please wait for the previous message to complete...", isFromUser = false)
            addMessage(errorMessage)
            return
        }

        val userMessage = Message(userInput, isFromUser = true)
        addMessage(userMessage)
        isLoading.value = true

        viewModelScope.launch {
            try {
                // Check if there are any image files selected
                val currentFiles = selectedFiles.value
                val imageFiles = currentFiles.filter { file ->
                    file.mimeType.startsWith("image/")
                }

                if (imageFiles.isNotEmpty()) {
                    // Handle image queries directly with Gemini Vision API
                    handleImageQuery(userInput, imageFiles)
                } else {
                    // Use RAG service for text-based queries
                    handleTextQuery(userInput)
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "API call failed", e)
                val errorMessage = when (e) {
                    is HttpException -> {
                        when (e.code()) {
                            400 -> "Invalid request. Please check your message and try again."
                            401 -> "Invalid API key. Please check your configuration."
                            403 -> "Access forbidden. Your API key may not have the required permissions."
                            429 -> "Rate limit exceeded. Please wait a moment before sending another message."
                            500 -> "Server error. Please try again later."
                            503 -> "Service temporarily unavailable. Please try again later."
                            else -> "Network error (${e.code()}). Please check your connection and try again."
                        }
                    }
                    is java.net.SocketTimeoutException -> "Request timed out. Please check your internet connection."
                    is java.net.UnknownHostException -> "No internet connection. Please check your network."
                    is java.net.ConnectException -> "Cannot connect to server. Please try again later."
                    else -> "Unexpected error: ${e.message ?: "Unknown error"}"
                }
                val message = Message(errorMessage, isFromUser = false)
                addMessage(message)
            } finally {
                isLoading.value = false
            }
        }
    }

    /**
     * Handle text-based queries using RAG
     */
    private suspend fun handleTextQuery(userInput: String) {
        // Convert messages to ChatMessage format for RAG
        val conversationHistory = messages.takeLast(10).map { message ->
            ChatMessage(
                role = if (message.isFromUser) "user" else "assistant",
                content = message.text
            )
        }.dropLast(1) // Remove the current user message

        // Use RAG for answer generation
        val ragResult = ragService.generateAnswer(
            query = userInput,
            conversationHistory = conversationHistory,
            topK = 4,
            useMMR = true
        )

        when (ragResult) {
            is RAGResult.Success -> {
                val botMessage = Message(
                    text = ragResult.answer,
                    isFromUser = false,
                    sources = ragResult.sources,
                    hasContext = ragResult.hasContext
                )
                addMessage(botMessage)

                // Show sources if available
                if (ragResult.sources.isNotEmpty()) {
                    val sourcesText = "📄 Sources: ${ragResult.sources.joinToString(", ") { it.fileName }}"
                    val sourcesMessage = Message(sourcesText, isFromUser = false)
                    addMessage(sourcesMessage)
                }

                // Speak the response if TTS is enabled
                if (textToSpeechService.isEnabled.value) {
                    textToSpeechService.speakAIResponse(ragResult.answer)
                }
            }
            is RAGResult.Error -> {
                val errorMessage = Message("❌ Failed to generate response: ${ragResult.message}", isFromUser = false)
                addMessage(errorMessage)
            }
        }
    }

    /**
     * Handle image-based queries directly with Gemini Vision API
     */
    private suspend fun handleImageQuery(userInput: String, imageFiles: List<SelectedFile>) {
        try {
            val apiKey = getGeminiApiKey()

            if (apiKey == "your_gemini_api_key_here") {
                val errorMessage = Message("❌ Please configure your Gemini API key to use image analysis", isFromUser = false)
                addMessage(errorMessage)
                return
            }

            // Log the API key for debugging (first few characters only)
            Log.d("ChatViewModel", "Using API key: ${apiKey.take(10)}...")

            // Process the first image (you can extend this to handle multiple images)
            val imageFile = imageFiles.first()
            val imageData = encodeImageToBase64(imageFile)

            if (imageData == null) {
                val errorMessage = Message("❌ Failed to process image. Please try another image.", isFromUser = false)
                addMessage(errorMessage)
                return
            }

            Log.d("ChatViewModel", "Image encoded successfully, size: ${imageData.length} characters")

            // Create parts for the request (image + text)
            val parts = listOf(
                Part(text = userInput),
                Part(inlineData = InlineData(
                    mimeType = imageFile.mimeType,
                    data = imageData
                ))
            )

            val request = GeminiRequest(
                contents = listOf(Content(parts = parts))
            )

            Log.d("ChatViewModel", "Starting image analysis request...")

            // Call Gemini API directly for vision with retry logic
            var response: GeminiResponse? = null
            var lastException: Exception? = null

            // Try up to 5 times with different approaches
            for (attempt in 1..5) {
                try {
                    Log.d("ChatViewModel", "Image API attempt $attempt/5")

                    // Add a small delay before each attempt except the first
                    if (attempt > 1) {
                        delay((1000L * attempt)) // Progressive delay
                        Log.d("ChatViewModel", "Waited ${1000 * attempt}ms before retry")
                    }

                    response = when (attempt) {
                        1, 3, 5 -> {
                            Log.d("ChatViewModel", "Trying gemini-2.5-flash model")
                            RetrofitClient.instance.generateContent(apiKey, request)
                        }
                        else -> {
                            Log.d("ChatViewModel", "Trying gemini-1.5-pro model")
                            RetrofitClient.instance.generateContentWithVision(apiKey, request)
                        }
                    }

                    Log.d("ChatViewModel", "API call successful on attempt $attempt")
                    break // Success, exit retry loop

                } catch (e: Exception) {
                    Log.w("ChatViewModel", "Image API attempt $attempt failed: ${e.javaClass.simpleName}: ${e.message}")
                    lastException = e

                    // Don't delay after the last attempt
                    if (attempt == 5) {
                        Log.e("ChatViewModel", "All retry attempts failed")
                    }
                }
            }

            if (response?.candidates?.isNotEmpty() == true) {
                val responseText = response.candidates.first().content.parts
                    .mapNotNull { it.text }
                    .joinToString(" ")

                if (responseText.isNotBlank()) {
                    Log.d("ChatViewModel", "Received valid response: ${responseText.take(100)}...")
                    val botMessage = Message(responseText, isFromUser = false)
                    addMessage(botMessage)

                    // Speak the response if TTS is enabled
                    if (textToSpeechService.isEnabled.value) {
                        textToSpeechService.speakAIResponse(responseText)
                    }

                    // Clear the selected image files after successful processing
                    filePickerService.clearFiles()
                } else {
                    Log.w("ChatViewModel", "Empty response received from API")
                    val errorMessage = Message("❌ No response generated for the image", isFromUser = false)
                    addMessage(errorMessage)
                }
            } else {
                Log.e("ChatViewModel", "No valid response after all attempts. Last exception: ${lastException?.message}")
                // Handle the case where all attempts failed
                // Try ML Kit on-device fallback for DNS/connection errors
                if (lastException is java.net.UnknownHostException || lastException is java.net.ConnectException) {
                    try {
                        Log.d("ChatViewModel", "Attempting on-device image labeling fallback")
                        val labels = imageLabelerService.labelImage(imageFile.uri, maxLabels = 5)
                        if (labels.isNotEmpty()) {
                            val labelText = labels.joinToString(", ") { (text, conf) -> "${'$'}{text} (${String.format("%.0f", conf * 100)}%)" }
                            val fallbackText = "🔎 (Offline) I think this image contains: ${labelText}."
                            addMessage(Message(fallbackText, isFromUser = false))
                            // Speak fallback if TTS enabled
                            if (textToSpeechService.isEnabled.value) {
                                textToSpeechService.speakAIResponse(fallbackText)
                            }
                            // Do not show network error if fallback worked
                            return
                        } else {
                            Log.w("ChatViewModel", "ML Kit returned no labels")
                            // Try OCR text extraction as a second fallback
                            try {
                                Log.d("ChatViewModel", "Attempting on-device OCR fallback")
                                val ocrText = imageTextService.recognizeText(imageFile.uri)
                                if (!ocrText.isNullOrBlank()) {
                                    val ocrMessage = "🔎 (Offline OCR) I read the following text from the image:\n${ocrText.take(1000)}"
                                    addMessage(Message(ocrMessage, isFromUser = false))
                                    if (textToSpeechService.isEnabled.value) {
                                        textToSpeechService.speakAIResponse(ocrMessage)
                                    }
                                    return
                                } else {
                                    Log.w("ChatViewModel", "OCR returned no text")
                                }
                            } catch (ocrErr: Exception) {
                                Log.w("ChatViewModel", "OCR failed: ${ocrErr.message}")
                            }
                        }
                    } catch (mlErr: Exception) {
                        Log.w("ChatViewModel", "ML Kit labeling failed: ${mlErr.message}")
                    }
                }

                val errorMessage = when (lastException) {
                    is java.net.UnknownHostException -> {
                        "❌ DNS Error: Cannot find Gemini AI servers. This might be a network configuration issue.\n\nTry:\n• Restart your app\n• Check if other apps can access the internet\n• Try switching between WiFi/Mobile data"
                    }
                    is java.net.SocketTimeoutException -> {
                        "❌ Timeout: The server took too long to respond.\n\nTry:\n• Check your internet speed\n• Try again in a moment"
                    }
                    is retrofit2.HttpException -> {
                        when (lastException.code()) {
                            400 -> "❌ Bad request: There might be an issue with the image format.\n\nTry:\n• Use a different image format (JPG/PNG)\n• Ensure image is not corrupted"
                            401 -> "❌ Authentication failed: API key issue.\n\nCheck:\n• API key is correct\n• API key has proper permissions"
                            403 -> "❌ Access denied: Your API key may not have permission for image analysis.\n\nCheck:\n• Enable Gemini API in Google Cloud Console\n• Verify billing is enabled"
                            429 -> "❌ Rate limit exceeded: Too many requests.\n\nTry:\n• Wait a few minutes\n• Reduce request frequency"
                            500, 502, 503 -> "❌ Google server error: Temporary issue on Google's side.\n\nTry:\n• Wait a few minutes and try again"
                            else -> "❌ HTTP Error ${lastException.code()}: ${lastException.message()}"
                        }
                    }
                    is java.net.ConnectException -> {
                        "❌ Connection failed: Cannot connect to Google servers.\n\nTry:\n• Check your internet connection\n• Try switching networks\n• Restart the app"
                    }
                    else -> "❌ Network error: ${lastException?.message ?: "Unknown error"}\n\nTry:\n• Check your internet connection\n• Restart the app"
                }
                addMessage(Message(errorMessage, isFromUser = false))
            }

        } catch (e: Exception) {
            Log.e("ChatViewModel", "Unexpected error in image query", e)
            val errorMessage = "❌ Unexpected error: ${e.message}\n\nPlease try:\n• Restarting the app\n• Checking your internet connection\n• Using a different image"
            addMessage(Message(errorMessage, isFromUser = false))
        }
    }

    /**
     * Encode image file to Base64
     */
    private suspend fun encodeImageToBase64(imageFile: SelectedFile): String? = withContext(Dispatchers.IO) {
        try {
            val context = getApplication<Application>()
            context.contentResolver.openInputStream(imageFile.uri)?.use { inputStream ->
                val bytes = inputStream.readBytes()
                android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            }
        } catch (e: Exception) {
            Log.e("ChatViewModel", "Failed to encode image to Base64", e)
            null
        }
    }

    /**
     * Ingest documents into the RAG system
     */
    fun ingestDocuments() {
        val files = selectedFiles.value
        if (files.isEmpty()) {
            val errorMessage = Message("No files selected for processing", isFromUser = false)
            addMessage(errorMessage)
            return
        }

        viewModelScope.launch {
            try {
                val result = ragService.ingestDocuments(files)
                when (result) {
                    is IngestionResult.Success -> {
                        val stats = result.stats
                        val successMessage = Message(
                            text = "📚 Successfully processed ${stats.successfulDocuments}/${stats.totalDocuments} documents into ${stats.totalChunks} chunks with ${stats.storedVectors} vectors stored.",
                            isFromUser = false
                        )
                        addMessage(successMessage)

                        // Show any processing errors
                        if (stats.processingErrors.isNotEmpty()) {
                            val errorSummary = Message(
                                text = "⚠️ Processing warnings: ${stats.processingErrors.take(3).joinToString("; ")}${if (stats.processingErrors.size > 3) "..." else ""}",
                                isFromUser = false
                            )
                            addMessage(errorSummary)
                        }

                        // Clear selected files after successful ingestion
                        filePickerService.clearFiles()
                        updateRAGStats()
                    }
                    is IngestionResult.Error -> {
                        val errorMessage = Message("❌ Failed to process documents: ${result.message}", isFromUser = false)
                        addMessage(errorMessage)
                    }
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Document ingestion failed", e)
                val errorMessage = Message("❌ Document processing error: ${e.message}", isFromUser = false)
                addMessage(errorMessage)
            }
        }
    }

    /**
     * Enhanced send message with RAG capabilities
     */
    fun sendMessageWithRAG(userInput: String) {
        // This is now the same as sendMessage since we integrated RAG
        sendMessage(userInput)
    }

    /**
     * Search documents without generating responses
     */
    fun searchDocuments(query: String) {
        viewModelScope.launch {
            try {
                val searchResult = ragService.searchDocuments(query, topK = 5, useMMR = true)
                when (searchResult) {
                    is com.example.orionai3.rag.DocumentSearchResult.Success -> {
                        if (searchResult.matches.isEmpty()) {
                            val message = Message("🔍 No relevant documents found for: \"$query\"", isFromUser = false)
                            addMessage(message)
                        } else {
                            val searchSummary = Message("🔍 Found ${searchResult.matches.size} relevant document sections:", isFromUser = false)
                            addMessage(searchSummary)

                            searchResult.matches.take(3).forEach { match ->
                                val matchText = "${match.fileName} (${(match.similarity * 100).toInt()}% match):\n${match.text.take(200)}..."
                                val matchMessage = Message(matchText, isFromUser = false)
                                addMessage(matchMessage)
                            }
                        }
                    }
                    is com.example.orionai3.rag.DocumentSearchResult.Error -> {
                        val errorMessage = Message("❌ Document search failed: ${searchResult.message}", isFromUser = false)
                        addMessage(errorMessage)
                    }
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Document search error", e)
                val errorMessage = Message("❌ Search error: ${e.message}", isFromUser = false)
                addMessage(errorMessage)
            }
        }
    }

    /**
     * Clear all documents from RAG system
     */
    fun clearAllDocuments() {
        viewModelScope.launch {
            try {
                val success = ragService.clearAllDocuments()
                if (success) {
                    val message = Message("🗑️ All documents cleared from knowledge base", isFromUser = false)
                    addMessage(message)
                    updateRAGStats()
                } else {
                    val message = Message("❌ Failed to clear documents", isFromUser = false)
                    addMessage(message)
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Clear documents error", e)
                val errorMessage = Message("❌ Clear error: ${e.message}", isFromUser = false)
                addMessage(errorMessage)
            }
        }
    }

    /**
     * Get RAG system status
     */
    fun getRAGStatus(): String {
        val stats = ragStats.value
        return if (stats != null) {
            "📊 Knowledge Base: ${stats.totalDocuments} documents, ${stats.totalChunks} chunks"
        } else {
            "📊 Knowledge Base: Not initialized"
        }
    }

    private fun updateRAGStats() {
        viewModelScope.launch {
            try {
                val stats = ragService.getStats()
                ragStats.value = stats
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Failed to fetch RAG stats", e)
            }
        }
    }

    private fun addMessage(message: Message) {
        messages.add(message)
        // Save to repository
        viewModelScope.launch {
            messageRepository.addMessage(message)
        }
    }

    fun clearMessages() {
        messages.clear()
        viewModelScope.launch {
            messageRepository.clearMessages()
        }
    }

    // Speech-to-Text methods
    fun startListening() {
        speechToTextService.startListening()
    }

    fun stopListening() {
        speechToTextService.stopListening()
    }

    fun clearSpeechError() {
        speechToTextService.clearError()
    }

    // Text-to-Speech methods
    fun toggleTTS() {
        textToSpeechService.toggle()
    }

    fun stopSpeaking() {
        textToSpeechService.stop()
    }

    // File picker methods
    fun selectFiles() {
        filePickerService.openFilePicker()
    }

    fun removeFile(fileUri: android.net.Uri) {
        filePickerService.removeFile(fileUri)
    }

    fun clearFiles() {
        filePickerService.clearFiles()
    }

    // Additional methods called from MainActivity
    fun startNewConversation() {
        messageRepository.startNewConversation()
    }

    fun isTTSEnabled(): Boolean {
        return textToSpeechService.isTTSEnabled()
    }

    fun isSpeaking(): Boolean {
        return textToSpeechService.isSpeaking()
    }

    fun loadConversation(sessionId: String) {
        messageRepository.loadConversation(sessionId)
    }

    fun deleteConversation(sessionId: String) {
        messageRepository.deleteConversation(sessionId)
    }

    fun processMultipleFiles(uris: List<android.net.Uri>) {
        viewModelScope.launch {
            filePickerService.processMultipleFiles(uris)
        }
    }

    fun clearFilePickerError() {
        filePickerService.clearFilePickerError()
    }

    fun hasSelectedFiles(): Boolean {
        return filePickerService.hasSelectedFiles()
    }

    fun createFilePickerIntent(): android.content.Intent {
        return filePickerService.createFilePickerIntent()
    }

    fun cancelVoiceInput() {
        speechToTextService.cancelVoiceInput()
    }

    fun stopVoiceInput() {
        speechToTextService.stopVoiceInput()
    }

    fun getFilesContextForAI(): String {
        return filePickerService.getFilesContextForAI()
    }

    fun speakAIResponse(text: String) {
        textToSpeechService.speakAIResponse(text)
    }

    override fun onCleared() {
        super.onCleared()
        textToSpeechService.release()
        speechToTextService.release()
    }
}
