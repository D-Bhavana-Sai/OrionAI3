package com.example.orionai3.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import com.example.orionai3.Message
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.*

class MessageRepository(context: Context) {
    private val sharedPreferences: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson: Gson = GsonBuilder().create()

    private val _messages = MutableStateFlow<List<Message>>(emptyList())
    val messages: StateFlow<List<Message>> = _messages.asStateFlow()

    private val _conversationHistory = MutableStateFlow<List<ConversationSession>>(emptyList())
    val conversationHistory: StateFlow<List<ConversationSession>> = _conversationHistory.asStateFlow()

    init {
        loadMessages()
        loadConversationHistory()
    }

    fun clearMessages() {
        _messages.value = emptyList()
        saveMessages()
    }

    fun addMessage(message: Message) {
        val currentMessages = _messages.value.toMutableList()
        currentMessages.add(message)
        _messages.value = currentMessages
        saveMessages()
    }

    fun startNewConversation() {
        // Save current conversation if it has messages
        if (_messages.value.isNotEmpty()) {
            saveCurrentConversationAsSession()
        }
        // Clear current messages for new conversation
        clearMessages()
    }

    fun loadConversation(sessionId: String) {
        loadConversationSession(sessionId)
    }

    fun deleteConversation(sessionId: String) {
        deleteConversationSession(sessionId)
    }

    fun saveCurrentConversationAsSession(title: String? = null) {
        val currentMessages = _messages.value
        if (currentMessages.isNotEmpty()) {
            val sessionTitle = title ?: generateSessionTitle(currentMessages)
            val session = ConversationSession(
                id = UUID.randomUUID().toString(),
                title = sessionTitle,
                messages = currentMessages,
                createdAt = Date(),
                lastModified = Date()
            )

            val currentHistory = _conversationHistory.value.toMutableList()
            currentHistory.add(0, session) // Add to beginning for recent-first ordering

            // Keep only the last 20 sessions to avoid excessive storage
            if (currentHistory.size > MAX_SESSIONS) {
                currentHistory.removeAt(currentHistory.size - 1)
            }

            _conversationHistory.value = currentHistory
            saveConversationHistory()
        }
    }

    fun loadConversationSession(sessionId: String) {
        val session = _conversationHistory.value.find { it.id == sessionId }
        session?.let {
            _messages.value = it.messages
            saveMessages()
        }
    }

    fun deleteConversationSession(sessionId: String) {
        val currentHistory = _conversationHistory.value.toMutableList()
        currentHistory.removeAll { it.id == sessionId }
        _conversationHistory.value = currentHistory
        saveConversationHistory()
    }

    fun updateSessionTitle(sessionId: String, newTitle: String) {
        val currentHistory = _conversationHistory.value.toMutableList()
        val sessionIndex = currentHistory.indexOfFirst { it.id == sessionId }
        if (sessionIndex != -1) {
            val updatedSession = currentHistory[sessionIndex].copy(
                title = newTitle,
                lastModified = Date()
            )
            currentHistory[sessionIndex] = updatedSession
            _conversationHistory.value = currentHistory
            saveConversationHistory()
        }
    }

    private fun saveMessages() {
        val messagesJson = gson.toJson(_messages.value)
        sharedPreferences.edit { putString(CURRENT_MESSAGES_KEY, messagesJson) }
    }

    private fun loadMessages() {
        val messagesJson = sharedPreferences.getString(CURRENT_MESSAGES_KEY, null)
        if (messagesJson != null) {
            try {
                val type = object : TypeToken<List<Message>>() {}.type
                val messages: List<Message> = gson.fromJson(messagesJson, type)
                _messages.value = messages
            } catch (e: Exception) {
                Log.w("MessageRepository", "Failed to parse messages JSON", e)
                _messages.value = emptyList()
            }
        }
    }

    private fun saveConversationHistory() {
        val historyJson = gson.toJson(_conversationHistory.value)
        sharedPreferences.edit { putString(CONVERSATION_HISTORY_KEY, historyJson) }
    }

