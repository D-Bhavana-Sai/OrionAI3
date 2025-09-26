package com.example.orionai3.tts

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.*

/**
 * Text-to-Speech service using Android's built-in TTS
 * Features:
 * - High-quality speech synthesis
 * - Voice speed and pitch control
 * - Language support
 * - Speaking state management
 * - Queue management for multiple messages
 */
class TextToSpeechService(private val context: Context) {

    private var textToSpeech: TextToSpeech? = null
    private var isInitialized = false

    // TTS state management
    private val _ttsState = MutableStateFlow(TTSState.IDLE)
    val ttsState: StateFlow<TTSState> = _ttsState.asStateFlow()

    private val _currentSpeakingText = MutableStateFlow("")
    val currentSpeakingText: StateFlow<String> = _currentSpeakingText.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _isEnabled = MutableStateFlow(true)
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

    // TTS settings
    private val _speechRate = MutableStateFlow(1.0f)
    val speechRate: StateFlow<Float> = _speechRate.asStateFlow()

    private val _pitch = MutableStateFlow(1.0f)
    val pitch: StateFlow<Float> = _pitch.asStateFlow()

    private val _availableLanguages = MutableStateFlow<List<Locale>>(emptyList())
    val availableLanguages: StateFlow<List<Locale>> = _availableLanguages.asStateFlow()

    private val _currentLanguage = MutableStateFlow(Locale.getDefault())
    val currentLanguage: StateFlow<Locale> = _currentLanguage.asStateFlow()

    init {
        initializeTTS()
    }

    /**
     * Initialize the Text-to-Speech engine
     */
    private fun initializeTTS() {
        textToSpeech = TextToSpeech(context) { status ->
            when (status) {
                TextToSpeech.SUCCESS -> {
                    Log.d(TAG, "✅ TTS initialized successfully")
                    isInitialized = true
                    _ttsState.value = TTSState.IDLE
                    _error.value = null

                    // Configure TTS settings
                    configureTTS()

                    // Load available languages
                    loadAvailableLanguages()

                } else -> {
                    Log.e(TAG, "❌ TTS initialization failed with status: $status")
                    _error.value = "Text-to-Speech initialization failed"
                    _ttsState.value = TTSState.ERROR
                    isInitialized = false
                }
            }
        }
    }

