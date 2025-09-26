package com.example.orionai3

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.Cloud
import kotlinx.coroutines.delay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.orionai3.filepicker.*
import com.example.orionai3.ui.theme.OrionAITheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel: ChatViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            OrionAITheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    ChatScreen(viewModel = viewModel)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(viewModel: ChatViewModel) {
    var inputText by remember { mutableStateOf("") }
    val context = LocalContext.current
    val isLoading by viewModel.isLoading
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    var showHistoryDrawer by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showNewMessagesButton by remember { mutableStateOf(false) }

    // Track previous message count for auto-scroll
    val prevSize = remember { mutableStateOf(viewModel.messages.size) }

    // Bottom detection for smooth scrolling
    val isAtBottom by remember(listState, viewModel.messages) {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            val totalItems = layoutInfo.totalItemsCount

            if (totalItems == 0) return@derivedStateOf true

            val lastVisibleIndex = visibleItems.lastOrNull()?.index ?: -1
            lastVisibleIndex >= totalItems - 2
        }
    }

    // Auto-scroll to new messages with smooth animation
    LaunchedEffect(viewModel.messages.size) {
        val newSize = viewModel.messages.size
        if (newSize > prevSize.value && newSize > 0) {
            if (isAtBottom && !listState.isScrollInProgress) {
                coroutineScope.launch {
                    try {
                        listState.animateScrollToItem(newSize - 1)
                    } catch (_: Exception) { /* ignore */ }
                }
                showNewMessagesButton = false
            } else if (!isAtBottom) {
                showNewMessagesButton = true
            }
        }
        prevSize.value = newSize
    }

    // Hide new messages button when scrolled to bottom
    LaunchedEffect(isAtBottom) {
        if (isAtBottom) {
            showNewMessagesButton = false
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Row(modifier = Modifier.fillMaxSize()) {
            // Conversation History Drawer
            if (showHistoryDrawer) {
                ConversationHistoryDrawer(
                    viewModel = viewModel,
                    onCloseDrawer = { showHistoryDrawer = false },
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(300.dp)
                )
            }

            // Main Chat Content
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                // Header
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Face,
                                contentDescription = "Bot",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "OrionAI",
                                fontWeight = FontWeight.Bold
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { showHistoryDrawer = !showHistoryDrawer }) {
                            Icon(
                                imageVector = Icons.Default.Menu,
                                contentDescription = "Conversation History"
                            )
                        }
                    },
                    actions = {
                        Box {
                            IconButton(onClick = { showMenu = true }) {
                                Icon(
                                    imageVector = Icons.Default.MoreVert,
                                    contentDescription = "Menu"
                                )
                            }
                            DropdownMenu(
                                expanded = showMenu,
                                onDismissRequest = { showMenu = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("New Conversation") },
                                    leadingIcon = {
                                        Icon(Icons.Default.Add, contentDescription = null)
                                    },
                                    onClick = {
                                        viewModel.startNewConversation()
                                        showMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Test Microphone") },
                                    leadingIcon = {
                                        Icon(Icons.Default.Mic, contentDescription = null)
                                    },
                                    onClick = {
                                        // Launch speech test activity
                                        if (SpeechRecognizer.isRecognitionAvailable(context)) {
                                            val intent = Intent(context, SpeechToTextDemoActivity::class.java)
                                            context.startActivity(intent)
                                        } else {
                                            Toast.makeText(context, "Speech recognition not available on this device", Toast.LENGTH_LONG).show()
                                        }
                                        showMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(if (viewModel.isTTSEnabled()) "Disable Voice Responses" else "Enable Voice Responses")
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (viewModel.isTTSEnabled()) Icons.Default.VolumeOff else Icons.Default.VolumeUp,
                                            contentDescription = null
                                        )
                                    },
                                    onClick = {
                                        viewModel.toggleTTS(!viewModel.isTTSEnabled())
                                        showMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Storage Management") },
                                    leadingIcon = {
                                        Icon(Icons.Default.Cloud, contentDescription = null)
                                    },
                                    onClick = {
                                        // TODO: Open storage management bottom sheet
                                        showMenu = false
                                    }
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    )
                )

                // Messages list with smooth scrolling
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    reverseLayout = false,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    // Welcome message
                    if (viewModel.messages.isEmpty() && !isLoading) {
                        item {
                            WelcomeMessage()
                        }
                    }

                    items(
                        items = viewModel.messages,
                        key = { it.id }
                    ) { message ->
                        MessageBubble(message = message, viewModel = viewModel)
                    }

                    // Loading indicator
                    if (isLoading) {
                        item {
                            TypingIndicator()
                        }
                    }
                }

                // Input area with microphone functionality
                VoiceInputArea(
                    viewModel = viewModel,
                    inputText = inputText,
                    onInputTextChange = { inputText = it },
                    isLoading = isLoading,
                    onSendMessage = { text ->
                        if (text.isNotBlank()) {
                            viewModel.sendMessage(text)
                            inputText = ""
                        }
                    }
                )
            }
        }

        // Floating "New messages" button
        if (showNewMessagesButton) {
            FloatingActionButton(
                onClick = {
                    coroutineScope.launch {
                        val target = viewModel.messages.size - 1
                        try {
                            listState.animateScrollToItem(target)
                        } catch (_: Exception) { /* ignore */ }
                        showNewMessagesButton = false
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
                containerColor = MaterialTheme.colorScheme.primary
            ) {
                Text("↓ New")
            }
        }
    }
}

