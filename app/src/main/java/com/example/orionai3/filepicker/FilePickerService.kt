package com.example.orionai3.filepicker

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import com.example.orionai3.storage.UnifiedFileStorageService
import com.example.orionai3.storage.FileStorageResult
import com.example.orionai3.storage.formatFileSize
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.UUID

/**
 * File picker and management service
 * Handles document selection, file processing, and metadata extraction
 */
class FilePickerService(private val context: Context) {

    private val storageService = UnifiedFileStorageService(context)

    private val _selectedFiles = MutableStateFlow<List<SelectedFile>>(emptyList<SelectedFile>())
    val selectedFiles: StateFlow<List<SelectedFile>> = _selectedFiles.asStateFlow()

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _uploadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val uploadProgress: StateFlow<Map<String, Float>> = _uploadProgress.asStateFlow()

    companion object {
        private const val TAG = "FilePickerService"
        private const val MAX_FILE_SIZE = 50 * 1024 * 1024L // 50MB
        private const val MAX_FILES_COUNT = 10

        val SUPPORTED_MIME_TYPES = arrayOf(
            // Text files
            "text/plain",           // .txt
            "text/markdown",        // .md
            "text/csv",             // .csv
            "text/html",            // .html
            "text/xml",             // .xml
            "application/json",     // .json

            // Documents
            "application/pdf",      // .pdf
            "application/msword",   // .doc
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document", // .docx
            "application/vnd.ms-excel", // .xls
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", // .xlsx
            "application/vnd.ms-powerpoint", // .ppt
            "application/vnd.openxmlformats-officedocument.presentationml.presentation", // .pptx

            // Images
            "image/jpeg",           // .jpg, .jpeg
            "image/png",            // .png
            "image/gif",            // .gif
            "image/webp",           // .webp
            "image/svg+xml",        // .svg

            // Archives
            "application/zip",      // .zip
            "application/x-rar-compressed", // .rar
            "application/x-7z-compressed",  // .7z

            // Code files
            "text/x-java-source",   // .java
            "text/x-kotlin",        // .kt
            "text/x-python",        // .py
            "application/javascript", // .js
            "text/css",             // .css
        )

        val SUPPORTED_EXTENSIONS = setOf(
            "txt", "md", "csv", "html", "xml", "json",
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "jpg", "jpeg", "png", "gif", "webp", "svg",
            "zip", "rar", "7z",
            "java", "kt", "py", "js", "css"
        )
    }

