package com.nusadigital.musechat.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** Satu percakapan di daftar chat (ala WhatsApp). */
@Entity(tableName = "chat_threads")
data class ChatThread(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** "DIRECT" (chat 1 lawan 1 dengan satu Muse) atau "GROUP" (relay Sofia + Cosmo). */
    val kind: String,
    /** Judul yang tampil di daftar chat, mis. "Sofia" atau "Sofia + Cosmo". */
    val title: String,
    /** ID akun peserta, dipisah koma, sesuai urutan giliran relay. */
    val accountIdsCsv: String,
    /** Topik unik: "langsung:<accountId>" untuk DIRECT, "grup" untuk GROUP. */
    val topic: String,
    /** Pesan terakhir (untuk pratinjau di daftar chat). */
    val lastMessage: String = "",
    /** Waktu pesan terakhir (epoch millis, untuk pratinjau + urutan). */
    val lastMessageAt: Long = 0L,
    /** Jumlah pesan belum dibaca di thread ini. */
    val unreadCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)

/** Satu pesan dalam sebuah thread chat. */
@Entity(
    tableName = "chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatThread::class,
            parentColumns = ["id"],
            childColumns = ["threadId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("threadId")]
)
data class ChatMessage(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val threadId: Long,
    /** ID akun Muse pengirim; null untuk pesan pengguna/sistem. */
    val accountId: Long? = null,
    /** Nama pengirim yang ditampilkan (nama akun / "Anda" / "Sistem"). */
    val senderLabel: String,
    val content: String,
    /** "USER", "AGENT", atau "SYSTEM". */
    val kind: String = "AGENT",
    val timestamp: Long = System.currentTimeMillis()
)
