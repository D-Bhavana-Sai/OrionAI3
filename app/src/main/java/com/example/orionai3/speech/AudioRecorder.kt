package com.example.orionai3.speech

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

class AudioRecorder(private val context: Context) {

    private var audioRecord: AudioRecord? = null
    private var isRecording = false
    private var recordingJob: Job? = null

    // Audio configuration
    private val sampleRate = 44100
    private val channelConfig = AudioFormat.CHANNEL_IN_MONO
    private val audioFormat = AudioFormat.ENCODING_PCM_16BIT
    private val bufferSize = AudioRecord.getMinBufferSize(sampleRate, channelConfig, audioFormat)

    // State flows for monitoring
    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _isActivelyRecording = MutableStateFlow(false)
    val isActivelyRecording: StateFlow<Boolean> = _isActivelyRecording.asStateFlow()

    private val _recordingError = MutableStateFlow<String?>(null)
    val recordingError: StateFlow<String?> = _recordingError.asStateFlow()

    // Audio data callback
    private var audioDataCallback: ((ByteArray, Float) -> Unit)? = null

    fun hasPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun setAudioDataCallback(callback: (ByteArray, Float) -> Unit) {
        audioDataCallback = callback
    }

    fun startRecording() {
        if (!hasPermission()) {
            _recordingError.value = "Audio recording permission required"
            return
        }

        if (isRecording) {
            Log.w(TAG, "Already recording")
            return
        }

        try {
            // Initialize AudioRecord
            audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                audioFormat,
                bufferSize * 2 // Double buffer for safety
            ).apply {
                if (state != AudioRecord.STATE_INITIALIZED) {
                    _recordingError.value = "Failed to initialize audio recorder"
                    return
                }
            }

            // Start recording
            audioRecord?.startRecording()
            isRecording = true
            _isActivelyRecording.value = true
            _recordingError.value = null

            // Start audio capture coroutine
            recordingJob = CoroutineScope(Dispatchers.IO).launch {
                captureAudioData()
            }

            Log.d(TAG, "Audio recording started")

        } catch (e: SecurityException) {
            Log.e(TAG, "Permission denied for audio recording", e)
            _recordingError.value = "Permission denied for audio recording"
        } catch (e: Exception) {
            Log.e(TAG, "Error starting audio recording", e)
            _recordingError.value = "Failed to start audio recording: ${e.message}"
        }
    }

    private suspend fun captureAudioData() {
        val buffer = ByteArray(bufferSize)

        while (isRecording && audioRecord?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
            try {
                val bytesRead = audioRecord?.read(buffer, 0, bufferSize) ?: -1

                if (bytesRead > 0) {
                    // Calculate audio level for visual feedback
                    val audioLevel = calculateAudioLevel(buffer, bytesRead)
                    _audioLevel.value = audioLevel

                    // Callback with audio data and level
                    withContext(Dispatchers.Main) {
                        audioDataCallback?.invoke(buffer.copyOf(bytesRead), audioLevel)
                    }

                    // Log high audio levels (speech detection)
                    if (audioLevel > 20f) {
                        Log.d(TAG, "Speech detected - Audio level: $audioLevel dB")
                    }
                }

                // Small delay to prevent excessive CPU usage
                delay(10)

            } catch (e: Exception) {
                Log.e(TAG, "Error reading audio data", e)
                withContext(Dispatchers.Main) {
                    _recordingError.value = "Error reading audio data: ${e.message}"
                }
                break
            }
        }
    }

    private fun calculateAudioLevel(buffer: ByteArray, bytesRead: Int): Float {
        var sum = 0.0
        for (i in 0 until bytesRead step 2) {
            // Convert two bytes to short (16-bit audio)
            val sample = ((buffer[i + 1].toInt() shl 8) or (buffer[i].toInt() and 0xFF)).toShort()
            sum += abs(sample.toDouble())
        }

        val rms = sqrt(sum / (bytesRead / 2))

        // Convert to decibels
        return if (rms > 0) {
            (20 * log10(rms / 32767.0)).toFloat()
        } else {
            -60f // Silence level
        }
    }

    fun stopRecording() {
        if (isRecording) {
            isRecording = false
            _isActivelyRecording.value = false

            recordingJob?.cancel()
            recordingJob = null

            try {
                audioRecord?.stop()
                audioRecord?.release()
                audioRecord = null

                _audioLevel.value = 0f
                Log.d(TAG, "Audio recording stopped")

            } catch (e: Exception) {
                Log.e(TAG, "Error stopping audio recording", e)
                _recordingError.value = "Error stopping recording: ${e.message}"
            }
        }
    }

    fun saveRecordingToFile(outputFile: File): Boolean {
        return try {
            // This would be used if we want to save audio to file
            // For now, we're using real-time speech recognition
            Log.d(TAG, "Audio recording would be saved to: ${outputFile.absolutePath}")
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error saving audio file", e)
            _recordingError.value = "Error saving audio: ${e.message}"
            false
        }
    }

    fun getAudioLevelPercent(): Int {
        val level = _audioLevel.value
        // Convert dB to percentage (0-100)
        return when {
            level < -50f -> 0
            level > -10f -> 100
            else -> ((level + 50f) / 40f * 100).toInt()
        }
    }

    fun clearError() {
        _recordingError.value = null
    }

    fun destroy() {
        stopRecording()
    }

    companion object {
        private const val TAG = "AudioRecorder"
    }
}