@Composable
fun MessageBubble(message: Message, viewModel: ChatViewModel) {
    val timeFormatter = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = if (message.isFromUser) Arrangement.End else Arrangement.Start
    ) {
        if (!message.isFromUser) {
            // Bot avatar
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Face,
                    contentDescription = "Bot",
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
        }

        Column(
            horizontalAlignment = if (message.isFromUser) Alignment.End else Alignment.Start,
            modifier = Modifier.widthIn(max = 280.dp)
        ) {
            Card(
                shape = RoundedCornerShape(
                    topStart = 16.dp,
                    topEnd = 16.dp,
                    bottomStart = if (message.isFromUser) 16.dp else 4.dp,
                    bottomEnd = if (message.isFromUser) 4.dp else 16.dp
                ),
                colors = CardDefaults.cardColors(
                    containerColor = if (message.isFromUser)
                        MaterialTheme.colorScheme.primary
                    else
                        MaterialTheme.colorScheme.surfaceVariant
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
            ) {
                Text(
                    text = message.text,
                    modifier = Modifier.padding(12.dp),
                    color = if (message.isFromUser)
                        MaterialTheme.colorScheme.onPrimary
                    else
                        MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (message.isFromUser) Arrangement.End else Arrangement.Start,
                modifier = Modifier.fillMaxWidth()
            ) {
                // Timestamp
                Text(
                    text = timeFormatter.format(message.timestamp),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                )

                // Speaker button for AI messages
                if (!message.isFromUser) {
                    TTSSpeakerButton(
                        onSpeakMessage = { viewModel.speakAIResponse(message.text) },
                        onStopSpeaking = { viewModel.stopSpeaking() },
                        isCurrentlySpeaking = viewModel.isSpeaking(),
                        isTTSEnabled = viewModel.isTTSEnabled()
                    )
                }
            }
        }

        if (message.isFromUser) {
            Spacer(modifier = Modifier.width(8.dp))
            // User avatar
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondary),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = "User",
                    tint = MaterialTheme.colorScheme.onSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun TTSSpeakerButton(
    onSpeakMessage: () -> Unit,
    onStopSpeaking: () -> Unit,
    isCurrentlySpeaking: Boolean,
    isTTSEnabled: Boolean
) {
    if (isTTSEnabled) {
        IconButton(
            onClick = {
                if (isCurrentlySpeaking) {
                    onStopSpeaking()
                } else {
                    onSpeakMessage()
                }
            },
            modifier = Modifier.size(24.dp)
        ) {
            Icon(
                imageVector = if (isCurrentlySpeaking) Icons.Default.Stop else Icons.Default.VolumeUp,
                contentDescription = if (isCurrentlySpeaking) "Stop speaking" else "Speak message",
                tint = if (isCurrentlySpeaking)
                    MaterialTheme.colorScheme.error
                else
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.7f),
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
fun TypingIndicator() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        // Bot avatar
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Face,
                contentDescription = "Bot",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(8.dp))

        Card(
            shape = RoundedCornerShape(16.dp, 16.dp, 16.dp, 4.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "OrionAI is thinking...",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun WelcomeMessage() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Default.Face,
            contentDescription = "Bot",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(48.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = "Welcome to OrionAI!",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "I'm here to help you with any questions you have. Feel free to ask me anything! You can type or use the microphone to speak.",
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
            textAlign = TextAlign.Center
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConversationHistoryDrawer(
    viewModel: ChatViewModel,
    onCloseDrawer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val conversations by viewModel.conversationHistory.collectAsState()

    Surface(
        modifier = modifier.background(MaterialTheme.colorScheme.surface),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Conversation History",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(onClick = onCloseDrawer) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Divider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))

            // New conversation button
            Button(
                onClick = {
                    viewModel.startNewConversation()
                    onCloseDrawer()
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("New Conversation")
            }

            // Conversation items with smooth scrolling
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (conversations.isEmpty()) {
                    item {
                        Text(
                            text = "No conversation history yet",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                } else {
                    items(conversations) { conversation ->
                        ConversationItem(
                            conversation = conversation,
                            onClick = {
                                viewModel.loadConversation(conversation.id)
                                onCloseDrawer()
                            },
                            onDelete = {
                                viewModel.deleteConversation(conversation.id)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ConversationItem(
    conversation: com.example.orionai3.data.ConversationSession,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val dateFormatter = java.text.SimpleDateFormat("MMM dd, HH:mm", java.util.Locale.getDefault())
    var showDeleteDialog by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp)),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = conversation.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${conversation.messages.size} messages",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
                Text(
                    text = dateFormatter.format(conversation.lastModified),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                )
            }

            IconButton(
                onClick = { showDeleteDialog = true },
                modifier = Modifier.size(24.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Delete conversation",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Delete Conversation") },
            text = { Text("Are you sure you want to delete this conversation? This action cannot be undone.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDelete()
                        showDeleteDialog = false
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceInputArea(
    viewModel: ChatViewModel,
    inputText: String,
    onInputTextChange: (String) -> Unit,
    isLoading: Boolean,
    onSendMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val speechState by viewModel.speechState.collectAsState()
    val speechError by viewModel.speechError.collectAsState()
    val partialResults by viewModel.partialSpeechResults.collectAsState()

    // File picker states
    val selectedFiles by viewModel.selectedFiles.collectAsState()
    val filePickerError by viewModel.pickerError.collectAsState()
    val isProcessingFiles by viewModel.isPickerProcessing.collectAsState()

    // File picker launcher
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val clipData = data?.clipData
            val uris = mutableListOf<android.net.Uri>()

            if (clipData != null) {
                // Multiple files selected
                for (i in 0 until clipData.itemCount) {
                    clipData.getItemAt(i).uri?.let { uris.add(it) }
                }
            } else {
                // Single file selected
                data?.data?.let { uris.add(it) }
            }

            if (uris.isNotEmpty()) {
                viewModel.processMultipleFiles(uris)
            }
        }
    }

    // Recognizer Intent launcher (fallback) -> returns final recognized text
    val recognizerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            val matches = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val recognized = matches?.getOrNull(0)
            if (!recognized.isNullOrEmpty()) {
                viewModel.sendMessage(recognized)
            } else {
                Toast.makeText(context, "No speech recognized", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(context, "Speech recognition canceled or failed", Toast.LENGTH_SHORT).show()
        }
    }

    // Permission launcher for microphone
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            // Launch system RecognizerIntent as reliable fallback
            val recogIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now")
            }
            recognizerLauncher.launch(recogIntent)
        } else {
            Toast.makeText(context, "Microphone permission denied", Toast.LENGTH_SHORT).show()
        }
    }

    // Check if microphone permission is granted
    val hasMicPermission = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED

    // Auto-clear speech error after 3 seconds
    speechError?.let {
        LaunchedEffect(it) {
            delay(3000)
            viewModel.clearSpeechError()
        }
    }

    Column {
        // File picker status indicator
        FilePickerStatusIndicator(
            isProcessing = isProcessingFiles,
            error = filePickerError,
            onErrorDismiss = { viewModel.clearFilePickerError() }
        )

        // Selected files preview
        SelectedFilesPreview(
            files = selectedFiles,
            onRemoveFile = { uri -> viewModel.removeFile(uri) },
            onClearAll = { viewModel.clearFiles() }
        )

        // Voice feedback area
        if (speechState != com.example.orionai3.speech.SpeechState.IDLE) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = when (speechState) {
                        com.example.orionai3.speech.SpeechState.LISTENING -> MaterialTheme.colorScheme.primaryContainer
                        com.example.orionai3.speech.SpeechState.SPEAKING -> MaterialTheme.colorScheme.secondaryContainer
                        com.example.orionai3.speech.SpeechState.PROCESSING -> MaterialTheme.colorScheme.tertiaryContainer
                        com.example.orionai3.speech.SpeechState.ERROR -> MaterialTheme.colorScheme.errorContainer
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    }
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (speechState) {
                        com.example.orionai3.speech.SpeechState.INITIALIZING,
                        com.example.orionai3.speech.SpeechState.LISTENING -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "🎤 Listening... Speak now",
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontSize = 14.sp
                            )
                        }
                        com.example.orionai3.speech.SpeechState.SPEAKING -> {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "🗣️ Speaking detected",
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                if (partialResults.isNotEmpty()) {
                                    Text(
                                        text = "\"$partialResults\"",
                                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                                        fontSize = 12.sp,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                        com.example.orionai3.speech.SpeechState.PROCESSING -> {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "⚙️ Processing speech...",
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                fontSize = 14.sp
                            )
                        }
                        com.example.orionai3.speech.SpeechState.ERROR -> {
                            Icon(
                                imageVector = Icons.Default.Error,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "❌ ${speechError ?: "Speech recognition error"}",
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                fontSize = 14.sp
                            )
                        }
                        else -> {}
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    // Stop button for active speech recognition
                    if (speechState == com.example.orionai3.speech.SpeechState.LISTENING ||
                        speechState == com.example.orionai3.speech.SpeechState.SPEAKING ||
                        speechState == com.example.orionai3.speech.SpeechState.INITIALIZING) {
                        IconButton(
                            onClick = { viewModel.cancelVoiceInput() },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = "Stop recording",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        // TTS feedback area - show when AI is speaking
        val ttsState by viewModel.ttsState.collectAsState()
        if (ttsState == com.example.orionai3.tts.TTSState.SPEAKING) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.VolumeUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "🔊 OrionAI is speaking...",
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )

                    Spacer(modifier = Modifier.weight(1f))

                    // Stop speaking button
                    IconButton(
                        onClick = { viewModel.stopSpeaking() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = "Stop speaking",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }

        // Main input area
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = onInputTextChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Type or speak your message...") },
                    enabled = !isLoading && speechState == com.example.orionai3.speech.SpeechState.IDLE,
                    maxLines = 3,
                    shape = RoundedCornerShape(24.dp)
                )

                Spacer(modifier = Modifier.width(8.dp))

                // Microphone button with permission handling
                FloatingActionButton(
                    onClick = {
                        when (speechState) {
                            com.example.orionai3.speech.SpeechState.IDLE -> {
                                if (hasMicPermission) {
                                    // Use the system recognizer as a robust fallback
                                    if (SpeechRecognizer.isRecognitionAvailable(context)) {
                                        val recogIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak now")
                                        }
                                        recognizerLauncher.launch(recogIntent)
                                    } else {
                                        Toast.makeText(context, "Speech recognition not available on this device", Toast.LENGTH_LONG).show()
                                    }
                                } else {
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                            com.example.orionai3.speech.SpeechState.LISTENING,
                            com.example.orionai3.speech.SpeechState.SPEAKING,
                            com.example.orionai3.speech.SpeechState.INITIALIZING -> {
                                viewModel.stopVoiceInput()
                            }
                            else -> {
                                viewModel.cancelVoiceInput()
                            }
                        }
                    },
                    modifier = Modifier.size(48.dp),
                    containerColor = when (speechState) {
                        com.example.orionai3.speech.SpeechState.LISTENING,
                        com.example.orionai3.speech.SpeechState.SPEAKING,
                        com.example.orionai3.speech.SpeechState.INITIALIZING -> MaterialTheme.colorScheme.error
                        com.example.orionai3.speech.SpeechState.ERROR -> MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                        else -> MaterialTheme.colorScheme.secondary
                    },
                    contentColor = when (speechState) {
                        com.example.orionai3.speech.SpeechState.ERROR -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                        else -> MaterialTheme.colorScheme.onSecondary
                    }
                ) {
                    Icon(
                        imageVector = when (speechState) {
                            com.example.orionai3.speech.SpeechState.LISTENING,
                            com.example.orionai3.speech.SpeechState.SPEAKING,
                            com.example.orionai3.speech.SpeechState.INITIALIZING -> Icons.Default.Stop
                            com.example.orionai3.speech.SpeechState.ERROR -> Icons.Default.Error
                            else -> Icons.Default.Mic
                        },
                        contentDescription = when (speechState) {
                            com.example.orionai3.speech.SpeechState.LISTENING,
                            com.example.orionai3.speech.SpeechState.SPEAKING,
                            com.example.orionai3.speech.SpeechState.INITIALIZING -> "Stop recording"
                            else -> "Start recording"
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                // File picker button
                FilePickerButton(
                    onFilePickerClick = {
                        val intent = viewModel.createFilePickerIntent()
                        filePickerLauncher.launch(intent)
                    },
                    hasSelectedFiles = viewModel.hasSelectedFiles(),
                    isEnabled = !isLoading,
                    modifier = Modifier
                )

                Spacer(modifier = Modifier.width(8.dp))

                // Send button
                FloatingActionButton(
                    onClick = {
                        if (inputText.isNotBlank()) {
                            onSendMessage(inputText)
                        }
                    },
                    modifier = Modifier.size(48.dp),
                    containerColor = if (inputText.isNotBlank() && !isLoading)
                        MaterialTheme.colorScheme.primary
                    else
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.3f),
                    contentColor = if (inputText.isNotBlank() && !isLoading)
                        MaterialTheme.colorScheme.onPrimary
                    else
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Send,
                        contentDescription = "Send",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
