package me.gblrod.composechatbot.feature.chat.viewModel

import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import me.gblrod.composechatbot.R
import me.gblrod.composechatbot.domain.exception.ChatException
import me.gblrod.composechatbot.domain.model.ChatMessage
import me.gblrod.composechatbot.domain.model.MessageRole
import me.gblrod.composechatbot.domain.model.MessageStatus
import me.gblrod.composechatbot.domain.repository.ChatRepository
import me.gblrod.composechatbot.feature.chat.state.ChatUiEvent
import javax.inject.Inject

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val chatRepository: ChatRepository
) : ViewModel() {
    val messageList = mutableStateListOf<ChatMessage>()

    var isLoading by mutableStateOf(false)
        private set

    var isHistoryLoaded by mutableStateOf(false)
        private set

    var isClearing by mutableStateOf(false)
        private set

    var streamingMessage by mutableStateOf<ChatMessage?>(null)
        private set

    val displayedMessages: List<ChatMessage>
        get() = messageList + listOfNotNull(element = streamingMessage?.takeIf { it.message.isNotBlank() })

    private var streamingUserMessageId: Long? = null

    private val _events = Channel<ChatUiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private var currentJob: Job? = null

    init {
        viewModelScope.launch {
            try {
                chatRepository.markPendingMessagesAsFailed()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ChatException.Persistence) {
                Log.e("ChatViewModel", "Erro ao recuperar mensagens pendentes", e)

                _events.send(element = ChatUiEvent.ShowSnackbar(message = R.string.chat_exception_persistence))
            }

            chatRepository.messages.collect { messages ->
                messageList.clear()
                messageList.addAll(elements = messages)

                val userMessageId = streamingUserMessageId
                val currentStreamingMessage = streamingMessage

                if (userMessageId != null && currentStreamingMessage != null) {
                    val userMessageSent = messages.any {
                        it.id == userMessageId && it.status == MessageStatus.SENT
                    }

                    val modelMessagePersisted = messages.any {
                        it.role == MessageRole.MODEL && it.message == currentStreamingMessage.message
                    }

                    if (userMessageSent && modelMessagePersisted) {
                        clearStreamingMessage()
                    }
                }

                isHistoryLoaded = true
            }
        }
    }

    fun sendMessage(question: String, imageUri: Uri?) {
        val cleanQuestion = question.trim()
        if (!isHistoryLoaded || (cleanQuestion.isBlank() && imageUri == null) || isLoading || isClearing) return

        val history = messageList.filter {
            it.status == MessageStatus.SENT
        }

        isLoading = true

        currentJob = viewModelScope.launch {
            var userMessageId: Long? = null

            try {
                val imagePath = imageUri?.let {
                    chatRepository.saveImage(it)
                }

                val userMessage = ChatMessage(
                    message = cleanQuestion,
                    role = MessageRole.USER,
                    status = MessageStatus.PENDING,
                    imagePath = imagePath
                )

                val insertedMessageId = chatRepository.insertMessage(
                    message = userMessage
                )

                userMessageId = insertedMessageId

                streamModelMessage(
                    question = cleanQuestion,
                    history = history,
                    imageUri = imagePath,
                    userMessageId = insertedMessageId
                )

            } catch (e: CancellationException) {
                clearStreamingMessage()
                throw e

            } catch (e: ChatException) {
                clearStreamingMessage()
                Log.e("ChatViewModel", "Erro ao enviar mensagem", e)

                val error = if (userMessageId != null) {
                    try {
                        chatRepository.updateMessageStatus(
                            messageId = userMessageId,
                            status = MessageStatus.FAILED
                        )

                        e
                    } catch (persistenceError: ChatException.Persistence) {
                        Log.e(
                            "ChatViewModel",
                            "Erro ao atualizar status da mensagem",
                            persistenceError
                        )

                        persistenceError
                    }
                } else e

                _events.send(element = ChatUiEvent.ShowSnackbar(error.toMessageResource()))

            } finally {
                isLoading = false
                currentJob = null
            }
        }
    }

    fun clearConversation() {
        if (isClearing) return

        isClearing = true

        viewModelScope.launch {
            try {
                currentJob?.cancelAndJoin()
                currentJob = null

                chatRepository.clearMessages()

            } catch (e: CancellationException) {
                throw e

            } catch (e: ChatException.Persistence) {
                Log.e("ChatViewModel", "Erro ao limpar conversa", e)

                _events.send(element = ChatUiEvent.ShowSnackbar(R.string.chat_exception_persistence))

            } finally {
                currentJob = null
                isLoading = false
                isClearing = false
            }
        }
    }


    fun retryMessage(messageId: Long) {
        if (!isHistoryLoaded || isLoading || isClearing) return

        val messageIndex = messageList.indexOfFirst {
            it.id == messageId
        }

        if (messageIndex == -1) return
        val failedMessage = messageList[messageIndex]
        if (failedMessage.role != MessageRole.USER || failedMessage.status != MessageStatus.FAILED) return

        val history = messageList
            .take(messageIndex)
            .filter { it.status == MessageStatus.SENT }

        isLoading = true

        currentJob = viewModelScope.launch {
            try {
                val markedForRetry = chatRepository.markMessageForRetry(messageId)

                if (!markedForRetry) return@launch

                streamModelMessage(
                    question = failedMessage.message,
                    history = history,
                    imageUri = failedMessage.imagePath,
                    userMessageId = messageId
                )

            } catch (e: CancellationException) {
                clearStreamingMessage()
                throw e

            } catch (e: ChatException) {
                clearStreamingMessage()
                Log.e("ChatViewModel", "Erro ao tentar reenviar mensagem", e)

                val error = try {
                    chatRepository.updateMessageStatus(
                        messageId = messageId,
                        status = MessageStatus.FAILED
                    )

                    e
                } catch (persistenceError: ChatException.Persistence) {
                    Log.e("ChatViewModel", "Erro ao atualizar status da mensagem", persistenceError)

                    persistenceError
                }

                _events.send(element = ChatUiEvent.ShowSnackbar(error.toMessageResource()))

            } finally {
                isLoading = false
                currentJob = null
            }
        }
    }

    private fun clearStreamingMessage() {
        streamingMessage = null
        streamingUserMessageId = null
    }

    private suspend fun streamModelMessage(
        question: String,
        history: List<ChatMessage>,
        imageUri: String?,
        userMessageId: Long
    ) {
        streamingUserMessageId = userMessageId

        val accumulatedResponse = StringBuilder()

        streamingMessage = ChatMessage(
            id = -1L,
            message = "",
            role = MessageRole.MODEL
        )

        chatRepository.sendMessageStream(
            question = question,
            history = history,
            imageUri = imageUri
        ).collect { chunk ->
            accumulatedResponse.append(chunk)

            streamingMessage = streamingMessage?.copy(
                message = accumulatedResponse.toString()
            )
        }

        val modelMessage = ChatMessage(
            message = accumulatedResponse.toString(),
            role = MessageRole.MODEL
        )

        chatRepository.completeUserMessage(
            userMessageId = userMessageId,
            modelMessage = modelMessage
        )
    }

    private fun ChatException.toMessageResource(): Int {
        return when (this) {
            is ChatException.Network -> R.string.chat_exception_network
            is ChatException.QuotaExceeded -> R.string.chat_exception_quota_exceeded
            is ChatException.Timeout -> R.string.chat_exception_timeout
            is ChatException.ContentBlocked -> R.string.chat_exception_content_blocked
            is ChatException.Server -> R.string.chat_exception_server
            is ChatException.Persistence -> R.string.chat_exception_persistence
            is ChatException.Unknown -> R.string.chat_exception_unknown
        }
    }
}