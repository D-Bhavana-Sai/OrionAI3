package com.example.orionai3.storage

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.orionai3.filepicker.SelectedFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/**
 * Storage strategy for file management
 */
enum class StorageStrategy {
    LOCAL_ONLY,     // Store files only locally
    CLOUD_ONLY,     // Store files only in cloud
    LOCAL_FIRST,    // Store locally first, then sync to cloud
    CLOUD_FIRST,    // Store in cloud first, then cache locally
    BOTH_SYNC       // Always sync between local and cloud
}

/**
 * Cloud storage providers
 */
enum class CloudProvider {
    GOOGLE_DRIVE,
    DROPBOX,
    ONEDRIVE
}

/**
 * Upload status tracking
 */
enum class UploadStatus {
    UPLOADING,
    COMPLETED,
    FAILED
}

/**
 * Storage recommendation types
 */
enum class RecommendationType {
    INFO,
    WARNING,
    ERROR
}

/**
 * Recommendation actions
 */
enum class RecommendationAction {
    CLEANUP_FILES,
    ENABLE_CLOUD_BACKUP,
    CONNECT_CLOUD,
    CHANGE_STRATEGY
}

/**
 * Result of file storage operation
 */
sealed class FileStorageResult {
    data class Success(
        val filePath: String,
        val fileId: String,
        val storageLocation: StorageLocation
    ) : FileStorageResult()

    data class Error(
        val message: String,
        val exception: Throwable? = null
    ) : FileStorageResult()

    data class Progress(
        val percentage: Int,
        val bytesTransferred: Long,
        val totalBytes: Long
    ) : FileStorageResult()
}

/**
 * Storage location for files
 */
enum class StorageLocation {
    LOCAL,
    CLOUD,
    BOTH
}

/**
 * Storage information
 */
data class StorageInfo(
    val usedSpace: Long = 0L,
    val availableSpace: Long = 0L,
    val totalFiles: Int = 0,
    val lastCleanup: Long = 0L
) {
    val formattedTotalSize: String
        get() = formatFileSize(usedSpace)

    val usagePercentage: Int
        get() = if (availableSpace + usedSpace > 0) {
            ((usedSpace * 100) / (availableSpace + usedSpace)).toInt()
        } else 0
}

/**
 * Cloud storage state
 */
enum class CloudStorageState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    ERROR,
    SYNCING
}

/**
 * Sync status
 */
enum class SyncStatus {
    IDLE,
    SYNCING,
    ERROR,
    COMPLETED
}

/**
 * Upload progress information
 */
data class UploadProgress(
    val fileId: String,
    val fileName: String,
    val bytesTransferred: Long,
    val totalBytes: Long,
    val percentage: Int,
    val status: UploadStatus = UploadStatus.UPLOADING
) {
    val progress: Float
        get() = if (totalBytes > 0) (bytesTransferred.toFloat() / totalBytes.toFloat()) * 100f else 0f
}

/**
 * Storage recommendation
 */
data class StorageRecommendation(
    val type: RecommendationType,
    val message: String,
    val action: RecommendationAction
)

/**
 * Combined storage information
 */
data class CombinedStorageInfo(
    val localInfo: StorageInfo,
    val cloudConnected: Boolean,
    val cloudState: CloudStorageState
)

/**
 * Unified file storage service that manages both local and cloud storage
 */
class UnifiedFileStorageService(private val context: Context) {

    private val localStorageManager = LocalFileStorageManager(context)
    private val cloudStorageManager = CloudStorageManager(context)

    private val _storageStrategy = MutableStateFlow(StorageStrategy.LOCAL_FIRST)
    val storageStrategy: StateFlow<StorageStrategy> = _storageStrategy.asStateFlow()

    private val _syncStatus = MutableStateFlow(SyncStatus.IDLE)
    val syncStatus: StateFlow<SyncStatus> = _syncStatus.asStateFlow()

    private val _combinedStorageInfo = MutableStateFlow(CombinedStorageInfo(
        localInfo = StorageInfo(),
        cloudConnected = false,
        cloudState = CloudStorageState.DISCONNECTED
    ))
    val combinedStorageInfo: StateFlow<CombinedStorageInfo> = _combinedStorageInfo.asStateFlow()

    // Expose individual service states
    val localStorageInfo: StateFlow<StorageInfo> = localStorageManager.storageInfo
    val cloudStorageState: StateFlow<CloudStorageState> = cloudStorageManager.cloudStorageState
    val uploadProgress: StateFlow<Map<String, UploadProgress>> = cloudStorageManager.uploadProgress

