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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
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
        return try {
            // Try to get from BuildConfig if available, otherwise return placeholder
            val buildConfigClass = Class.forName("com.example.orionai3.BuildConfig")
            val field = buildConfigClass.getDeclaredField("GEMINI_API_KEY")
            field.get(null) as? String ?: "your_gemini_api_key_here"
        } catch (e: Exception) {
            Log.w("ChatViewModel", "Could not load API key from BuildConfig, using placeholder", e)
            "your_gemini_api_key_here" // Placeholder - replace with your actual key
        }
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
                // Use RAG service directly instead of RetrofitClient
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
            while (true) {
                delay(10000) // Update every 10 seconds
                try {
                    val stats = ragService.getStats()
                    ragStats.value = stats
                } catch (e: Exception) {
                    Log.e("ChatViewModel", "Failed to fetch RAG stats", e)
                }
            }
        }
    }

    /**
     * Add message to repository and update local list
     */
    private fun addMessage(message: Message) {
        messageRepository.addMessage(message)
    }

    // Speech-to-Text methods
    fun startVoiceInput() {
        speechToTextService.startListening()
    }

    fun stopVoiceInput() {
        speechToTextService.stopListening()
    }

    fun cancelVoiceInput() {
        speechToTextService.cancelListening()
    }

    fun clearSpeechError() {
        speechToTextService.clearError()
    }

    // Text-to-Speech methods
    fun speak(text: String) {
        textToSpeechService.speak(text)
    }

    fun speakAIResponse(text: String) {
        if (textToSpeechService.isEnabled.value) {
            try {
                Log.d("ChatViewModel", "🔊 Manually speaking AI response: \"${text.take(50)}...\"")
                textToSpeechService.speakAIResponse(text)
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Failed to speak AI response manually", e)
            }
        }
    }

    fun stopSpeaking() {
        textToSpeechService.stop()
    }

    fun setSpeechRate(rate: Float) {
        textToSpeechService.setSpeechRate(rate)
    }

    fun setPitch(pitch: Float) {
        textToSpeechService.setPitch(pitch)
    }

    fun toggleTTS(enabled: Boolean) {
        textToSpeechService.setEnabled(enabled)
    }

    fun isTTSEnabled(): Boolean {
        return textToSpeechService.isEnabled.value
    }

    fun isSpeaking(): Boolean {
        return textToSpeechService.isSpeaking()
    }

    // File picker methods
    fun createFilePickerIntent() = filePickerService.createFilePickerIntent()

    fun processSelectedFiles(uri: android.net.Uri) {
        viewModelScope.launch {
            filePickerService.processSelectedFiles(listOf(uri))
        }
    }

    fun processMultipleFiles(uris: List<android.net.Uri>) {
        viewModelScope.launch {
            filePickerService.processSelectedFiles(uris)
        }
    }

    fun removeFile(uri: android.net.Uri) {
        filePickerService.removeFile(uri)
    }

    fun clearFiles() {
        filePickerService.clearFiles()
    }

    fun clearFilePickerError() {
        filePickerService.clearError()
    }

    fun hasSelectedFiles(): Boolean {
        return selectedFiles.value.isNotEmpty()
    }

    fun startNewConversation() {
        // Save current conversation if it has messages
        if (messages.isNotEmpty()) {
            messageRepository.saveCurrentConversationAsSession()
        }
        // Clear current messages
        messageRepository.clearCurrentMessages()
    }

    fun loadConversation(sessionId: String) {
        // Save current conversation before loading another
        if (messages.isNotEmpty()) {
            messageRepository.saveCurrentConversationAsSession()
        }
        messageRepository.loadConversationSession(sessionId)
    }

    fun deleteConversation(sessionId: String) {
        messageRepository.deleteConversationSession(sessionId)
    }

    override fun onCleared() {
        super.onCleared()
        textToSpeechService.destroy()
        ragService.cleanup()
    }
}
