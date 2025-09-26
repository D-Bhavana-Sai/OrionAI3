package com.example.orionai3.storage

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Storage management UI components
 */

/**
 * Storage info card showing local/cloud storage status
 */
@Composable
fun StorageInfoCard(
    storageInfo: CombinedStorageInfo,
    onCloudConnect: () -> Unit,
    onCleanup: () -> Unit,
    onSync: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "📁 Storage",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Cloud connection indicator
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(
                                when (storageInfo.cloudState) {
                                    CloudStorageState.CONNECTED -> Color(0xFF4CAF50)
                                    CloudStorageState.CONNECTING -> Color(0xFFFF9800)
                                    CloudStorageState.ERROR -> Color(0xFFF44336)
                                    CloudStorageState.DISCONNECTED -> Color(0xFF9E9E9E)
                                    CloudStorageState.SYNCING -> Color(0xFF2196F3)
                                }
                            )
                    )
                    Text(
                        text = when (storageInfo.cloudState) {
                            CloudStorageState.CONNECTED -> "Cloud"
                            CloudStorageState.CONNECTING -> "Connecting..."
                            CloudStorageState.ERROR -> "Cloud Error"
                            CloudStorageState.DISCONNECTED -> "No Cloud"
                            CloudStorageState.SYNCING -> "Syncing..."
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
            }

            // Local storage info
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Local: ${storageInfo.localInfo.totalFiles} files",
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = storageInfo.localInfo.formattedTotalSize,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }

                // Storage usage bar
                Box(
                    modifier = Modifier
                        .width(80.dp)
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(storageInfo.localInfo.usagePercentage / 100f)
                            .clip(RoundedCornerShape(3.dp))
                            .background(
                                when {
                                    storageInfo.localInfo.usagePercentage > 90 -> Color(0xFFF44336)
                                    storageInfo.localInfo.usagePercentage > 70 -> Color(0xFFFF9800)
                                    else -> Color(0xFF4CAF50)
                                }
                            )
                    )
                }
            }

            // Action buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!storageInfo.cloudConnected) {
                    OutlinedButton(
                        onClick = onCloudConnect,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Cloud,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Connect", fontSize = 12.sp)
                    }
                } else {
                    OutlinedButton(
                        onClick = onSync,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Sync,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Sync", fontSize = 12.sp)
                    }
                }

                OutlinedButton(
                    onClick = onCleanup,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.CleaningServices,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Clean", fontSize = 12.sp)
                }
            }
        }
    }
}

/**
 * Cloud storage connection dialog
 */
@Composable
fun CloudStorageConnectionDialog(
    onDismiss: () -> Unit,
    onConnect: (CloudProvider) -> Unit,
    connectionState: CloudStorageState,
    modifier: Modifier = Modifier
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect Cloud Storage") },
        text = {
            Column {
                Text("Choose a cloud storage provider to backup your files:")

                Spacer(modifier = Modifier.height(16.dp))

                CloudProvider.values().forEach { provider ->
                    OutlinedButton(
                        onClick = { onConnect(provider) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp),
                        enabled = connectionState != CloudStorageState.CONNECTING
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Start
                        ) {
                            Icon(
                                imageVector = when (provider) {
                                    CloudProvider.GOOGLE_DRIVE -> Icons.Default.CloudQueue
                                    CloudProvider.DROPBOX -> Icons.Default.CloudDone
                                    CloudProvider.ONEDRIVE -> Icons.Default.Cloud
                                },
                                contentDescription = null,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = when (provider) {
                                    CloudProvider.GOOGLE_DRIVE -> "Google Drive"
                                    CloudProvider.DROPBOX -> "Dropbox"
                                    CloudProvider.ONEDRIVE -> "OneDrive"
                                },
                                modifier = Modifier.weight(1f),
                                textAlign = TextAlign.Start
                            )
                        }
                    }
                }

                if (connectionState == CloudStorageState.CONNECTING) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Connecting...")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

/**
 * Upload progress indicator
 */
@Composable
fun UploadProgressIndicator(
    uploadProgress: Map<String, UploadProgress>,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = uploadProgress.isNotEmpty(),
        enter = slideInVertically() + fadeIn(),
        exit = slideOutVertically() + fadeOut()
    ) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer
            )
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "☁️ Uploading to Cloud",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )

                uploadProgress.values.forEach { progress ->
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = progress.fileName,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = when (progress.status) {
                                    UploadStatus.UPLOADING -> "${progress.progress.toInt()}%"
                                    UploadStatus.COMPLETED -> "✓"
                                    UploadStatus.FAILED -> "✗"
                                },
                                fontSize = 12.sp,
                                color = when (progress.status) {
                                    UploadStatus.COMPLETED -> Color(0xFF4CAF50)
                                    UploadStatus.FAILED -> Color(0xFFF44336)
                                    else -> MaterialTheme.colorScheme.onTertiaryContainer
                                }
                            )
                        }

                        if (progress.status == UploadStatus.UPLOADING) {
                            LinearProgressIndicator(
                                progress = progress.progress / 100f,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp),
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Storage recommendations display
 */
@Composable
fun StorageRecommendations(
    recommendations: List<StorageRecommendation>,
    onActionClick: (RecommendationAction) -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = recommendations.isNotEmpty(),
        enter = slideInVertically() + fadeIn(),
        exit = slideOutVertically() + fadeOut()
    ) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
            )
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "💡 Storage Recommendations",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )

                recommendations.forEach { recommendation ->
                    RecommendationItem(
                        recommendation = recommendation,
                        onActionClick = onActionClick
                    )
                }
            }
        }
    }
}

/**
 * Individual recommendation item
 */
