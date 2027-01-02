package me.gblrod.composechatbot.feature.chat.viewModel

import android.util.Log
import androidx.lifecycle.ViewModelStore
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.gblrod.composechatbot.R
import me.gblrod.composechatbot.domain.exception.ChatException
import me.gblrod.composechatbot.domain.model.ChatMessage
import me.gblrod.composechatbot.domain.model.MessageRole
import me.gblrod.composechatbot.domain.model.MessageStatus
import me.gblrod.composechatbot.domain.repository.ChatRepository
import me.gblrod.composechatbot.feature.chat.state.ChatUiEvent
import me.gblrod.composechatbot.repository.FakeChatRepository
import me.gblrod.composechatbot.repository.FakeChatRepository.Operation
import me.gblrod.composechatbot.rules.MainDispatcherRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()
    private val markPendingMessagesAsFailed = Operation.MARK_PENDING_MESSAGES_AS_FAILED
    private val collectMessages = Operation.COLLECT_MESSAGES

    private lateinit var viewModelStore: ViewModelStore
    private var viewModelId = 0

    @Before
    fun setUp() {
        viewModelStore = ViewModelStore()
        viewModelId = 0

        mockkStatic(Log::class)

        every {
            Log.e(any(), any(), any())
        } returns 0
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        mainDispatcherRule.testDispatcher.scheduler.advanceUntilIdle()

        unmockkStatic(Log::class)
    }

    @Test
    fun shouldMarkPendingMessagesAsFailedOnInitialization() = runTest {
        val fakeChatRepository = FakeChatRepository(initialMessages = initialMessagesWithPending())
        val chatViewModel = createChatViewModel(repository = fakeChatRepository)

        runCurrent()
        assertEquals(
            listOf(markPendingMessagesAsFailed, collectMessages),
            fakeChatRepository.operations
        )
        assertTrue(chatViewModel.isHistoryLoaded)
        assertEquals(
            initialMessagesWithPending().map { it.copy(status = MessageStatus.FAILED) },
            chatViewModel.messageList.toList()
        )
    }

    @Test
    fun shouldLoadMessagesAndMarkHistoryAsLoaded() = runTest {
        val fakeChatRepository = FakeChatRepository(initialMessages = initialMessagesWithSent())
        val chatViewModel = createChatViewModel(repository = fakeChatRepository)

        runCurrent()
        assertTrue(chatViewModel.isHistoryLoaded)
        assertEquals(initialMessagesWithSent(), chatViewModel.messageList.toList())
    }

    @Test
    fun shouldUpdateMessageListWhenRepositoryEmitsNewMessages() = runTest {
        val fakeChatRepository = FakeChatRepository(initialMessages = initialMessagesWithSent())
        val chatViewModel = createChatViewModel(repository = fakeChatRepository)

        runCurrent()
        assertTrue(chatViewModel.isHistoryLoaded)
        assertEquals(initialMessagesWithSent(), chatViewModel.messageList.toList())

        val updatedMessages = initialMessagesWithSent() + ChatMessage(
            id = 3L,
            message = "What is Kotlin?",
            role = MessageRole.USER
        )

        fakeChatRepository.emitMessages(messages = updatedMessages)

        runCurrent()
        assertEquals(updatedMessages, chatViewModel.messageList.toList())
    }

    @Test
    fun shouldEmitPersistenceErrorAndContinueLoadingHistoryWhenRecoveryFails() = runTest {
        val fakeChatRepository = FakeChatRepository(
            initialMessages = initialMessagesWithPending(),
            recoveryException = ChatException.Persistence(
                cause = IOException("Database error")
            )
        )

        val chatViewModel = createChatViewModel(repository = fakeChatRepository)

        runCurrent()
        val event = chatViewModel.events.first()

        assertEquals(
            ChatUiEvent.ShowSnackbar(R.string.chat_exception_persistence),
            event
        )
        assertEquals(
            listOf(markPendingMessagesAsFailed, collectMessages),
            fakeChatRepository.operations
        )
        assertTrue(chatViewModel.isHistoryLoaded)
        assertEquals(
            initialMessagesWithPending(),
            chatViewModel.messageList.toList()
        )
    }

    @Test
    fun shouldSuccessfullySendMessageAndReceiveStreamingResponse() = runTest {
        val fakeChatRepository = FakeChatRepository(initialMessages = emptyList()).apply {
            streamChunks = listOf(
                "Kotlin is a modern ",
                "programming language."
            )
        }
        val chatViewModel = createChatViewModel(repository = fakeChatRepository)

        runCurrent()

        chatViewModel.sendMessage(question ="Tell me about Kotlin", imageUri = null)
        runCurrent()

        assertFalse(chatViewModel.isLoading)
        assertEquals(
            listOf(
                Operation.INSERT_MESSAGE,
                Operation.SEND_MESSAGE_STREAM,
                Operation.COMPLETE_USER_MESSAGE
            ),
            fakeChatRepository.operations.takeLast(3)
        )

        val messages = chatViewModel.messageList.toList()
        assertEquals(2, messages.size)

        val userMsg = messages.first { it.role == MessageRole.USER }
        val modelMsg = messages.first { it.role == MessageRole.MODEL }

        assertEquals("Tell me about Kotlin", userMsg.message)
        assertEquals(MessageStatus.SENT, userMsg.status)
        assertEquals("Kotlin is a modern programming language.", modelMsg.message)
        assertEquals(MessageStatus.SENT, modelMsg.status)
        assertEquals(userMsg.id, modelMsg.replyToMessageId)
    }

    @Test
    fun shouldRetryFailedMessageSuccessfully() = runTest {
        val failedUserMessage = ChatMessage(
            id = 1L,
            message = "Tell me a joke",
            role = MessageRole.USER,
            status = MessageStatus.FAILED
        )
        val fakeChatRepository = FakeChatRepository(initialMessages = listOf(failedUserMessage)).apply {
            streamChunks = listOf(
                "Why did the programmer quit his job? ",
                "Because he didn't get arrays."
            )
        }
        val chatViewModel = createChatViewModel(repository = fakeChatRepository)

        runCurrent()

        chatViewModel.retryMessage(messageId = 1L)
        runCurrent()

        assertFalse(chatViewModel.isLoading)
        assertEquals(
            listOf(
                Operation.MARK_MESSAGE_FOR_RETRY,
                Operation.SEND_MESSAGE_STREAM,
                Operation.COMPLETE_USER_MESSAGE
            ),
            fakeChatRepository.operations.takeLast(3)
        )

        val messages = chatViewModel.messageList.toList()
        val retriedUserMsg = messages.first { it.id == 1L }
        val modelMsg = messages.first { it.role == MessageRole.MODEL }

        assertEquals(MessageStatus.SENT, retriedUserMsg.status)
        assertEquals("Why did the programmer quit his job? Because he didn't get arrays.", modelMsg.message)
        assertEquals(retriedUserMsg.id, modelMsg.replyToMessageId)
        assertEquals(MessageStatus.SENT, modelMsg.status)
    }

    @Test
    fun shouldClearConversationSuccessfully() = runTest {
        val fakeChatRepository = FakeChatRepository(initialMessages = initialMessagesWithSent())
        val chatViewModel = createChatViewModel(repository = fakeChatRepository)

        runCurrent()
        assertEquals(2, chatViewModel.messageList.size)

        chatViewModel.clearConversation()
        runCurrent()

        assertTrue(fakeChatRepository.operations.contains(Operation.CLEAR_MESSAGES))
        assertTrue(chatViewModel.messageList.isEmpty())
        assertFalse(chatViewModel.isClearing)
    }

    @Test
    fun shouldHandleNetworkErrorWhenSendingMessage() = runTest {
        val fakeChatRepository = FakeChatRepository(initialMessages = emptyList()).apply {
            sendException = ChatException.Network(cause = IOException("No internet"))
        }
        val chatViewModel = createChatViewModel(repository = fakeChatRepository)

        runCurrent()

        chatViewModel.sendMessage(question ="Hello Gemini", imageUri = null)
        runCurrent()

        val event = chatViewModel.events.first()

        assertEquals(ChatUiEvent.ShowSnackbar(R.string.chat_exception_network), event)
        assertFalse(chatViewModel.isLoading)
        assertTrue(fakeChatRepository.operations.contains(Operation.UPDATE_MESSAGE_STATUS))
        assertFalse(fakeChatRepository.operations.contains(Operation.COMPLETE_USER_MESSAGE))

        val messages = chatViewModel.messageList.toList()
        val failedUserMsg = messages.first { it.role == MessageRole.USER }
        assertEquals(MessageStatus.FAILED, failedUserMsg.status)
        assertFalse(messages.any { it.role == MessageRole.MODEL })
    }

    private fun initialMessagesWithSent(): List<ChatMessage> {
        return listOf(
            ChatMessage(
                id = 1L,
                message = "Hello!",
                role = MessageRole.USER
            ),
            ChatMessage(
                id = 2L,
                message = "Hello! How can I help you?",
                role = MessageRole.MODEL
            )
        )
    }

    private fun initialMessagesWithPending(): List<ChatMessage> {
        return listOf(
            ChatMessage(
                id = 1L,
                message = "Hello!",
                role = MessageRole.USER,
                status = MessageStatus.PENDING
            )
        )
    }

    private fun createChatViewModel(repository: ChatRepository): ChatViewModel {
        return ChatViewModel(chatRepository = repository).also {
            viewModelStore.put(key = "ChatViewModel-${viewModelId++}", viewModel = it)
        }
    }
}