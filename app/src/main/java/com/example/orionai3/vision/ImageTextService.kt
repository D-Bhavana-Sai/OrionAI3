package com.example.orionai3.vision

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.InputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ImageTextService(private val context: Context) {
    private val recognizer: TextRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun recognizeText(uri: Uri): String = suspendCancellableCoroutine { cont ->
        try {
            val inputStream: InputStream? = context.contentResolver.openInputStream(uri)
            if (inputStream == null) {
                cont.resume("")
                return@suspendCancellableCoroutine
            }
            val bytes = inputStream.readBytes()
            inputStream.close()
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bitmap == null) {
                cont.resume("")
                return@suspendCancellableCoroutine
            }

            val image = InputImage.fromBitmap(bitmap, 0)
            val task = recognizer.process(image)
            task.addOnSuccessListener { result ->
                cont.resume(result.text ?: "")
            }
            task.addOnFailureListener { e ->
                Log.w("ImageTextService", "Text recognition failed: ${e.message}")
                cont.resumeWithException(e)
            }
            cont.invokeOnCancellation {
                task.addOnCompleteListener { }
            }
        } catch (e: Exception) {
            cont.resumeWithException(e)
        }
    }
}
