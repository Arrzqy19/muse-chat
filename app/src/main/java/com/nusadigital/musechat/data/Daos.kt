package com.nusadigital.musechat.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY id ASC")
    fun observeAll(): Flow<List<Account>>

    @Query("SELECT * FROM accounts ORDER BY id ASC")
    suspend fun getAll(): List<Account>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: Long): Account?

    @Query("SELECT COUNT(*) FROM accounts")
    suspend fun count(): Int

    @Insert
    suspend fun insert(account: Account): Long

    @Update
    suspend fun update(account: Account)

    @Delete
    suspend fun delete(account: Account)

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface ChatDao {
    @Insert
    suspend fun insertThread(thread: ChatThread): Long

    @Update
    suspend fun updateThread(thread: ChatThread)

    /** Cari thread berdasarkan topik ("langsung:<accountId>" atau "grup"). */
    @Query("SELECT * FROM chat_threads WHERE topic = :topic ORDER BY createdAt DESC LIMIT 1")
    suspend fun getThreadByTopic(topic: String): ChatThread?

    @Query("SELECT * FROM chat_threads WHERE id = :id")
    suspend fun getThreadById(id: Long): ChatThread?

    /** Daftar chat, terbaru dulu (yang belum ada pesan tetap muncul di bawah). */
    @Query("SELECT * FROM chat_threads ORDER BY lastMessageAt DESC, createdAt DESC")
    fun observeThreads(): Flow<List<ChatThread>>

    @Query("SELECT * FROM chat_messages WHERE threadId = :threadId ORDER BY timestamp ASC, id ASC")
    fun observeMessages(threadId: Long): Flow<List<ChatMessage>>

    @Query("SELECT * FROM chat_messages WHERE threadId = :threadId ORDER BY timestamp ASC, id ASC")
    suspend fun getMessages(threadId: Long): List<ChatMessage>

    @Insert
    suspend fun insertMessage(message: ChatMessage): Long

    @Query("DELETE FROM chat_threads WHERE id = :threadId")
    suspend fun deleteThread(threadId: Long)

    @Query("DELETE FROM chat_threads WHERE topic = :topic")
    suspend fun deleteThreadByTopic(topic: String)
}
