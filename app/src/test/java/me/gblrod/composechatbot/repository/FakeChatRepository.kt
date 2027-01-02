package me.gblrod.composechatbot.repository

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import me.gblrod.composechatbot.domain.exception.ChatException
import me.gblrod.composechatbot.domain.model.ChatMessage
import me.gblrod.composechatbot.domain.model.MessageStatus
import me.gblrod.composechatbot.domain.repository.ChatRepository

class FakeChatRepository(
    initialMessages: List<ChatMessage> = emptyList(),
    private val recoveryException: ChatException.Persistence? = null
) : ChatRepository {
    private val _messages = MutableStateFlow(initialMessages)

    val operations = mutableListOf<Operation>()

    var streamChunks: List<String> = listOf("Fake AI Response")
    var sendException: ChatException? = null
    private var idCounter = 100L

    override val messages: Flow<List<ChatMessage>> = flow {
        operations.add(Operation.COLLECT_MESSAGES)
        emitAll(_messages)
    }

    override suspend fun saveImage(uri: Uri): String {
        operations.add(Operation.SAVE_IMAGE)
        return "chat_images/fake_image.jpg"
    }

    override suspend fun markPendingMessagesAsFailed(): Int {
        operations.add(Operation.MARK_PENDING_MESSAGES_AS_FAILED)

        recoveryException?.let { throw it }

        val pendingCount = _messages.value.count {
            it.status == MessageStatus.PENDING
        }

        _messages.value = _messages.value.map {
            if (it.status == MessageStatus.PENDING) it.copy(status = MessageStatus.FAILED) else it
        }

        return pendingCount
    }

    fun emitMessages(messages: List<ChatMessage>) {
        _messages.value = messages
    }

    override fun sendMessageStream(
        question: String,
        history: List<ChatMessage>,
        imageUri: String?
    ): Flow<String> = flow {
        operations.add(Operation.SEND_MESSAGE_STREAM)
        sendException?.let { throw it }

        streamChunks.forEach {
            emit(it)
        }
    }

    override suspend fun insertMessage(message: ChatMessage): Long {
        operations.add(Operation.INSERT_MESSAGE)
        val generatedId = if (message.id == 0L) idCounter++ else message.id
        val messageToInsert = message.copy(id = generatedId)
        _messages.value += messageToInsert
        return generatedId
    }

    override suspend fun updateMessageStatus(messageId: Long, status: MessageStatus) {
        operations.add(Operation.UPDATE_MESSAGE_STATUS)
        _messages.value = _messages.value.map {
            if (it.id == messageId) it.copy(status = status) else it
        }
    }

    override suspend fun completeUserMessage(userMessageId: Long, modelMessage: ChatMessage) {
        operations.add(Operation.COMPLETE_USER_MESSAGE)

        val generatedModelId = if (modelMessage.id == 0L) idCounter++ else modelMessage.id
        val modelToInsert =
            modelMessage.copy(id = generatedModelId, replyToMessageId = userMessageId)

        _messages.value = _messages.value.map {
            if (it.id == userMessageId) it.copy(status = MessageStatus.SENT) else it
        } + modelToInsert
    }

    override suspend fun clearMessages() {
        operations.add(Operation.CLEAR_MESSAGES)
        _messages.value = emptyList()
    }

    override suspend fun markMessageForRetry(messageId: Long): Boolean {
        operations.add(Operation.MARK_MESSAGE_FOR_RETRY)
        val exists = _messages.value.any { it.id == messageId }
        if (exists) {
            _messages.value = _messages.value.map {
                if (it.id == messageId) it.copy(status = MessageStatus.PENDING) else it
            }
        }
        return exists
    }

    enum class Operation {
        MARK_PENDING_MESSAGES_AS_FAILED,
        COLLECT_MESSAGES,
        INSERT_MESSAGE,
        SEND_MESSAGE_STREAM,
        COMPLETE_USER_MESSAGE,
        UPDATE_MESSAGE_STATUS,
        CLEAR_MESSAGES,
        MARK_MESSAGE_FOR_RETRY,
        SAVE_IMAGE
    }
}