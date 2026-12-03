package me.gblrod.composechatbot.data.room.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
                ALTER TABLE chat_messages
                ADD COLUMN reply_to_message_id INTEGER
            """.trimIndent()
        )
    }
}