    init {
        // Update combined storage info when local or cloud state changes
        CoroutineScope(Dispatchers.IO).launch {
            combine(
                localStorageManager.storageInfo,
                cloudStorageManager.cloudStorageState
            ) { localInfo, cloudState ->
                CombinedStorageInfo(
                    localInfo = localInfo,
                    cloudConnected = cloudState == CloudStorageState.CONNECTED,
                    cloudState = cloudState
                )
            }.collect { info ->
                _combinedStorageInfo.value = info
            }
        }
    }

    /**
     * Store a file using the current storage strategy
     */
    suspend fun storeFile(selectedFile: SelectedFile): FileStorageResult {
        return try {
            when (_storageStrategy.value) {
                StorageStrategy.LOCAL_ONLY -> {
                    localStorageManager.storeFile(selectedFile)
                }
                StorageStrategy.CLOUD_ONLY -> {
                    cloudStorageManager.uploadFile(selectedFile)
                }
                StorageStrategy.LOCAL_FIRST -> {
                    // Store locally first
                    val localResult = localStorageManager.storeFile(selectedFile)
                    if (localResult is FileStorageResult.Success) {
                        // Then try to sync to cloud in background
                        CoroutineScope(Dispatchers.IO).launch {
                            cloudStorageManager.uploadFile(selectedFile)
                        }
                    }
                    localResult
                }
                StorageStrategy.CLOUD_FIRST -> {
                    // Try cloud first, fallback to local
                    val cloudResult = cloudStorageManager.uploadFile(selectedFile)
                    if (cloudResult is FileStorageResult.Error) {
                        localStorageManager.storeFile(selectedFile)
                    } else {
                        cloudResult
                    }
                }
                StorageStrategy.BOTH_SYNC -> {
                    // Store in both locations simultaneously
                    val localResult = localStorageManager.storeFile(selectedFile)
                    val cloudResult = cloudStorageManager.uploadFile(selectedFile)

                    // Return success if both operations succeed
                    if (localResult is FileStorageResult.Success && cloudResult is FileStorageResult.Success) {
                        FileStorageResult.Success(
                            filePath = localResult.filePath,
                            fileId = localResult.fileId,
                            storageLocation = StorageLocation.BOTH
                        )
                    } else {
                        FileStorageResult.Error("Failed to store file in both locations")
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("UnifiedFileStorageService", "Error storing file", e)
            FileStorageResult.Error("Failed to store file: ${e.message}", e)
        }
    }

    /**
     * Set storage strategy
     */
    fun setStorageStrategy(strategy: StorageStrategy) {
        _storageStrategy.value = strategy
        Log.d("UnifiedFileStorageService", "Storage strategy changed to: $strategy")
    }

    /**
     * Sync local files to cloud
     */
    suspend fun syncToCloud(): Boolean {
        _syncStatus.value = SyncStatus.SYNCING
        return try {
            val localFiles = localStorageManager.getAllStoredFiles()
            var successCount = 0

            localFiles.forEach { fileInfo ->
                val result = cloudStorageManager.syncFile(fileInfo)
                if (result is FileStorageResult.Success) {
                    successCount++
                }
            }

            _syncStatus.value = SyncStatus.COMPLETED
            Log.d("UnifiedFileStorageService", "Synced $successCount/${localFiles.size} files to cloud")
            successCount == localFiles.size

        } catch (e: Exception) {
            Log.e("UnifiedFileStorageService", "Error syncing to cloud", e)
            _syncStatus.value = SyncStatus.ERROR
            false
        }
    }

    /**
     * Clean up old files from both local and cloud storage
     */
    suspend fun cleanupOldFiles() {
        try {
            localStorageManager.cleanupOldFiles()
            cloudStorageManager.cleanupOldFiles()
            Log.d("UnifiedFileStorageService", "Cleanup completed")
        } catch (e: Exception) {
            Log.e("UnifiedFileStorageService", "Error during cleanup", e)
        }
    }

    /**
     * Get file by ID from either local or cloud storage
     */
    suspend fun getFile(fileId: String): File? {
        // Try local first
        val localFile = localStorageManager.getFile(fileId)
        if (localFile != null && localFile.exists()) {
            return localFile
        }

        // Try cloud if local not found
        return cloudStorageManager.downloadFile(fileId)
    }

    /**
     * Delete file from both local and cloud storage
     */
    suspend fun deleteFile(fileId: String): Boolean {
        val localDeleted = localStorageManager.deleteFile(fileId)
        val cloudDeleted = cloudStorageManager.deleteFile(fileId)
        return localDeleted || cloudDeleted
    }

    /**
     * Get total storage usage across all storage locations
     */
    fun getTotalStorageUsage(): Long {
        val localUsage = _combinedStorageInfo.value.localInfo.usedSpace
        // Cloud usage would need to be fetched from cloud storage manager
        return localUsage
    }
}

/**
 * Format file size in human readable format
 */
fun formatFileSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.1f MB".format(mb)
    val gb = mb / 1024.0
    return "%.1f GB".format(gb)
}
