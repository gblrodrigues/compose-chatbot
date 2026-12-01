package me.gblrod.composechatbot.app

import android.content.ClipData
import android.net.Uri
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import me.gblrod.composechatbot.domain.model.ChatMessage
import me.gblrod.composechatbot.feature.chat.screen.ChatScreen
import me.gblrod.composechatbot.feature.chat.state.ChatUiEvent
import me.gblrod.composechatbot.feature.settings.model.ThemeOptions
import me.gblrod.composechatbot.shared.components.AppSnackbar
import me.gblrod.composechatbot.shared.components.ChatTopBar

@Composable
fun ComposeChatbotApp(
    currentTheme: ThemeOptions,
    onThemeSelected: (ThemeOptions) -> Unit,
    onClearConversation: () -> Unit,
    onSendMessage: (String, Uri?) -> Unit,
    messageList: List<ChatMessage>,
    isLoading: Boolean,
    events: Flow<ChatUiEvent>,
    isHistoryLoaded: Boolean,
    isClearing: Boolean,
    onRetryMessage: (Long) -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    val localClipboard = LocalClipboard.current

    LaunchedEffect(events, configuration) {
        events.collect { event ->
            when (event) {
                is ChatUiEvent.ShowSnackbar -> {
                    snackbarHostState.showSnackbar(
                        message = resources.getString(event.message),
                        withDismissAction = true,
                        duration = SnackbarDuration.Short
                    )
                }
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            ChatTopBar(
                currentTheme = currentTheme,
                onThemeSelected = onThemeSelected,
                onClearConversation = { onClearConversation() },
                onShowClearConversationIcon = messageList.isNotEmpty(),
                isClearing = isClearing
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState
            ) { snackbarData ->
                AppSnackbar(
                    snackbarData = snackbarData
                )
            }
        }
    ) { paddingValues ->
        ChatScreen(
            isLoading = isLoading,
            messageList = messageList,
            onMessageSend = { it, uri ->
                onSendMessage(it, uri)
            },
            isHistoryLoaded = isHistoryLoaded,
            isClearing = isClearing,
            onCopyMessage = { response ->
                scope.launch {
                    localClipboard.setClipEntry(
                        clipEntry = ClipEntry(
                            clipData = ClipData.newPlainText(
                                "response",
                                response
                            )
                        )
                    )
                }
            },
            onRetryMessage = { messageId ->
                onRetryMessage(messageId)
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues = paddingValues),
        )
    }
}