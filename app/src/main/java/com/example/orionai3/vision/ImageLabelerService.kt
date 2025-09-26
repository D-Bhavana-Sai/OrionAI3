package com.example.orionai3.vision

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabel
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.InputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Simple wrapper around ML Kit on-device Image Labeling to provide a suspend API.
 */
class ImageLabelerService(private val context: Context) {
    private val options = ImageLabelerOptions.Builder()
        .setConfidenceThreshold(0.2f) // keep low to return more labels
        .build()

    private val labeler: ImageLabeler by lazy {
        ImageLabeling.getClient(options)
    }

    suspend fun labelImage(uri: Uri, maxLabels: Int = 5): List<Pair<String, Float>> =
        suspendCancellableCoroutine { cont ->
            try {
                val inputStream: InputStream? = context.contentResolver.openInputStream(uri)
                if (inputStream == null) {
                    cont.resume(emptyList())
                    return@suspendCancellableCoroutine
                }

                // Decode to a bitmap in a memory-friendly way
                val bytes = inputStream.readBytes()
                inputStream.close()
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bitmap == null) {
                    cont.resume(emptyList())
                    return@suspendCancellableCoroutine
                }

                val image = InputImage.fromBitmap(bitmap, 0)
                val task = labeler.process(image)

                task.addOnSuccessListener { labels: List<ImageLabel> ->
                    val results = labels
                        .sortedByDescending { it.confidence }
                        .take(maxLabels)
                        .map { label: ImageLabel -> label.text to label.confidence }
                    cont.resume(results)
                }

                task.addOnFailureListener { e ->
                    Log.w("ImageLabelerService", "ML Kit labeling failed: ${e.message}")
                    cont.resumeWithException(e)
                }

                cont.invokeOnCancellation {
                    task.addOnCompleteListener { /* no-op */ }
                }

            } catch (e: Exception) {
                cont.resumeWithException(e)
            }
        }
}