    /**
     * Create file picker intent
     */
    fun createFilePickerIntent(): Intent {
        return Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, SUPPORTED_MIME_TYPES)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addCategory(Intent.CATEGORY_OPENABLE)
        }
    }

    /**
     * Process selected file URIs
     */
    suspend fun processSelectedFiles(uris: List<Uri>) {
        if (_isProcessing.value) return

        _isProcessing.value = true
        _error.value = null

        try {
            val validatedFiles = mutableListOf<SelectedFile>()

            for (uri in uris.take(MAX_FILES_COUNT)) {
                val selectedFile = processFileUri(uri)
                if (selectedFile != null) {
                    validatedFiles.add(selectedFile)
                } else {
                    Log.w(TAG, "Failed to process file: $uri")
                }
            }

            if (validatedFiles.isNotEmpty()) {
                _selectedFiles.value = validatedFiles

                // Store files using the storage service
                storeFiles(validatedFiles)
            } else {
                _error.value = "No valid files selected"
            }

        } catch (e: Exception) {
            Log.e(TAG, "Error processing files", e)
            _error.value = "Failed to process files: ${e.message}"
        } finally {
            _isProcessing.value = false
        }
    }

    /**
     * Calculate file hash for deduplication
     */
    private suspend fun calculateFileHash(uri: Uri): String {
        return withContext(Dispatchers.IO) {
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    val buffer = ByteArray(8192)
                    var bytesRead: Int
                    while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                        digest.update(buffer, 0, bytesRead)
                    }
                }
                digest.digest().joinToString("") { "%02x".format(it) }
            } catch (e: Exception) {
                Log.e(TAG, "Error calculating file hash", e)
                UUID.randomUUID().toString()
            }
        }
    }

    /**
     * Helper: Check if file is readable
     */
    private fun isFileReadable(uri: Uri): Boolean {
        return try {
            context.contentResolver.openInputStream(uri)?.close()
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Helper: Check if MIME type is a document
     */
    private fun isDocumentFile(mimeType: String): Boolean {
        return mimeType.startsWith("application/pdf") ||
               mimeType.startsWith("application/msword") ||
               mimeType.startsWith("application/vnd.openxmlformats-officedocument.wordprocessingml.document") ||
               mimeType.startsWith("application/vnd.ms-excel") ||
               mimeType.startsWith("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet") ||
               mimeType.startsWith("application/vnd.ms-powerpoint") ||
               mimeType.startsWith("application/vnd.openxmlformats-officedocument.presentationml.presentation")
    }

    /**
     * Helper: Check if MIME type is an archive
     */
    private fun isArchiveFile(mimeType: String): Boolean {
        return mimeType.startsWith("application/zip") ||
               mimeType.startsWith("application/x-rar-compressed") ||
               mimeType.startsWith("application/x-7z-compressed")
    }

    /**
     * Extract file metadata
     */
    private suspend fun extractFileMetadata(uri: Uri, name: String, mimeType: String): FileMetadata {
        return withContext(Dispatchers.IO) {
            try {
                val metadata = FileMetadata(
                    fileName = name,
                    fileExtension = name.substringAfterLast('.', ""),
                    mimeType = mimeType,
                    createdAt = System.currentTimeMillis(),
                    isReadable = isFileReadable(uri),
                    isImage = mimeType.startsWith("image/"),
                    isDocument = isDocumentFile(mimeType),
                    isArchive = isArchiveFile(mimeType)
                )

                // Add specific metadata based on file type
                when {
                    metadata.isImage -> metadata.imageInfo = extractImageInfo(uri)
                    metadata.isDocument -> metadata.documentInfo = extractDocumentInfo(uri, mimeType)
                    mimeType.startsWith("text/") -> metadata.textInfo = extractTextInfo(uri)
                }

                metadata
            } catch (e: Exception) {
                Log.e(TAG, "Error extracting metadata", e)
                FileMetadata(
                    fileName = name,
                    fileExtension = name.substringAfterLast('.', ""),
                    mimeType = mimeType,
                    createdAt = System.currentTimeMillis()
                )
            }
        }
    }

    /**
     * Process individual file URI
     */
    private suspend fun processFileUri(uri: Uri): SelectedFile? {
        return withContext(Dispatchers.IO) {
            try {
                val cursor = context.contentResolver.query(uri, null, null, null, null)
                cursor?.use {
                    if (it.moveToFirst()) {
                        val nameIndex = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = it.getColumnIndex(OpenableColumns.SIZE)

                        val name = if (nameIndex >= 0) it.getString(nameIndex) else "unknown_file"
                        val size = if (sizeIndex >= 0) it.getLong(sizeIndex) else 0L

                        // Validate file
                        if (!validateFile(name, size)) {
                            return@withContext null
                        }

                        // Get MIME type
                        val mimeType = context.contentResolver.getType(uri)
                            ?: getMimeTypeFromExtension(name)
                            ?: "application/octet-stream"

                        // Calculate file hash for deduplication
                        val hash = calculateFileHash(uri)

                        // Extract additional metadata
                        val metadata = extractFileMetadata(uri, name, mimeType)

                        return@withContext SelectedFile(
                            uri = uri,
                            name = name,
                            size = size,
                            mimeType = mimeType,
                            hash = hash,
                            metadata = metadata,
                            timestamp = System.currentTimeMillis()
                        )
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error processing file URI: $uri", e)
            }
            return@withContext null
        }
    }

    /**
     * Validate file before processing
     */
    private fun validateFile(name: String, size: Long): Boolean {
        // Check file size
        if (size > MAX_FILE_SIZE) {
            _error.value = "File '$name' is too large (${formatFileSize(size)}). Max size: ${formatFileSize(MAX_FILE_SIZE)}"
            return false
        }

        // Check file extension
        val extension = name.substringAfterLast('.', "").lowercase()
        if (extension.isNotEmpty() && !SUPPORTED_EXTENSIONS.contains(extension)) {
            _error.value = "File type '.$extension' is not supported"
            return false
        }

        return true
    }

    /**
     * Get MIME type from file extension
     */
    private fun getMimeTypeFromExtension(fileName: String): String? {
        val extension = fileName.substringAfterLast('.', "")
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.lowercase())
    }

    /**
     * Extract image information
     */
    private fun extractImageInfo(uri: Uri): ImageInfo? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                // This is a simplified implementation
                ImageInfo(
                    width = 0,
                    height = 0,
                    hasExifData = false
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting image info", e)
            null
        }
    }

    /**
     * Extract document information
     */
    private fun extractDocumentInfo(uri: Uri, mimeType: String): DocumentInfo? {
        return try {
            // This is a placeholder - real implementation would parse document content
            DocumentInfo(
                pageCount = if (mimeType == "application/pdf") estimatePageCount(uri) else 1,
                wordCount = estimateWordCount(uri),
                hasImages = false
            )
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting document info", e)
            null
        }
    }

    /**
     * Extract text file information
     */
    private fun extractTextInfo(uri: Uri): TextInfo? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { inputStream ->
                val content = inputStream.bufferedReader().use { it.readText() }
                TextInfo(
                    lineCount = content.lines().size,
                    wordCount = content.split("\\s+".toRegex()).size,
                    characterCount = content.length,
                    encoding = "UTF-8" // Simplified
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error extracting text info", e)
            null
        }
    }

    // ----------------------- Additional helper implementations -----------------------

    /**
     * Store validated files using the unified storage service. This method runs within a
     * suspend context and updates upload progress state.
     */
    private suspend fun storeFiles(files: List<SelectedFile>) {
        if (files.isEmpty()) return

        val progressMap = mutableMapOf<String, Float>()

        for (file in files) {
            try {
                // Update UI state that upload started for this file
                progressMap[file.hash] = 0f
                _uploadProgress.value = progressMap.toMap()

                val result = storageService.storeFile(file)

                when (result) {
                    is FileStorageResult.Success -> {
                        progressMap[file.hash] = 1f
                        _uploadProgress.value = progressMap.toMap()
                        Log.d(TAG, "Stored file: ${file.name} -> ${result.fileId}")
                    }
                    is FileStorageResult.Progress -> {
                        val p = if (result.totalBytes > 0) result.bytesTransferred.toFloat() / result.totalBytes.toFloat() else 0f
                        progressMap[file.hash] = p
                        _uploadProgress.value = progressMap.toMap()
                    }
                    is FileStorageResult.Error -> {
                        _error.value = "Failed to store ${file.name}: ${result.message}"
                        Log.e(TAG, "Store error for ${file.name}: ${result.message}")
                    }
                }

            } catch (e: Exception) {
                Log.e(TAG, "Error storing file ${file.name}", e)
                _error.value = "Error storing file ${file.name}: ${e.message}"
            }
        }

        // final push to state
        _uploadProgress.value = progressMap.toMap()
    }

    /**
     * Open file picker activity
     */
    fun openFilePicker() {
        // This method is called by ChatViewModel but should be handled by MainActivity
        // The implementation will be in MainActivity using activity result launcher
        Log.d(TAG, "File picker requested - should be handled by MainActivity")
    }

    /**
     * Clear file picker error
     */
    fun clearFilePickerError() {
        _error.value = null
    }

    /**
     * Check if there are selected files
     */
    fun hasSelectedFiles(): Boolean {
        return _selectedFiles.value.isNotEmpty()
    }

    /**
     * Process multiple files from URIs
     */
    suspend fun processMultipleFiles(uris: List<Uri>) {
        processSelectedFiles(uris)
    }

    /**
     * Clear all selected files
     */
    fun clearFiles() {
        _selectedFiles.value = emptyList()
        _error.value = null
        _uploadProgress.value = emptyMap()
        Log.d(TAG, "Cleared all selected files")
    }

    /**
     * Remove specific file by URI
     */
    fun removeFile(uri: Uri) {
        val currentFiles = _selectedFiles.value.toMutableList()
        currentFiles.removeAll { it.uri == uri }
        _selectedFiles.value = currentFiles
        Log.d(TAG, "Removed file: $uri")
    }

    /**
     * Provide a concise textual context for AI based on selected files. Will include small
     * snippets of text files (up to a limit) and basic metadata for other files.
     */
    fun getFilesContextForAI(maxCharsPerFile: Int = 1024): String {
        val files = _selectedFiles.value
        if (files.isEmpty()) return ""

        val sb = StringBuilder()
        files.forEach { f ->
            sb.append("File: ${f.name} (${f.formattedSize})\n")
            val contentPreview = readTextContentSafely(f.uri, maxCharsPerFile)
            if (!contentPreview.isNullOrEmpty()) {
                sb.append("Preview:\n")
                sb.append(contentPreview)
                if (contentPreview.length >= maxCharsPerFile) sb.append("...\n") else sb.append("\n")
            }
            sb.append("---\n")
        }
        return sb.toString()
    }

    private fun readTextContentSafely(uri: Uri, maxChars: Int): String? {
        return try {
            val mime = context.contentResolver.getType(uri) ?: ""
            if (!mime.startsWith("text/") && !mime.contains("json") && !mime.contains("xml")) return null
            context.contentResolver.openInputStream(uri)?.use { input ->
                val text = input.bufferedReader().use { it.readText() }
                if (text.length > maxChars) text.substring(0, maxChars) else text
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read file content for preview: $uri", e)
            null
        }
    }

    /**
     * Estimate page count for documents. Basic heuristic: return 1 for non-PDFs, and 1 for now
     * for PDFs (placeholder).
     */
    private fun estimatePageCount(uri: Uri): Int {
        // Real PDF parsing is out of scope here; return 1 as safe default
        return 1
    }

    /**
     * Estimate word count by trying to read the file as text when possible
     */
    private fun estimateWordCount(uri: Uri): Int {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val text = input.bufferedReader().use { it.readText() }
                text.split("\\s+".toRegex()).filter { it.isNotBlank() }.size
            } ?: 0
        } catch (e: Exception) {
            0
        }
    }

    /**
     * Clear any current error state
     */
    fun clearError() {
        _error.value = null
    }
} // end of FilePickerService class