@Composable
fun RecommendationItem(
    recommendation: StorageRecommendation,
    onActionClick: (RecommendationAction) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = when (recommendation.type) {
                RecommendationType.INFO -> Icons.Default.Info
                RecommendationType.WARNING -> Icons.Default.Warning
                RecommendationType.ERROR -> Icons.Default.Error
            },
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = when (recommendation.type) {
                RecommendationType.INFO -> MaterialTheme.colorScheme.primary
                RecommendationType.WARNING -> Color(0xFFFF9800)
                RecommendationType.ERROR -> Color(0xFFF44336)
            }
        )

        Text(
            text = recommendation.message,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.weight(1f)
        )

        TextButton(
            onClick = { onActionClick(recommendation.action) },
            colors = ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.primary
            )
        ) {
            Text(
                text = when (recommendation.action) {
                    RecommendationAction.CLEANUP_FILES -> "Clean"
                    RecommendationAction.ENABLE_CLOUD_BACKUP -> "Enable"
                    RecommendationAction.CONNECT_CLOUD -> "Connect"
                    RecommendationAction.CHANGE_STRATEGY -> "Change"
                },
                fontSize = 11.sp
            )
        }
    }
}

/**
 * Storage strategy selector
 */
@Composable
fun StorageStrategySelector(
    currentStrategy: StorageStrategy,
    onStrategyChange: (StorageStrategy) -> Unit,
    cloudConnected: Boolean,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp)
        ) {
            Text(
                text = "⚙️ Storage Strategy",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )

            Spacer(modifier = Modifier.height(8.dp))

            StorageStrategy.values().forEach { strategy ->
                val isEnabled = when (strategy) {
                    StorageStrategy.LOCAL_ONLY -> true
                    StorageStrategy.CLOUD_ONLY,
                    StorageStrategy.LOCAL_FIRST,
                    StorageStrategy.CLOUD_FIRST,
                    StorageStrategy.BOTH_SYNC -> cloudConnected
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = isEnabled) { onStrategyChange(strategy) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = currentStrategy == strategy,
                        onClick = { if (isEnabled) onStrategyChange(strategy) },
                        enabled = isEnabled
                    )

                    Column(
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = when (strategy) {
                                StorageStrategy.LOCAL_ONLY -> "Local Only"
                                StorageStrategy.CLOUD_ONLY -> "Cloud Only"
                                StorageStrategy.LOCAL_FIRST -> "Local + Cloud Backup"
                                StorageStrategy.CLOUD_FIRST -> "Cloud + Local Cache"
                                StorageStrategy.BOTH_SYNC -> "Full Sync"
                            },
                            fontSize = 13.sp,
                            color = if (isEnabled) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.5f)
                            }
                        )
                        Text(
                            text = when (strategy) {
                                StorageStrategy.LOCAL_ONLY -> "Files stored on device only"
                                StorageStrategy.CLOUD_ONLY -> "Files stored in cloud only"
                                StorageStrategy.LOCAL_FIRST -> "Fast local access with cloud backup"
                                StorageStrategy.CLOUD_FIRST -> "Cloud primary with local cache"
                                StorageStrategy.BOTH_SYNC -> "Always sync between local and cloud"
                            },
                            fontSize = 11.sp,
                            color = if (isEnabled) {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.4f)
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Sync status indicator
 */
@Composable
fun SyncStatusIndicator(
    syncStatus: SyncStatus,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = syncStatus != SyncStatus.IDLE,
        enter = slideInVertically() + fadeIn(),
        exit = slideOutVertically() + fadeOut()
    ) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = when (syncStatus) {
                    SyncStatus.SYNCING -> MaterialTheme.colorScheme.primaryContainer
                    SyncStatus.COMPLETED -> MaterialTheme.colorScheme.secondaryContainer
                    SyncStatus.ERROR -> MaterialTheme.colorScheme.errorContainer
                    SyncStatus.IDLE -> MaterialTheme.colorScheme.surfaceVariant
                }
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (syncStatus) {
                    SyncStatus.SYNCING -> {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "🔄 Syncing files with cloud...",
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontSize = 14.sp
                        )
                    }
                    SyncStatus.COMPLETED -> {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = Color(0xFF4CAF50),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "✅ Sync completed successfully",
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontSize = 14.sp
                        )
                    }
                    SyncStatus.ERROR -> {
                        Icon(
                            imageVector = Icons.Default.Error,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "❌ Sync failed",
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            fontSize = 14.sp
                        )
                    }
                    SyncStatus.IDLE -> { /* Should not be visible */ }
                }
            }
        }
    }
}

/**
 * Storage management bottom sheet
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageManagementBottomSheet(
    combinedStorageInfo: CombinedStorageInfo,
    currentStrategy: StorageStrategy,
    syncStatus: SyncStatus,
    recommendations: List<StorageRecommendation>,
    onStrategyChange: (StorageStrategy) -> Unit,
    onCloudConnect: () -> Unit,
    onSync: () -> Unit,
    onCleanup: () -> Unit,
    onRecommendationAction: (RecommendationAction) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Text(
                    text = "🗂️ Storage Management",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            item {
                StorageInfoCard(
                    storageInfo = combinedStorageInfo,
                    onCloudConnect = onCloudConnect,
                    onCleanup = onCleanup,
                    onSync = onSync
                )
            }

            item {
                SyncStatusIndicator(syncStatus = syncStatus)
            }

            item {
                StorageRecommendations(
                    recommendations = recommendations,
                    onActionClick = onRecommendationAction
                )
            }

            item {
                StorageStrategySelector(
                    currentStrategy = currentStrategy,
                    onStrategyChange = onStrategyChange,
                    cloudConnected = combinedStorageInfo.cloudConnected
                )
            }

            // Add some bottom padding for gesture area
            item {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}
