package com.example.orionai3.filepicker

import android.net.Uri
import com.example.orionai3.storage.formatFileSize

/**
 * Minimal data models required by FilePicker components and services.
 * Kept intentionally small to satisfy compilation and provide useful helpers.
 */

data class SelectedFile(
    val uri: Uri,
    val name: String,
    val size: Long,
    val mimeType: String,
    val hash: String,
    val metadata: FileMetadata? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val content: String? = null
) {
    val isImage: Boolean
        get() = mimeType.startsWith("image/")

    val extension: String
        get() = name.substringAfterLast('.', "")

    val formattedSize: String
        get() = formatFileSize(size)
}

data class FileMetadata(
    val fileName: String,
    val fileExtension: String,
    val mimeType: String,
    val createdAt: Long = System.currentTimeMillis(),
    var isReadable: Boolean = true,
    var isImage: Boolean = false,
    var isDocument: Boolean = false,
    var isArchive: Boolean = false,
    var imageInfo: ImageInfo? = null,
    var documentInfo: DocumentInfo? = null,
    var textInfo: TextInfo? = null,
    var content: String? = null
)

data class ImageInfo(
    val width: Int = 0,
    val height: Int = 0,
    val hasExifData: Boolean = false
)

data class DocumentInfo(
    val pageCount: Int = 1,
    val wordCount: Int = 0,
    val hasImages: Boolean = false
)

data class TextInfo(
    val lineCount: Int = 0,
    val wordCount: Int = 0,
    val characterCount: Int = 0,
    val encoding: String = "UTF-8"
)

