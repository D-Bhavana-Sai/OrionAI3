package com.example.orionai3.speech

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.*

/**
 * Complete Speech-to-Text service using SpeechRecognizer API
 * Features:
 * - Real-time speech recognition with partial results
 * - Audio level monitoring for visual feedback
 * - Comprehensive error handling
 * - Permission management
 * - Lifecycle-aware cleanup
 */
class CompleteSpeechToTextService(private val context: Context) {

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false

    // State management for UI
    private val _speechState = MutableStateFlow(SpeechState.IDLE)
    val speechState: StateFlow<SpeechState> = _speechState.asStateFlow()

    private val _recognizedText = MutableStateFlow("")
    val recognizedText: StateFlow<String> = _recognizedText.asStateFlow()

    private val _partialResults = MutableStateFlow("")
    val partialResults: StateFlow<String> = _partialResults.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    // Audio level for visual feedback (microphone sensitivity indicator)
    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    // Recording status
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    init {
        initializeSpeechRecognizer()
    }

    /**
     * Initialize the SpeechRecognizer with comprehensive event handling
     */
    private fun initializeSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _error.value = "Speech recognition not available on this device"
            return
        }

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    Log.d(TAG, "✅ Ready for speech - Microphone is active")
                    _speechState.value = SpeechState.LISTENING
                    _isRecording.value = true
                    _error.value = null
                }

                override fun onBeginningOfSpeech() {
                    Log.d(TAG, "🗣️ Beginning of speech detected")
                    _speechState.value = SpeechState.SPEAKING
                }

                override fun onRmsChanged(rmsdB: Float) {
                    // Real-time audio level monitoring for UI feedback
                    _audioLevel.value = rmsdB

                    // Visual feedback: Convert dB to percentage for UI indicators
                    val percentage = when {
                        rmsdB < -40f -> 0
                        rmsdB > -10f -> 100
                        else -> ((rmsdB + 40f) / 30f * 100).toInt()
                    }

                    Log.v(TAG, "Audio level: ${rmsdB}dB (${percentage}%)")
                }

                override fun onBufferReceived(buffer: ByteArray?) {
                    // Raw audio buffer - can be used for additional processing
                    buffer?.let {
                        Log.v(TAG, "Audio buffer received: ${it.size} bytes")
                    }
                }

                override fun onEndOfSpeech() {
                    Log.d(TAG, "⏹️ End of speech - Processing...")
                    _speechState.value = SpeechState.PROCESSING
                    _isRecording.value = false
                }

                override fun onError(errorCode: Int) {
                    Log.e(TAG, "❌ Speech recognition error: $errorCode")

                    val errorMessage = when (errorCode) {
                        SpeechRecognizer.ERROR_AUDIO -> "Microphone error - Check if another app is using the microphone"
                        SpeechRecognizer.ERROR_CLIENT -> "Client error - Please try again"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required"
                        SpeechRecognizer.ERROR_NETWORK -> "Network error - Check your internet connection"
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout - Please try again"
                        SpeechRecognizer.ERROR_NO_MATCH -> "No speech detected - Please speak clearly"
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech service busy - Please wait and try again"
                        SpeechRecognizer.ERROR_SERVER -> "Server error - Please try again later"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech detected - Please try speaking again"
                        else -> "Unknown error occurred - Error code: $errorCode"
                    }

                    _error.value = errorMessage
                    _speechState.value = SpeechState.ERROR
                    _isRecording.value = false
                    isListening = false
                }

                override fun onResults(results: Bundle?) {
                    Log.d(TAG, "✅ Final results received")

                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val confidences = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)

                    if (!matches.isNullOrEmpty()) {
                        val bestResult = matches[0]
                        val confidence = confidences?.get(0) ?: 0f

                        Log.d(TAG, "Recognized text: '$bestResult' (confidence: ${(confidence * 100).toInt()}%)")

                        _recognizedText.value = bestResult
                        _partialResults.value = ""
                    } else {
                        _error.value = "No speech was recognized - Please try again"
                    }

                    _speechState.value = SpeechState.IDLE
                    _isRecording.value = false
                    isListening = false
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    if (!matches.isNullOrEmpty()) {
                        val partialText = matches[0]
                        Log.d(TAG, "Partial result: '$partialText'")
                        _partialResults.value = partialText
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {
                    Log.d(TAG, "Speech event: $eventType")
                }
            })
        }
    }

    /**
     * Check if RECORD_AUDIO permission is granted
     */
    fun hasPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Start listening for speech input with FIXED settings for better detection
     */
    fun startListening() {
        if (!hasPermission()) {
            _error.value = "🎤 Microphone permission required - Please grant permission to use speech recognition"
            _speechState.value = SpeechState.ERROR
            return
        }

        if (isListening) {
            Log.w(TAG, "Already listening - ignoring duplicate request")
            return
        }

        if (speechRecognizer == null) {
            initializeSpeechRecognizer()
        }

        // FIXED: Use more lenient settings to prevent "No speech detected" errors
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            // Use free-form language model for natural conversation
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)

            // Set language explicitly to English
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-US")

            // Enable partial results for real-time feedback
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)

            // Request single result for simplicity
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

            // Set calling package
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)

            // FIXED: More lenient timing settings to detect speech better
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 5000) // Increased to 5 seconds
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 3000) // Increased to 3 seconds
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 10000) // Reduced to 10 seconds for testing

            // FIXED: Use offline mode for better reliability
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true) // Try offline first
            putExtra(RecognizerIntent.EXTRA_SECURE, false)

            // User feedback
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now - say something like 'hello'...")
        }

        try {
            Log.d(TAG, "🎤 Starting speech recognition with FIXED settings...")
            speechRecognizer?.startListening(intent)

            isListening = true
            _speechState.value = SpeechState.INITIALIZING
            _recognizedText.value = ""
            _partialResults.value = ""
            _error.value = null
            _audioLevel.value = 0f

            Log.d(TAG, "Speech recognition started successfully")

        } catch (e: SecurityException) {
            Log.e(TAG, "Permission error starting speech recognition", e)
            _error.value = "🔒 Permission denied - Please enable microphone access"
            _speechState.value = SpeechState.ERROR
        } catch (e: Exception) {
            Log.e(TAG, "Error starting speech recognition", e)
            _error.value = "❌ Failed to start speech recognition: ${e.message}"
            _speechState.value = SpeechState.ERROR
        }
    }

    /**
     * Stop listening and process current speech
     */
    fun stopListening() {
        if (isListening) {
            Log.d(TAG, "⏹️ Stopping speech recognition...")
            speechRecognizer?.stopListening()
            isListening = false
            _speechState.value = SpeechState.PROCESSING
            _isRecording.value = false
        }
    }

    /**
     * Cancel listening and discard any speech input
     */
    fun cancelListening() {
        if (isListening) {
            Log.d(TAG, "❌ Cancelling speech recognition...")
            speechRecognizer?.cancel()
            isListening = false
            _speechState.value = SpeechState.IDLE
            _partialResults.value = ""
            _isRecording.value = false
            _audioLevel.value = 0f
        }
    }

    /**
     * Clear any error state
     */
    fun clearError() {
        _error.value = null
        if (_speechState.value == SpeechState.ERROR) {
            _speechState.value = SpeechState.IDLE
        }
    }

    /**
     * Clear recognized text after processing to prevent duplicate sends to LLM
     */
    fun clearRecognizedText() {
        _recognizedText.value = ""
        _partialResults.value = ""
        Log.d(TAG, "Cleared recognized text buffer")
    }

    /**
     * Get current audio level as percentage (0-100) for UI indicators
     */
    fun getAudioLevelPercent(): Int {
        val level = _audioLevel.value
        return when {
            level < -40f -> 0
            level > -10f -> 100
            else -> ((level + 40f) / 30f * 100).toInt()
        }
    }

    /**
     * Check if currently capturing audio
     */
    fun isActivelyListening(): Boolean {
        return isListening && (_speechState.value == SpeechState.LISTENING || _speechState.value == SpeechState.SPEAKING)
    }

    /**
     * Restart speech recognition (useful for continuous listening)
     */
    fun restartListening() {
        cancelListening()
        // Small delay before restarting
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            startListening()
        }, 500)
    }

    /**
     * Clean up resources - call in onDestroy()
     */
    fun destroy() {
        Log.d(TAG, "🧹 Destroying speech recognition service...")
        speechRecognizer?.destroy()
        speechRecognizer = null
        isListening = false
        _speechState.value = SpeechState.IDLE
        _isRecording.value = false
        _audioLevel.value = 0f
    }

    companion object {
        private const val TAG = "CompleteSpeechToText"
    }
}

/**
 * Speech recognition states for UI feedback
 */
enum class SpeechState {
    IDLE,           // Ready to start
    INITIALIZING,   // Starting up
    LISTENING,      // Waiting for speech
    SPEAKING,       // User is speaking
    PROCESSING,     // Converting speech to text
    ERROR          // Error occurred
}
