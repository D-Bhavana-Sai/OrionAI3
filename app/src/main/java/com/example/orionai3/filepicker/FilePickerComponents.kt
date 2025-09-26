package com.example.orionai3.filepicker

import android.net.Uri
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest

/**
 * Main file picker button component
 */
@Composable
fun FilePickerButton(
    onFilePickerClick: () -> Unit,
    hasSelectedFiles: Boolean = false,
    isEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    FloatingActionButton(
        onClick = onFilePickerClick,
        modifier = modifier.size(48.dp),
        containerColor = when {
            !isEnabled -> MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
            hasSelectedFiles -> MaterialTheme.colorScheme.tertiary
            else -> MaterialTheme.colorScheme.secondary
        },
        contentColor = when {
            !isEnabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
            else -> MaterialTheme.colorScheme.onSecondary
        }
    ) {
        Icon(
            imageVector = if (hasSelectedFiles) Icons.Default.AttachFile else Icons.Default.Attachment,
            contentDescription = "Attach files",
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * File picker status indicator
 */
@Composable
fun FilePickerStatusIndicator(
    isProcessing: Boolean,
    error: String?,
    onErrorDismiss: () -> Unit
) {
    AnimatedVisibility(
        visible = isProcessing || error != null,
        enter = slideInVertically() + fadeIn(),
        exit = slideOutVertically() + fadeOut()
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = if (error != null) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                }
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isProcessing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "📁 Processing files...",
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontSize = 14.sp
                    )
                } else if (error != null) {
                    Icon(
                        imageVector = Icons.Default.Error,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "❌ $error",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onErrorDismiss,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Clear,
                            contentDescription = "Dismiss error",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Selected files preview component
 */
@Composable
fun SelectedFilesPreview(
    files: List<SelectedFile>,
    onRemoveFile: (Uri) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = files.isNotEmpty(),
        enter = slideInVertically() + fadeIn(),
        exit = slideOutVertically() + fadeOut()
    ) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            )
        ) {
            Column(
                modifier = Modifier.padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "📎 ${files.size} file(s) selected",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    TextButton(
                        onClick = onClearAll,
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Text("Clear All", fontSize = 12.sp)
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(files) { file ->
                        FilePreviewCard(
                            file = file,
                            onRemove = { onRemoveFile(file.uri) }
                        )
                    }
                }
            }
        }
    }
}

/**
 * Individual file preview card
 */
@Composable
fun FilePreviewCard(
    file: SelectedFile,
    onRemove: () -> Unit
) {
    Card(
        modifier = Modifier
            .width(160.dp)
            .height(120.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // File icon or image preview
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(60.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (file.isImage) {
                        AsyncImage(
                            model = ImageRequest.Builder(LocalContext.current)
                                .data(file.uri)
                                .crossfade(true)
                                .build(),
                            contentDescription = "Image preview",
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(8.dp)),
                            contentScale = ContentScale.Crop
                        )
                    } else {
                        Icon(
                            imageVector = getFileIcon(file.extension, file.mimeType),
                            contentDescription = "File type",
                            modifier = Modifier.size(32.dp),
                            tint = getFileIconColor(file.extension)
                        )
                    }
                }

                // File info
                Column {
                    Text(
                        text = file.name,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = file.formattedSize,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                    )
                }
            }

            // Remove button
            IconButton(
                onClick = onRemove,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(24.dp)
                    .background(
                        MaterialTheme.colorScheme.error.copy(alpha = 0.9f),
                        CircleShape
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Remove file",
                    tint = MaterialTheme.colorScheme.onError,
                    modifier = Modifier.size(12.dp)
                )
            }
        }
    }
}

/**
 * File type indicator chip
 */
@Composable
fun FileTypeChip(
    file: SelectedFile,
    modifier: Modifier = Modifier
) {
    AssistChip(
        onClick = { },
        label = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = getFileIcon(file.extension, file.mimeType),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = getFileIconColor(file.extension)
                )
                Text(
                    text = if (file.extension.isNotEmpty()) {
                        file.extension.uppercase()
                    } else {
                        "FILE"
                    },
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        },
        modifier = modifier,
        colors = AssistChipDefaults.assistChipColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            labelColor = MaterialTheme.colorScheme.onSecondaryContainer
        )
    )
}

/**
 * File upload summary for chat
 */
@Composable
fun FileUploadSummary(
    files: List<SelectedFile>,
    onFileClick: ((SelectedFile) -> Unit)? = null
) {
    if (files.isEmpty()) return

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier.padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AttachFile,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Shared ${files.size} file(s)",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            files.forEach { file ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .let { mod ->
                            if (onFileClick != null) {
                                mod.clickable { onFileClick(file) }
                            } else mod
                        }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = getFileIcon(file.extension, file.mimeType),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = getFileIconColor(file.extension)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = file.name,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        val fileContent = file.content
                        if (fileContent != null && fileContent.isNotEmpty()) {
                            Text(
                                text = "Content included (${fileContent.length} chars)",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                            )
                        }
                    }
                    Text(
                        text = file.formattedSize,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f)
                    )
                }
            }
        }
    }
}

/**
 * Get appropriate icon for file type
 */
private fun getFileIcon(extension: String, mimeType: String): ImageVector {
    return when (extension.lowercase()) {
        "pdf" -> Icons.Default.PictureAsPdf
        "doc", "docx" -> Icons.Default.Description
        "xls", "xlsx" -> Icons.Default.GridOn
        "txt", "md" -> Icons.Default.TextSnippet
        "json", "xml" -> Icons.Default.Code
        "html", "css", "js" -> Icons.Default.Web
        "java", "kt", "py" -> Icons.Default.Code
        "jpg", "jpeg", "png", "gif", "bmp", "webp" -> Icons.Default.Image
        "csv" -> Icons.Default.TableChart
        else -> when {
            mimeType.startsWith("image/") -> Icons.Default.Image
            mimeType.startsWith("text/") -> Icons.Default.TextSnippet
            mimeType.contains("spreadsheet") -> Icons.Default.GridOn
            mimeType.contains("document") -> Icons.Default.Description
            else -> Icons.Default.InsertDriveFile
        }
    }
}

/**
 * Get appropriate color for file type
 */
@Composable
private fun getFileIconColor(extension: String): androidx.compose.ui.graphics.Color {
    return when (extension.lowercase()) {
        "pdf" -> androidx.compose.ui.graphics.Color(0xFFD32F2F)
        "doc", "docx" -> androidx.compose.ui.graphics.Color(0xFF1976D2)
        "xls", "xlsx" -> androidx.compose.ui.graphics.Color(0xFF388E3C)
        "txt", "md" -> MaterialTheme.colorScheme.onSurface
        "json", "xml" -> androidx.compose.ui.graphics.Color(0xFFFF9800)
        "html", "css", "js" -> androidx.compose.ui.graphics.Color(0xFF9C27B0)
        "java", "kt", "py" -> androidx.compose.ui.graphics.Color(0xFF795548)
        "jpg", "jpeg", "png", "gif", "bmp", "webp" -> androidx.compose.ui.graphics.Color(0xFF4CAF50)
        "csv" -> androidx.compose.ui.graphics.Color(0xFF388E3C)
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
    }
}
