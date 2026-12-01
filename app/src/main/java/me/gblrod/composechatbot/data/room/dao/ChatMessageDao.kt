package me.gblrod.composechatbot.data.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import me.gblrod.composechatbot.data.room.entity.ChatEntity
import me.gblrod.composechatbot.domain.model.MessageStatus

@Dao
interface ChatMessageDao {
    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC, id ASC")
    fun getAllMessages(): Flow<List<ChatEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: ChatEntity): Long

    @Query("UPDATE chat_messages SET status = :status WHERE id = :messageId")
    suspend fun updateMessageStatus(messageId: Long, status: String): Int

    @Transaction
    suspend fun completeUserMessage(userMessageId: Long, modelMessage: ChatEntity) {
        val updatedRows = updateMessageStatus(
            messageId = userMessageId,
            status = MessageStatus.SENT.value
        )

        check(updatedRows == 1) {
            "User message not found: $userMessageId"
        }

        insertMessage(modelMessage)
    }

    @Query("UPDATE chat_messages SET status = :failedStatus WHERE status = :pendingStatus")
    suspend fun markPendingMessagesAsFailed(
        failedStatus: String = MessageStatus.FAILED.value,
        pendingStatus: String = MessageStatus.PENDING.value
    ): Int

    @Query("UPDATE chat_messages SET status = :pendingStatus, timestamp = :timestamp WHERE id = :messageId AND status = :failedStatus")
    suspend fun markMessageForRetry(
        pendingStatus: String = MessageStatus.PENDING.value,
        timestamp: Long,
        messageId: Long,
        failedStatus: String = MessageStatus.FAILED.value
    ): Int

    @Query("DELETE FROM chat_messages")
    suspend fun deleteAllMessages()
}