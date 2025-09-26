package com.example.orionai3.storage

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.orionai3.filepicker.SelectedFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.*
import java.text.SimpleDateFormat
import java.util.concurrent.ConcurrentHashMap

/**
 * Enhanced local file storage manager with advanced file handling capabilities
 */
class LocalFileStorageManager(private val context: Context) {

    private val cacheDir = File(context.cacheDir, "orionai_files")
    private val metadataDir = File(context.cacheDir, "orionai_metadata")
    private val indexFile = File(metadataDir, "file_index.json")

    // Storage configuration
    private val maxCacheSize = 200 * 1024 * 1024L // 200MB cache limit
    private val maxFileAge = 30 * 24 * 60 * 60 * 1000L // 30 days
    private val cleanupInterval = 24 * 60 * 60 * 1000L // 24 hours

    // Thread-safe file index
    private val fileIndex = ConcurrentHashMap<String, StoredFileIndex>()

    private val _storageInfo = MutableStateFlow(StorageInfo())
    val storageInfo: StateFlow<StorageInfo> = _storageInfo.asStateFlow()

    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()

    private val _operationHistory = MutableStateFlow<List<FileOperationRecord>>(emptyList())
    val operationHistory: StateFlow<List<FileOperationRecord>> = _operationHistory.asStateFlow()

    companion object {
        private const val TAG = "LocalFileStorageManager"
        private const val TEMP_FILE_PREFIX = "orionai_"
        private const val METADATA_SUFFIX = ".meta"
        private const val INDEX_FILE_NAME = "file_index.json"
    }

    init {
        initializeStorage()
    }

    /**
     * Initialize storage directories and load existing file index
     */
    private fun initializeStorage() {
        try {
            // Create directories
            if (!cacheDir.exists()) {
                cacheDir.mkdirs()
                Log.d(TAG, "Created cache directory: ${cacheDir.absolutePath}")
            }
            if (!metadataDir.exists()) {
                metadataDir.mkdirs()
                Log.d(TAG, "Created metadata directory: ${metadataDir.absolutePath}")
            }

            // Load existing file index
            loadFileIndex()

            // Initial storage info update
            updateStorageInfo()

            // Perform initial cleanup if needed
            performMaintenanceIfNeeded()

        } catch (e: Exception) {
            Log.e(TAG, "Error initializing storage", e)
        }
    }

    /**
     * Store a file with advanced handling and deduplication
     */
    suspend fun storeFile(selectedFile: SelectedFile): FileStorageResult = withContext(Dispatchers.IO) {
        return@withContext try {
            _isProcessing.value = true

            // Check for duplicates using file hash
            val existingFile = findExistingFile(selectedFile.hash)
            if (existingFile != null) {
                Log.d(TAG, "File already exists: ${selectedFile.name}")
                return@withContext FileStorageResult.Success(
                    filePath = existingFile.filePath,
                    fileId = existingFile.fileId,
                    storageLocation = StorageLocation.LOCAL
                )
            }

            // Check available space
            if (!hasEnoughSpace(selectedFile.size)) {
                // Attempt cleanup to free space
                cleanupOldFiles()
                if (!hasEnoughSpace(selectedFile.size)) {
                    return@withContext FileStorageResult.Error("Insufficient storage space")
                }
            }

            // Generate unique file ID and path
            val fileId = generateUniqueFileId(selectedFile)
            val targetFile = File(cacheDir, "${fileId}_${sanitizeFileName(selectedFile.name)}")
            val metadataFile = File(metadataDir, "$fileId$METADATA_SUFFIX")

            // Copy file with progress tracking
            copyFileWithProgress(selectedFile.uri, targetFile, selectedFile.hash)

            // Create storage metadata
            val storageMetadata = StoredFileIndex(
                fileId = fileId,
                originalName = selectedFile.name,
                filePath = targetFile.absolutePath,
                fileHash = selectedFile.hash,
                fileSize = selectedFile.size,
                mimeType = selectedFile.mimeType,
                storedAt = System.currentTimeMillis(),
                lastAccessed = System.currentTimeMillis(),
                accessCount = 0,
                tags = extractTags(selectedFile),
                originalMetadata = selectedFile.metadata
            )

            // Save metadata and update index
            saveFileMetadata(metadataFile, storageMetadata)
            fileIndex[fileId] = storageMetadata
            saveFileIndex()

            // Record operation
            recordOperation(FileOperation.STORE, fileId, selectedFile.name)

            // Update storage info
            updateStorageInfo()

            Log.d(TAG, "File stored successfully: ${selectedFile.name} -> ${targetFile.name}")

            FileStorageResult.Success(
                filePath = targetFile.absolutePath,
                fileId = fileId,
                storageLocation = StorageLocation.LOCAL
            )

        } catch (e: Exception) {
            Log.e(TAG, "Error storing file: ${selectedFile.name}", e)
            FileStorageResult.Error("Failed to store file: ${e.message}", e)
        } finally {
            _isProcessing.value = false
        }
    }

