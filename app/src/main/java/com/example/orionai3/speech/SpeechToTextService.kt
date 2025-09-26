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

class SpeechToTextService(private val context: Context) {

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening = false

    // Add AudioRecorder for advanced audio capture
    private val audioRecorder = AudioRecorder(context)

    private val _speechState = MutableStateFlow(SpeechState.IDLE)
    val speechState: StateFlow<SpeechState> = _speechState.asStateFlow()

    private val _recognizedText = MutableStateFlow("")
    val recognizedText: StateFlow<String> = _recognizedText.asStateFlow()

    private val _partialResults = MutableStateFlow("")
    val partialResults: StateFlow<String> = _partialResults.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    // Audio level monitoring for visual feedback
    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    // Audio recording status
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    init {
        initializeSpeechRecognizer()
        setupAudioRecorderCallback()
    }

    private fun initializeSpeechRecognizer() {
        if (SpeechRecognizer.isRecognitionAvailable(context)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        Log.d(TAG, "Ready for speech")
                        _speechState.value = SpeechState.LISTENING
                        _error.value = null
                    }

                    override fun onBeginningOfSpeech() {
                        Log.d(TAG, "Beginning of speech")
                        _speechState.value = SpeechState.SPEAKING
                    }

                    override fun onRmsChanged(rmsdB: Float) {
                        // Audio level changed - can be used for visual feedback
                        _audioLevel.value = rmsdB
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {
                        // Audio buffer received
                    }

                    override fun onEndOfSpeech() {
                        Log.d(TAG, "End of speech")
                        _speechState.value = SpeechState.PROCESSING
                    }

                    override fun onError(error: Int) {
                        Log.e(TAG, "Speech recognition error: $error")
                        val errorMessage = when (error) {
                            SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
                            SpeechRecognizer.ERROR_CLIENT -> "Client side error"
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Insufficient permissions"
                            SpeechRecognizer.ERROR_NETWORK -> "Network error"
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network timeout"
                            SpeechRecognizer.ERROR_NO_MATCH -> "No speech match found"
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognition service busy"
                            SpeechRecognizer.ERROR_SERVER -> "Server error"
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Speech timeout"
                            else -> "Unknown error occurred"
                        }
                        _error.value = errorMessage
                        _speechState.value = SpeechState.ERROR
                        isListening = false
                    }

                    override fun onResults(results: Bundle?) {
                        Log.d(TAG, "Results received")
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        if (!matches.isNullOrEmpty()) {
                            val recognizedText = matches[0]
                            Log.d(TAG, "Recognized: $recognizedText")
                            _recognizedText.value = recognizedText
                            _partialResults.value = ""
                        }
                        _speechState.value = SpeechState.IDLE
                        isListening = false
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        if (!matches.isNullOrEmpty()) {
                            val partialText = matches[0]
                            Log.d(TAG, "Partial: $partialText")
                            _partialResults.value = partialText
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {
                        // Additional events
                    }
                })
            }
        } else {
            _error.value = "Speech recognition not available on this device"
        }
    }

    private fun setupAudioRecorderCallback() {
        audioRecorder.setAudioDataCallback { audioData, audioLevel ->
            // Process raw audio data for real-time feedback
            _audioLevel.value = audioLevel

            // Enhanced speech detection based on audio level
            if (audioLevel > -30f && _speechState.value == SpeechState.LISTENING) {
                Log.d(TAG, "Speech activity detected - Audio level: $audioLevel dB")
            }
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
            _error.value = "Audio recording permission required"
            return
        }

        if (isListening) {
            Log.w(TAG, "Already listening")
            return
        }

        if (speechRecognizer == null) {
            initializeSpeechRecognizer()
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            // Enhanced audio capture settings for better microphone input
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 20000)
            // Enable better audio quality
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            // Additional audio settings for better capture
            putExtra(RecognizerIntent.EXTRA_SECURE, false)
            putExtra(RecognizerIntent.EXTRA_WEB_SEARCH_ONLY, false)
        }

        try {
            // Start both speech recognition and raw audio capture for enhanced functionality
            speechRecognizer?.startListening(intent)
            audioRecorder.startRecording()

            isListening = true
            _speechState.value = SpeechState.INITIALIZING
            _recognizedText.value = ""
            _partialResults.value = ""
            _error.value = null
            _isRecording.value = true
            Log.d(TAG, "Started listening with enhanced audio capture")
        } catch (e: Exception) {
            Log.e(TAG, "Error starting speech recognition", e)
            _error.value = "Failed to start speech recognition: ${e.message}"
            _speechState.value = SpeechState.ERROR
            audioRecorder.stopRecording()
        }
    }

    fun stopListening() {
        if (isListening) {
            speechRecognizer?.stopListening()
            audioRecorder.stopRecording()
            isListening = false
            _speechState.value = SpeechState.PROCESSING
            _isRecording.value = false
            Log.d(TAG, "Stopped listening and audio capture")
        }
    }

    fun cancelListening() {
        if (isListening) {
            speechRecognizer?.cancel()
            audioRecorder.stopRecording()
            isListening = false
            _speechState.value = SpeechState.IDLE
            _partialResults.value = ""
            _isRecording.value = false
            _audioLevel.value = 0f
            Log.d(TAG, "Cancelled listening and audio capture")
        }
    }

    fun clearError() {
        _error.value = null
        if (_speechState.value == SpeechState.ERROR) {
            _speechState.value = SpeechState.IDLE
        }
    }

    fun destroy() {
        speechRecognizer?.destroy()
        audioRecorder.destroy()
        speechRecognizer = null
        isListening = false
        _speechState.value = SpeechState.IDLE
        _isRecording.value = false
        _audioLevel.value = 0f
    }

    // Get current audio level for UI feedback
    fun getCurrentAudioLevel(): Float {
        return audioRecorder.audioLevel.value
    }

    fun getAudioLevelPercent(): Int {
        return audioRecorder.getAudioLevelPercent()
    }

    // Get raw audio recording status
    fun isActivelyCapturingAudio(): Boolean {
        return audioRecorder.isActivelyRecording.value
    }

    companion object {
        private const val TAG = "SpeechToTextService"
    }
}