    private fun loadConversationHistory() {
        val historyJson = sharedPreferences.getString(CONVERSATION_HISTORY_KEY, null)
        if (historyJson != null) {
            try {
                val type = object : TypeToken<List<ConversationSession>>() {}.type
                val history: List<ConversationSession> = gson.fromJson(historyJson, type)
                _conversationHistory.value = history
            } catch (e: Exception) {
                Log.w("MessageRepository", "Failed to parse conversation history JSON", e)
                _conversationHistory.value = emptyList()
            }
        }
    }

    private fun generateSessionTitle(messages: List<Message>): String {
        // Use the first user message as the title, truncated if too long
        val firstUserMessage = messages.find { it.isFromUser }?.text
        return if (firstUserMessage != null && firstUserMessage.length > 30) {
            "${firstUserMessage.take(30)}..."
        } else {
            firstUserMessage ?: "New Conversation"
        }
    }

    // Enhanced conversation history management features

    fun searchConversations(query: String): List<ConversationSession> {
        return _conversationHistory.value.filter { session ->
            session.title.contains(query, ignoreCase = true) ||
                    session.messages.any { message ->
                        message.text.contains(query, ignoreCase = true)
                    }
        }
    }

    fun getConversationsByDateRange(startDate: Date, endDate: Date): List<ConversationSession> {
        return _conversationHistory.value.filter { session ->
            session.createdAt.after(startDate) &&
                    session.createdAt.before(endDate)
        }
    }

    fun getConversationsFromLastDays(days: Int): List<ConversationSession> {
        val cutoffDate = Calendar.getInstance().apply {
            time = Date()
            add(Calendar.DAY_OF_YEAR, -days)
        }.time
        return _conversationHistory.value.filter { session ->
            session.lastModified.after(cutoffDate)
        }
    }

    fun getConversationStats(): ConversationStats {
        val conversations = _conversationHistory.value
        val totalMessages = conversations.sumOf { it.messages.size }
        val userMessages = conversations.sumOf { session ->
            session.messages.count { it.isFromUser }
        }
        val botMessages = totalMessages - userMessages
        val averageMessagesPerConversation = if (conversations.isNotEmpty()) {
            totalMessages.toDouble() / conversations.size
        } else 0.0

        return ConversationStats(
            totalConversations = conversations.size,
            totalMessages = totalMessages,
            userMessages = userMessages,
            botMessages = botMessages,
            averageMessagesPerConversation = averageMessagesPerConversation,
            oldestConversation = conversations.minByOrNull { it.createdAt }?.createdAt,
            newestConversation = conversations.maxByOrNull { it.createdAt }?.createdAt
        )
    }

    fun duplicateConversation(sessionId: String): String? {
        val session = _conversationHistory.value.find { it.id == sessionId }
        return session?.let {
            val duplicatedSession = it.copy(
                id = UUID.randomUUID().toString(),
                title = "${it.title} (Copy)",
                createdAt = Date(),
                lastModified = Date()
            )

            val currentHistory = _conversationHistory.value.toMutableList()
            currentHistory.add(0, duplicatedSession)

            // Keep only the last MAX_SESSIONS sessions
            if (currentHistory.size > MAX_SESSIONS) {
                currentHistory.removeAt(currentHistory.size - 1)
            }

            _conversationHistory.value = currentHistory
            saveConversationHistory()
            duplicatedSession.id
        }
    }

    fun exportConversation(sessionId: String): String? {
        val session = _conversationHistory.value.find { it.id == sessionId }
        return session?.let {
            val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            val exportData = StringBuilder()

            exportData.appendLine("Conversation: ${it.title}")
            exportData.appendLine("Created: ${formatter.format(it.createdAt)}")
            exportData.appendLine("Last Modified: ${formatter.format(it.lastModified)}")
            exportData.appendLine("Total Messages: ${it.messages.size}")
            exportData.appendLine("=".repeat(50))
            exportData.appendLine()

            it.messages.forEach { message ->
                val sender = if (message.isFromUser) "User" else "OrionAI"
                val timestamp = formatter.format(message.timestamp)
                exportData.appendLine("[$timestamp] $sender:")
                exportData.appendLine(message.text)
                exportData.appendLine()
            }

            exportData.toString()
        }
    }