    /**
     * Copy file from URI to local storage with progress tracking
     */
    private suspend fun copyFileWithProgress(
        sourceUri: Uri,
        targetFile: File,
        fileHash: String
    ) = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(sourceUri)?.use { inputStream ->
            FileOutputStream(targetFile).use { outputStream ->
                val buffer = ByteArray(8192)
                var totalBytes = 0L
                var bytesRead: Int

                while (inputStream.read(buffer).also { bytesRead = it } != -1) {
                    outputStream.write(buffer, 0, bytesRead)
                    totalBytes += bytesRead

                    // Yield periodically for responsiveness
                    if (totalBytes % (64 * 1024) == 0L) {
                        kotlinx.coroutines.yield()
                    }
                }

                outputStream.flush()
            }
        }
    }

    /**
     * Check if there's enough space for a file
     */
    private fun hasEnoughSpace(fileSize: Long): Boolean {
        val currentUsage = getCurrentStorageUsage()
        val availableSpace = maxCacheSize - currentUsage
        return availableSpace >= fileSize * 1.2 // 20% safety margin
    }

    /**
     * Get current storage usage
     */
    private fun getCurrentStorageUsage(): Long {
        return cacheDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    /**
     * Find existing file by hash
     */
    private fun findExistingFile(hash: String): StoredFileIndex? {
        return fileIndex.values.find { it.fileHash == hash }
    }

    /**
     * Extract tags from file for better organization
     */
    private fun extractTags(selectedFile: SelectedFile): List<String> {
        val tags = mutableListOf<String>()

        // Add file type tag
        when {
            selectedFile.mimeType.startsWith("image/") -> tags.add("image")
            selectedFile.mimeType.startsWith("text/") -> tags.add("text")
            selectedFile.mimeType.contains("pdf") -> tags.add("pdf")
            selectedFile.mimeType.contains("document") -> tags.add("document")
            selectedFile.mimeType.contains("spreadsheet") -> tags.add("spreadsheet")
            selectedFile.mimeType.contains("presentation") -> tags.add("presentation")
        }

        // Add size category
        when {
            selectedFile.size < 1024 * 1024 -> tags.add("small")
            selectedFile.size < 10 * 1024 * 1024 -> tags.add("medium")
            else -> tags.add("large")
        }

        // Add date tag
        val dateFormat = SimpleDateFormat("yyyy-MM", Locale.getDefault())
        tags.add("date-${dateFormat.format(Date())}")

        return tags
    }

    /**
     * Get all stored files with filtering and sorting options
     */
    fun getAllStoredFiles(
        filterTags: List<String> = emptyList(),
        sortBy: FileSortOption = FileSortOption.DATE_DESC,
        limit: Int = 100
    ): List<StoredFileInfo> {
        return try {
            fileIndex.values
                .filter { storedFile ->
                    filterTags.isEmpty() || filterTags.any { tag -> storedFile.tags.contains(tag) }
                }
                .map { it.toStoredFileInfo() }
                .let { files ->
                    when (sortBy) {
                        FileSortOption.DATE_DESC -> files.sortedByDescending { it.lastModified }
                        FileSortOption.DATE_ASC -> files.sortedBy { it.lastModified }
                        FileSortOption.SIZE_DESC -> files.sortedByDescending { it.fileSize }
                        FileSortOption.SIZE_ASC -> files.sortedBy { it.fileSize }
                        FileSortOption.NAME_ASC -> files.sortedBy { it.fileName }
                        FileSortOption.NAME_DESC -> files.sortedByDescending { it.fileName }
                        FileSortOption.ACCESS_COUNT -> files.sortedByDescending {
                            fileIndex[it.fileId]?.accessCount ?: 0
                        }
                    }
                }
                .take(limit)
        } catch (e: Exception) {
            Log.e(TAG, "Error getting stored files", e)
            emptyList()
        }
    }

    /**
     * Get file by ID with access tracking
     */
    fun getFile(fileId: String): File? {
        return try {
            val storedFile = fileIndex[fileId] ?: return null
            val file = File(storedFile.filePath)

            if (file.exists()) {
                // Update access tracking
                updateFileAccess(fileId)
                file
            } else {
                // File doesn't exist, remove from index
                removeFromIndex(fileId)
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error getting file: $fileId", e)
            null
        }
    }

    /**
     * Update file access statistics
     */
    private fun updateFileAccess(fileId: String) {
        fileIndex[fileId]?.let { storedFile ->
            val updatedFile = storedFile.copy(
                lastAccessed = System.currentTimeMillis(),
                accessCount = storedFile.accessCount + 1
            )
            fileIndex[fileId] = updatedFile

            // Save index periodically (not on every access for performance)
            if (updatedFile.accessCount % 10 == 0) {
                saveFileIndex()
            }
        }
    }

    /**
     * Delete file by ID
     */
    fun deleteFile(fileId: String): Boolean {
        return try {
            val storedFile = fileIndex[fileId] ?: return false

            // Delete physical file
            val file = File(storedFile.filePath)
            val fileDeleted = if (file.exists()) file.delete() else true

            // Delete metadata file
            val metadataFile = File(metadataDir, "$fileId$METADATA_SUFFIX")
            if (metadataFile.exists()) {
                metadataFile.delete()
            }

            // Remove from index
            fileIndex.remove(fileId)
            saveFileIndex()

            // Record operation
            recordOperation(FileOperation.DELETE, fileId, storedFile.originalName)

            // Update storage info
            updateStorageInfo()

            Log.d(TAG, "File deleted: $fileId")
            fileDeleted

        } catch (e: Exception) {
            Log.e(TAG, "Error deleting file: $fileId", e)
            false
        }
    }

    /**
     * Enhanced cleanup with smart file selection
     */
    fun cleanupOldFiles() {
        try {
            val currentTime = System.currentTimeMillis()
            var deletedCount = 0
            var freedSpace = 0L

            // Get files sorted by cleanup priority (least important first)
            val filesToConsider = fileIndex.values.sortedWith(
                compareBy<StoredFileIndex> { it.accessCount }
                    .thenBy { it.lastAccessed }
                    .thenByDescending { it.fileSize }
            )

            for (storedFile in filesToConsider) {
                val shouldDelete = shouldDeleteFile(storedFile, currentTime)

                if (shouldDelete || getCurrentStorageUsage() > maxCacheSize * 0.9) {
                    val file = File(storedFile.filePath)
                    if (file.exists()) {
                        val fileSize = file.length()
                        if (deleteFile(storedFile.fileId)) {
                            deletedCount++
                            freedSpace += fileSize
                        }
                    }
                }

                // Stop if we've freed enough space
                if (getCurrentStorageUsage() < maxCacheSize * 0.7) {
                    break
                }
            }

            updateStorageInfo()
            Log.d(TAG, "Cleanup completed: $deletedCount files deleted, ${formatFileSize(freedSpace)} freed")

        } catch (e: Exception) {
            Log.e(TAG, "Error during cleanup", e)
        }
    }

    /**
     * Determine if a file should be deleted during cleanup
     */
    private fun shouldDeleteFile(storedFile: StoredFileIndex, currentTime: Long): Boolean {
        val age = currentTime - storedFile.storedAt
        val timeSinceAccess = currentTime - storedFile.lastAccessed

        return when {
            // Delete very old files regardless of access
            age > maxFileAge * 2 -> true

            // Delete old files that haven't been accessed recently
            age > maxFileAge && timeSinceAccess > maxFileAge / 2 -> true

            // Delete files that have never been accessed and are older than a week
            storedFile.accessCount == 0 && age > 7 * 24 * 60 * 60 * 1000L -> true

            else -> false
        }
    }

    /**
     * Perform maintenance tasks if needed
     */
    private fun performMaintenanceIfNeeded() {
        try {
            val lastMaintenance = getLastMaintenanceTime()
            val currentTime = System.currentTimeMillis()

            if (currentTime - lastMaintenance > cleanupInterval) {
                Log.d(TAG, "Performing scheduled maintenance")

                // Cleanup old files
                cleanupOldFiles()

                // Verify file integrity
                verifyStoredFiles()

                // Update maintenance timestamp
                setLastMaintenanceTime(currentTime)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error during maintenance", e)
        }
    }

    /**
     * Verify integrity of stored files
     */
    private fun verifyStoredFiles() {
        val filesToRemove = mutableListOf<String>()

        for ((fileId, storedFile) in fileIndex) {
            val file = File(storedFile.filePath)
            if (!file.exists()) {
                Log.w(TAG, "File missing: ${storedFile.originalName}")
                filesToRemove.add(fileId)
            }
        }

        // Remove missing files from index
        filesToRemove.forEach { fileId ->
            fileIndex.remove(fileId)
        }

        if (filesToRemove.isNotEmpty()) {
            saveFileIndex()
            Log.d(TAG, "Removed ${filesToRemove.size} missing files from index")
        }
    }

    /**
     * Search files by name, tags, or content
     */
    fun searchFiles(
        query: String,
        searchTags: Boolean = true,
        searchContent: Boolean = false,
        limit: Int = 50
    ): List<StoredFileInfo> {
        return try {
            val lowercaseQuery = query.lowercase()

            fileIndex.values.filter { storedFile ->
                // Search in filename
                storedFile.originalName.lowercase().contains(lowercaseQuery) ||

                // Search in tags if enabled
                (searchTags && storedFile.tags.any { it.lowercase().contains(lowercaseQuery) }) ||

                // Search in content for text files if enabled
                (searchContent && isTextFile(storedFile.mimeType) &&
                 searchInFileContent(storedFile.filePath, lowercaseQuery))
            }
            .map { it.toStoredFileInfo() }
            .sortedByDescending { it.lastModified }
            .take(limit)
        } catch (e: Exception) {
            Log.e(TAG, "Error searching files", e)
            emptyList()
        }
    }

    /**
     * Generate unique file ID
     */
    private fun generateUniqueFileId(selectedFile: SelectedFile): String {
        return try {
            val content = "${selectedFile.name}_${selectedFile.size}_${selectedFile.hash}_${System.currentTimeMillis()}"
            val digest = MessageDigest.getInstance("MD5")
            val hashBytes = digest.digest(content.toByteArray())
            hashBytes.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            UUID.randomUUID().toString().replace("-", "")
        }
    }

    /**
     * Sanitize filename for safe storage
     */
    private fun sanitizeFileName(fileName: String): String {
        return fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
    }

    /**
     * Update storage information
     */
    private fun updateStorageInfo() {
        try {
            val files = cacheDir.listFiles()?.filter { it.isFile } ?: emptyList()
            val usedSpace = files.sumOf { it.length() }
            val availableSpace = cacheDir.freeSpace

            _storageInfo.value = StorageInfo(
                usedSpace = usedSpace,
                availableSpace = availableSpace,
                totalFiles = files.size,
                lastCleanup = System.currentTimeMillis()
            )

        } catch (e: Exception) {
            Log.e(TAG, "Error updating storage info", e)
        }
    }

    /**
     * Load file index from disk
     */
    private fun loadFileIndex() {
        try {
            if (indexFile.exists()) {
                val jsonContent = indexFile.readText()
                // In a real implementation, you'd use a JSON library like Gson or Moshi
                // For now, we'll rebuild the index by scanning the directory
                rebuildFileIndex()
            } else {
                rebuildFileIndex()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error loading file index", e)
            rebuildFileIndex()
        }
    }

    /**
     * Save file index to disk
     */
    private fun saveFileIndex() {
        try {
            // In a real implementation, you'd serialize fileIndex to JSON
            // For now, we'll just create a simple marker file
            indexFile.writeText("index_version:1\nlast_updated:${System.currentTimeMillis()}")
        } catch (e: Exception) {
            Log.e(TAG, "Error saving file index", e)
        }
    }

    /**
     * Rebuild file index by scanning directory
     */
    private fun rebuildFileIndex() {
        try {
            fileIndex.clear()

            cacheDir.listFiles()?.forEach { file ->
                if (file.isFile && file.name.contains("_")) {
                    val fileId = file.name.substringBefore("_")
                    val originalName = file.name.substringAfter("_")

                    val storedFile = StoredFileIndex(
                        fileId = fileId,
                        originalName = originalName,
                        filePath = file.absolutePath,
                        fileHash = "", // Would need to recalculate
                        fileSize = file.length(),
                        mimeType = getMimeTypeFromFile(file),
                        storedAt = file.lastModified(),
                        lastAccessed = file.lastModified(),
                        accessCount = 0,
                        tags = emptyList()
                    )

                    fileIndex[fileId] = storedFile
                }
            }

            Log.d(TAG, "Rebuilt file index with ${fileIndex.size} files")
        } catch (e: Exception) {
            Log.e(TAG, "Error rebuilding file index", e)
        }
    }

    /**
     * Get MIME type from file
     */
    private fun getMimeTypeFromFile(file: File): String {
        val extension = file.extension.lowercase()
        return when (extension) {
            "txt" -> "text/plain"
            "pdf" -> "application/pdf"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            else -> "application/octet-stream"
        }
    }

    /**
     * Save file metadata
     */
    private fun saveFileMetadata(metadataFile: File, metadata: StoredFileIndex) {
        try {
            // In a real implementation, serialize metadata to JSON
            val metadataContent = """
                fileId: ${metadata.fileId}
                originalName: ${metadata.originalName}
                fileSize: ${metadata.fileSize}
                mimeType: ${metadata.mimeType}
                storedAt: ${metadata.storedAt}
                tags: ${metadata.tags.joinToString(",")}
            """.trimIndent()

            metadataFile.writeText(metadataContent)
        } catch (e: Exception) {
            Log.e(TAG, "Error saving metadata", e)
        }
    }

    /**
     * Record file operation for history
     */
    private fun recordOperation(operation: FileOperation, fileId: String, fileName: String) {
        val currentHistory = _operationHistory.value.toMutableList()
        currentHistory.add(0, FileOperationRecord(operation, fileId, fileName, System.currentTimeMillis()))

        // Keep only last 100 operations
        if (currentHistory.size > 100) {
            currentHistory.removeAt(currentHistory.size - 1)
        }

        _operationHistory.value = currentHistory
    }

    /**
     * Remove file from index
     */
    private fun removeFromIndex(fileId: String) {
        fileIndex.remove(fileId)
        saveFileIndex()
    }

    /**
     * Check if file type is text
     */
    private fun isTextFile(mimeType: String): Boolean {
        return mimeType.startsWith("text/") ||
               mimeType == "application/json" ||
               mimeType == "application/xml"
    }

    /**
     * Search in file content
     */
    private fun searchInFileContent(filePath: String, query: String): Boolean {
        return try {
            val file = File(filePath)
            if (file.exists() && file.length() < 1024 * 1024) { // Only search files < 1MB
                file.readText().lowercase().contains(query)
            } else {
                false
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Get last maintenance time
     */
    private fun getLastMaintenanceTime(): Long {
        return try {
            val prefsFile = File(metadataDir, "maintenance.txt")
            if (prefsFile.exists()) {
                prefsFile.readText().toLongOrNull() ?: 0L
            } else {
                0L
            }
        } catch (e: Exception) {
            0L
        }
    }

    /**
     * Set last maintenance time
     */
    private fun setLastMaintenanceTime(timestamp: Long) {
        try {
            val prefsFile = File(metadataDir, "maintenance.txt")
            prefsFile.writeText(timestamp.toString())
        } catch (e: Exception) {
            Log.e(TAG, "Error saving maintenance time", e)
        }
    }
}

/**
 * Storage file index entry
 */
data class StoredFileIndex(
    val fileId: String,
    val originalName: String,
    val filePath: String,
    val fileHash: String,
    val fileSize: Long,
    val mimeType: String,
    val storedAt: Long,
    val lastAccessed: Long,
    val accessCount: Int,
    val tags: List<String> = emptyList(),
    val originalMetadata: com.example.orionai3.filepicker.FileMetadata? = null
) {
    fun toStoredFileInfo(): StoredFileInfo {
        return StoredFileInfo(
            fileId = fileId,
            fileName = originalName,
            filePath = filePath,
            fileSize = fileSize,
            lastModified = storedAt
        )
    }
}

/**
 * Information about a stored file
 */
data class StoredFileInfo(
    val fileId: String,
    val fileName: String,
    val filePath: String,
    val fileSize: Long,
    val lastModified: Long
)

/**
 * File operation types
 */
enum class FileOperation {
    STORE,
    DELETE,
    ACCESS,
    CLEANUP
}

/**
 * File operation record for history tracking
 */
data class FileOperationRecord(
    val operation: FileOperation,
    val fileId: String,
    val fileName: String,
    val timestamp: Long
)

/**
 * File sorting options
 */
enum class FileSortOption {
    DATE_DESC,
    DATE_ASC,
    SIZE_DESC,
    SIZE_ASC,
    NAME_ASC,
    NAME_DESC,
    ACCESS_COUNT
}