    /**
     * Configure TTS with optimal settings
     */
    private fun configureTTS() {
        textToSpeech?.let { tts ->
            // Set language to English (US) or user's locale
            val result = tts.setLanguage(_currentLanguage.value)

            when (result) {
                TextToSpeech.LANG_MISSING_DATA -> {
                    Log.w(TAG, "Language data missing for ${_currentLanguage.value}")
                    _error.value = "Language data missing - please install TTS language pack"
                }
                TextToSpeech.LANG_NOT_SUPPORTED -> {
                    Log.w(TAG, "Language not supported: ${_currentLanguage.value}")
                    // Fallback to English
                    tts.setLanguage(Locale.US)
                    _currentLanguage.value = Locale.US
                }
                else -> {
                    Log.d(TAG, "Language set successfully: ${_currentLanguage.value}")
                }
            }

            // Set speech rate and pitch
            tts.setSpeechRate(_speechRate.value)
            tts.setPitch(_pitch.value)

            // Set up utterance progress listener for state tracking
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    Log.d(TAG, "🗣️ Started speaking: $utteranceId")
                    _ttsState.value = TTSState.SPEAKING
                }

                override fun onDone(utteranceId: String?) {
                    Log.d(TAG, "✅ Finished speaking: $utteranceId")
                    _ttsState.value = TTSState.IDLE
                    _currentSpeakingText.value = ""
                }

                override fun onError(utteranceId: String?) {
                    Log.e(TAG, "❌ TTS error for utterance: $utteranceId")
                    _error.value = "Speech synthesis error"
                    _ttsState.value = TTSState.ERROR
                    _currentSpeakingText.value = ""
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    Log.e(TAG, "❌ TTS error $errorCode for utterance: $utteranceId")
                    val errorMessage = when (errorCode) {
                        TextToSpeech.ERROR_NETWORK -> "Network error - Check internet connection"
                        TextToSpeech.ERROR_NETWORK_TIMEOUT -> "Network timeout - Please try again"
                        TextToSpeech.ERROR_NOT_INSTALLED_YET -> "TTS engine not installed"
                        TextToSpeech.ERROR_OUTPUT -> "Audio output error"
                        TextToSpeech.ERROR_SERVICE -> "TTS service error"
                        TextToSpeech.ERROR_SYNTHESIS -> "Speech synthesis failed"
                        else -> "Unknown TTS error: $errorCode"
                    }
                    _error.value = errorMessage
                    _ttsState.value = TTSState.ERROR
                    _currentSpeakingText.value = ""
                }

                override fun onStop(utteranceId: String?, interrupted: Boolean) {
                    Log.d(TAG, "⏹️ TTS stopped: $utteranceId (interrupted: $interrupted)")
                    _ttsState.value = TTSState.IDLE
                    _currentSpeakingText.value = ""
                }
            })
        }
    }

    /**
     * Load available languages for TTS
     */
    private fun loadAvailableLanguages() {
        textToSpeech?.let { tts ->
            val availableLocales = mutableListOf<Locale>()

            // Common languages to check
            val languagesToCheck = listOf(
                Locale.US, Locale.UK, Locale.CANADA,
                Locale("es", "ES"), // Spanish
                Locale("fr", "FR"), // French
                Locale("de", "DE"), // German
                Locale("it", "IT"), // Italian
                Locale("pt", "BR"), // Portuguese
                Locale("zh", "CN"), // Chinese
                Locale("ja", "JP"), // Japanese
                Locale("ko", "KR"), // Korean
                Locale("hi", "IN"), // Hindi
                Locale("ar", "SA")  // Arabic
            )

            for (locale in languagesToCheck) {
                val result = tts.isLanguageAvailable(locale)
                if (result == TextToSpeech.LANG_AVAILABLE ||
                    result == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
                    result == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE) {
                    availableLocales.add(locale)
                }
            }

            _availableLanguages.value = availableLocales
            Log.d(TAG, "Available TTS languages: ${availableLocales.map { it.displayName }}")
        }
    }

    /**
     * Check if TTS is ready to use
     */
    fun isReady(): Boolean {
        return isInitialized && textToSpeech != null && _ttsState.value != TTSState.ERROR
    }

    /**
     * Speak the given text with AI response optimization
     */
    fun speak(text: String, isAIResponse: Boolean = false) {
        if (!isInitialized || !_isEnabled.value) {
            Log.w(TAG, "TTS not initialized or disabled")
            return
        }

        if (text.isBlank()) {
            Log.w(TAG, "Empty text provided for TTS")
            return
        }

        textToSpeech?.let { tts ->
            // Clean up text for better speech synthesis
            val cleanText = cleanTextForSpeech(text, isAIResponse)

            Log.d(TAG, "🗣️ Speaking: \"${cleanText.take(50)}${if (cleanText.length > 50) "..." else ""}\"")

            _currentSpeakingText.value = cleanText
            _ttsState.value = TTSState.SPEAKING
            _error.value = null

            // Create utterance ID for tracking
            val utteranceId = "orionai_${System.currentTimeMillis()}"

            // Speak with queue management
            val result = tts.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, utteranceId)

            if (result == TextToSpeech.ERROR) {
                Log.e(TAG, "Failed to start TTS")
                _error.value = "Failed to start speech synthesis"
                _ttsState.value = TTSState.ERROR
                _currentSpeakingText.value = ""
            }
        }
    }

    /**
     * Clean text for better speech synthesis
     */
    private fun cleanTextForSpeech(text: String, isAIResponse: Boolean): String {
        var cleanText = text

        if (isAIResponse) {
            // Remove markdown formatting that doesn't speak well
            cleanText = cleanText
                .replace("**", "") // Bold markdown
                .replace("*", "") // Italic markdown
                .replace("###", "") // Headers
                .replace("##", "")
                .replace("#", "")
                .replace("```", "") // Code blocks
                .replace("`", "") // Inline code
                .replace("- ", "") // List items
                .replace("• ", "") // Bullet points
        }

        // Replace common symbols with speech-friendly alternatives
        cleanText = cleanText
            .replace("&", " and ")
            .replace("@", " at ")
            .replace("#", " hashtag ")
            .replace("%", " percent ")
            .replace("$", " dollars ")
            .replace("€", " euros ")
            .replace("£", " pounds ")
            .replace("...", " pause ")
            .replace("—", " pause ")
            .replace("–", " to ")

        // Remove excessive whitespace
        cleanText = cleanText.trim().replace(Regex("\\s+"), " ")

        return cleanText
    }

    /**
     * Stop current speech
     */
    fun stop() {
        textToSpeech?.stop()
        _ttsState.value = TTSState.IDLE
        _currentSpeakingText.value = ""
        Log.d(TAG, "⏹️ TTS stopped")
    }

    /**
     * Check if currently speaking
     */
    fun isSpeaking(): Boolean {
        return textToSpeech?.isSpeaking == true || _ttsState.value == TTSState.SPEAKING
    }

    /**
     * Set speech rate (0.5 = slow, 1.0 = normal, 2.0 = fast)
     */
    fun setSpeechRate(rate: Float) {
        val clampedRate = rate.coerceIn(0.1f, 3.0f)
        _speechRate.value = clampedRate
        textToSpeech?.setSpeechRate(clampedRate)
        Log.d(TAG, "Speech rate set to: $clampedRate")
    }

    /**
     * Set speech pitch (0.5 = low, 1.0 = normal, 2.0 = high)
     */
    fun setPitch(pitch: Float) {
        val clampedPitch = pitch.coerceIn(0.1f, 2.0f)
        _pitch.value = clampedPitch
        textToSpeech?.setPitch(clampedPitch)
        Log.d(TAG, "Speech pitch set to: $clampedPitch")
    }

    /**
     * Set TTS language
     */
    fun setLanguage(locale: Locale): Boolean {
        return textToSpeech?.let { tts ->
            val result = tts.setLanguage(locale)
            when (result) {
                TextToSpeech.LANG_AVAILABLE,
                TextToSpeech.LANG_COUNTRY_AVAILABLE,
                TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE -> {
                    _currentLanguage.value = locale
                    Log.d(TAG, "Language changed to: ${locale.displayName}")
                    true
                }
                else -> {
                    Log.w(TAG, "Language not supported: ${locale.displayName}")
                    _error.value = "Language not supported: ${locale.displayName}"
                    false
                }
            }
        } ?: false
    }

    /**
     * Enable or disable TTS
     */
    fun setEnabled(enabled: Boolean) {
        _isEnabled.value = enabled
        if (!enabled && isSpeaking()) {
            stop()
        }
        Log.d(TAG, "TTS ${if (enabled) "enabled" else "disabled"}")
    }

    /**
     * Clear any error state
     */
    fun clearError() {
        _error.value = null
        if (_ttsState.value == TTSState.ERROR) {
            _ttsState.value = TTSState.IDLE
        }
    }

    /**
     * Get available voices for current language
     */
    fun getAvailableVoices(): Set<android.speech.tts.Voice>? {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            textToSpeech?.voices
        } else {
            null
        }
    }

    /**
     * Set voice (Android 5.0+)
     */
    fun setVoice(voice: android.speech.tts.Voice): Boolean {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            textToSpeech?.let { tts ->
                val result = tts.setVoice(voice)
                if (result == TextToSpeech.SUCCESS) {
                    Log.d(TAG, "Voice changed to: ${voice.name}")
                    true
                } else {
                    Log.w(TAG, "Failed to set voice: ${voice.name}")
                    false
                }
            } ?: false
        } else {
            false
        }
    }

    /**
     * Speak AI response with optimized settings
     */
    fun speakAIResponse(response: String) {
        if (!_isEnabled.value) return

        Log.d(TAG, "Speaking AI response: \"${response.take(100)}${if (response.length > 100) "..." else ""}\"")
        speak(response, isAIResponse = true)
    }

    /**
     * Toggle TTS enabled/disabled state
     */
    fun toggle() {
        setEnabled(!_isEnabled.value)
    }

    /**
     * Get current TTS enabled state
     */
    fun isTTSEnabled(): Boolean {
        return _isEnabled.value
    }

    /**
     * Release TTS resources
     */
    fun release() {
        stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        isInitialized = false
        Log.d(TAG, "🔄 TTS resources released")
    }

    /**
     * Check if TTS engine and language data are available
     */
    fun checkTTSAvailability(): TTSAvailability {
        val tts = textToSpeech ?: return TTSAvailability.NOT_INITIALIZED

        return when {
            !isInitialized -> TTSAvailability.NOT_INITIALIZED
            !tts.isLanguageAvailable(_currentLanguage.value).let {
                it == TextToSpeech.LANG_AVAILABLE ||
                it == TextToSpeech.LANG_COUNTRY_AVAILABLE ||
                it == TextToSpeech.LANG_COUNTRY_VAR_AVAILABLE
            } -> TTSAvailability.LANGUAGE_NOT_AVAILABLE
            else -> TTSAvailability.AVAILABLE
        }
    }

    /**
     * Get TTS engine info
     */
    fun getTTSEngineInfo(): String {
        return textToSpeech?.let { tts ->
            val enginePackage = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.JELLY_BEAN_MR2) {
                tts.defaultEngine ?: "Unknown"
            } else {
                "System Default"
            }
            "Engine: $enginePackage, Language: ${_currentLanguage.value.displayName}"
        } ?: "TTS not initialized"
    }

    /**
     * Clean up resources - call in onDestroy()
     */
    fun destroy() {
        Log.d(TAG, "🧹 Destroying TTS service...")
        textToSpeech?.stop()
        textToSpeech?.shutdown()
        textToSpeech = null
        isInitialized = false
        _ttsState.value = TTSState.IDLE
        _currentSpeakingText.value = ""
    }

    companion object {
        private const val TAG = "TextToSpeechService"
    }
}

/**
 * TTS state for UI feedback
 */
enum class TTSState {
    IDLE,           // Ready to speak
    SPEAKING,       // Currently speaking
    ERROR          // Error occurred
}

/**
 * TTS availability status
 */
enum class TTSAvailability {
    AVAILABLE,                  // Ready to use
    NOT_INITIALIZED,           // Not yet initialized
    LANGUAGE_NOT_AVAILABLE     // Current language not supported
}