    fun mergeConversations(sessionIds: List<String>, newTitle: String): String? {
        if (sessionIds.size < 2) return null

        val sessionsToMerge = _conversationHistory.value.filter { it.id in sessionIds }
            .sortedBy { it.createdAt }

        if (sessionsToMerge.size != sessionIds.size) return null

        val allMessages = sessionsToMerge.flatMap { it.messages }
            .sortedBy { it.timestamp }

        val mergedSession = ConversationSession(
            id = UUID.randomUUID().toString(),
            title = newTitle,
            messages = allMessages,
            createdAt = sessionsToMerge.first().createdAt,
            lastModified = Date()
        )

        val currentHistory = _conversationHistory.value.toMutableList()
        // Remove the original sessions
        currentHistory.removeAll { it.id in sessionIds }
        // Add the merged session at the beginning
        currentHistory.add(0, mergedSession)

        _conversationHistory.value = currentHistory
        saveConversationHistory()

        return mergedSession.id
    }

    fun archiveOldConversations(daysOld: Int = 30): Int {
        val cutoffDate = Calendar.getInstance().apply {
            time = Date()
            add(Calendar.DAY_OF_YEAR, -daysOld)
        }.time
        val currentHistory = _conversationHistory.value.toMutableList()
        val originalSize = currentHistory.size

        currentHistory.removeAll { session ->
            session.lastModified.before(cutoffDate)
        }

        _conversationHistory.value = currentHistory
        saveConversationHistory()

        return originalSize - currentHistory.size
    }

    fun getConversationSummary(sessionId: String): ConversationSummary? {
        val session = _conversationHistory.value.find { it.id == sessionId }
        return session?.let {
            val userMessageCount = it.messages.count { msg -> msg.isFromUser }
            val botMessageCount = it.messages.count { msg -> !msg.isFromUser }

            // Compute duration using milliseconds (Date.time) to avoid API level issues
            val startMillis = it.messages.firstOrNull()?.timestamp?.time ?: it.createdAt.time
            val endMillis = it.messages.lastOrNull()?.timestamp?.time ?: it.lastModified.time
            val diff = (endMillis - startMillis).coerceAtLeast(0L)

            ConversationSummary(
                id = it.id,
                title = it.title,
                totalMessages = it.messages.size,
                userMessages = userMessageCount,
                botMessages = botMessageCount,
                durationMillis = diff,
                firstMessage = it.messages.firstOrNull()?.text,
                lastMessage = it.messages.lastOrNull()?.text,
                createdAt = it.createdAt,
                lastModified = it.lastModified
            )
        }
    }

    fun clearAllHistory() {
        _conversationHistory.value = emptyList()
        saveConversationHistory()
    }

    fun getRecentConversations(count: Int = 5): List<ConversationSession> {
        return _conversationHistory.value.take(count)
    }

    fun getFavoriteTopics(): List<String> {
        // Analyze conversation titles to find common topics
        val titleWords = _conversationHistory.value
            .flatMap { it.title.split(" ") }
            .filter { it.length > 3 } // Filter out short words
            .groupBy { it.lowercase() }
            .mapValues { it.value.size }
            .toList()
            .sortedByDescending { it.second }
            .take(10)
            .map { it.first }

        return titleWords
    }

    companion object {
        private const val PREFS_NAME = "orion_ai_prefs"
        private const val CURRENT_MESSAGES_KEY = "current_messages"
        private const val CONVERSATION_HISTORY_KEY = "conversation_history"
        private const val MAX_SESSIONS = 20
    }
}

data class ConversationSession(
    val id: String,
    val title: String,
    val messages: List<Message>,
    val createdAt: Date,
    val lastModified: Date
)

data class ConversationStats(
    val totalConversations: Int,
    val totalMessages: Int,
    val userMessages: Int,
    val botMessages: Int,
    val averageMessagesPerConversation: Double,
    val oldestConversation: Date?,
    val newestConversation: Date?
)

data class ConversationSummary(
    val id: String,
    val title: String,
    val totalMessages: Int,
    val userMessages: Int,
    val botMessages: Int,
    val durationMillis: Long,
    val firstMessage: String?,
    val lastMessage: String?,
    val createdAt: Date,
    val lastModified: Date
)
