package com.mashy.walkers.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.MessageEntity
import com.mashy.walkers.ui.ErrorText
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// latestMessages returns at most this many; "Load earlier" only makes sense
// when a full page came back (otherwise there is nothing older to load).
private const val CHAT_PAGE_SIZE = 200

/**
 * Chat with one walker ([isGroup] false) or a group ([isGroup] true).
 * Opens only because the user tapped Message somewhere — this screen never
 * opens anything else on its own.
 */
@Composable
fun ChatScreen(
    chatId: String,
    isGroup: Boolean,
    title: String,
    onBack: () -> Unit
) {
    val features = AppContainer.features
    val scope = rememberCoroutineScope()
    val profile by AppContainer.repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    var messages by remember { mutableStateOf<List<MessageEntity>>(emptyList()) }
    var input by remember { mutableStateOf("") }
    var sendError by remember { mutableStateOf("") }
    var loadingEarlier by remember { mutableStateOf(false) }
    var hasMore by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    fun reload() {
        scope.launch {
            messages = features.latestMessages(chatId, isGroup)
            hasMore = messages.size >= CHAT_PAGE_SIZE
        }
    }

    LaunchedEffect(chatId, isGroup) { reload() }
    // Scroll to the latest message when it changes.
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.scrollToItem(messages.size - 1)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Header with back
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
            }
            Text(
                text = title.ifBlank { stringResource(R.string.chat_title) },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        }

        if (messages.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.chat_no_messages))
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (hasMore) {
                    item {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    loadingEarlier = true
                                    val firstId = messages.firstOrNull()?.id ?: 0L
                                    val older = features.earlierMessages(chatId, isGroup, firstId)
                                    if (older.isEmpty()) {
                                        hasMore = false
                                    } else {
                                        messages = older + messages
                                    }
                                    loadingEarlier = false
                                }
                            },
                            enabled = !loadingEarlier
                        ) {
                            Text(stringResource(R.string.chat_load_earlier))
                        }
                    }
                }
                items(messages, key = { it.id }) { msg ->
                    val mine = msg.sender == "me"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
                    ) {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (mine) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant
                            ),
                            modifier = Modifier.widthIn(max = 280.dp)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                if (!mine) {
                                    Text(
                                        text = msg.sender,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Text(text = msg.text, style = MaterialTheme.typography.bodyMedium)
                                // Timestamps: HH:mm today, day + time otherwise,
                                // in the profile locale.
                                Text(
                                    text = remember(msg.time, arabic) {
                                        val fmt = if (Dates.dateOf(msg.time) == Dates.today()) "HH:mm"
                                        else "d MMM, HH:mm"
                                        SimpleDateFormat(fmt, Locale(if (arabic) "ar" else "en"))
                                            .format(Date(msg.time))
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        if (sendError.isNotBlank()) {
            ErrorText(stringResource(R.string.chat_send_error), modifier = Modifier.padding(horizontal = 16.dp))
        }

        // Input + Send
        Row(
            modifier = Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text(stringResource(R.string.chat_type_message)) },
                modifier = Modifier.weight(1f),
                singleLine = false,
                maxLines = 4
            )
            IconButton(
                onClick = {
                    val text = input.trim()
                    if (text.isBlank()) return@IconButton
                    scope.launch {
                        try {
                            features.sendMessage(chatId, isGroup, text)
                            input = ""
                            sendError = ""
                            messages = features.latestMessages(chatId, isGroup)
                        } catch (e: Exception) {
                            sendError = "failed"
                        }
                    }
                }
            ) {
                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.send))
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
    }
}
