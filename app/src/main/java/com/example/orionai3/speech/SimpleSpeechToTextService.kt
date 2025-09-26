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
 * Simple, reliable Speech-to-Text service with minimal settings
 * Use this if the CompleteSpeechToTextService has issues
 */
class SimpleSpeechToTextService(private val context: Context) {

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false

    private val _speechState = MutableStateFlow(SpeechState.IDLE)
    val speechState: StateFlow<SpeechState> = _speechState.asStateFlow()

    private val _recognizedText = MutableStateFlow("")
    val recognizedText: StateFlow<String> = _recognizedText.asStateFlow()

    private val _partialResults = MutableStateFlow("")
    val partialResults: StateFlow<String> = _partialResults.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        initializeSpeechRecognizer()
    }

    private fun initializeSpeechRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _error.value = "Speech recognition not available"
            return
        }

        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    Log.d(TAG, "Ready for speech")
                    _speechState.value = SpeechState.LISTENING
                    _error.value = null
                }

                override fun onBeginningOfSpeech() {
                    Log.d(TAG, "Speech detected")
                    _speechState.value = SpeechState.SPEAKING
                }

                override fun onRmsChanged(rmsdB: Float) {
                    // Audio level feedback
                }

                override fun onBufferReceived(buffer: ByteArray?) {
                    // Audio buffer
                }

                override fun onEndOfSpeech() {
                    Log.d(TAG, "Speech ended")
                    _speechState.value = SpeechState.PROCESSING
                }

                override fun onError(errorCode: Int) {
                    Log.e(TAG, "Speech error: $errorCode")

                    // Try to restart automatically for common errors
                    when (errorCode) {
                        SpeechRecognizer.ERROR_NO_MATCH -> {
                            Log.d(TAG, "No match - trying simpler approach")
                            _error.value = "Try speaking louder and clearer"
                        }
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                            Log.d(TAG, "Speech timeout - trying again")
                            _error.value = "Please speak immediately after tapping mic"
                        }
                        else -> {
                            _error.value = "Speech error - Please try again"
                        }
                    }

                    _speechState.value = SpeechState.ERROR
                    isListening = false
                }

                override fun onResults(results: Bundle?) {
                    Log.d(TAG, "Results received")
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)

                    if (!matches.isNullOrEmpty()) {
                        val result = matches[0]
                        Log.d(TAG, "Recognized: '$result'")
                        _recognizedText.value = result
                        _partialResults.value = ""
                    }

                    _speechState.value = SpeechState.IDLE
                    isListening = false
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    if (!matches.isNullOrEmpty()) {
                        val partial = matches[0]
                        Log.d(TAG, "Partial: '$partial'")
                        _partialResults.value = partial
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {
                    // Events
                }
            })
        }
    }

    fun hasPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun startListening() {
        if (!hasPermission()) {
            _error.value = "Microphone permission required"
            return
        }

        if (isListening) return

        if (speechRecognizer == null) {
            initializeSpeechRecognizer()
        }

        // ULTRA-SIMPLE settings for maximum compatibility
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

            // Very lenient timeouts
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 8000) // 8 seconds
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 5000) // 5 seconds
        }

        try {
            Log.d(TAG, "Starting simple speech recognition...")
            speechRecognizer?.startListening(intent)
            isListening = true
            _speechState.value = SpeechState.INITIALIZING
            _recognizedText.value = ""
            _partialResults.value = ""
            _error.value = null
        } catch (e: Exception) {
            Log.e(TAG, "Error starting speech", e)
            _error.value = "Failed to start: ${e.message}"
            _speechState.value = SpeechState.ERROR
        }
    }

    fun stopListening() {
        if (isListening) {
            speechRecognizer?.stopListening()
            isListening = false
            _speechState.value = SpeechState.PROCESSING
        }
    }

    fun cancelListening() {
        if (isListening) {
            speechRecognizer?.cancel()
            isListening = false
            _speechState.value = SpeechState.IDLE
            _partialResults.value = ""
        }
    }

    fun clearError() {
        _error.value = null
        if (_speechState.value == SpeechState.ERROR) {
            _speechState.value = SpeechState.IDLE
        }
    }

    fun clearRecognizedText() {
        _recognizedText.value = ""
        _partialResults.value = ""
    }

    fun cancelVoiceInput() {
        cancelListening()
    }

    fun stopVoiceInput() {
        stopListening()
    }

    fun release() {
        try {
            speechRecognizer?.destroy()
            speechRecognizer = null
            isListening = false
            _speechState.value = SpeechState.IDLE
            _recognizedText.value = ""
            _partialResults.value = ""
            _error.value = null
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing speech recognizer", e)
        }
    }

    companion object {
        private const val TAG = "SimpleSpeechToTextService"
    }
}
