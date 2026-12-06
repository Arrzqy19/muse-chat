package com.nusadigital.musechat.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.nusadigital.musechat.data.Account
import com.nusadigital.musechat.data.AppDatabase
import com.nusadigital.musechat.data.ChatMessage
import com.nusadigital.musechat.data.ChatThread
import com.nusadigital.musechat.data.CookieHelper
import com.nusadigital.musechat.data.MuseDom
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Operasi WebView yang dibutuhkan chat/relay. Diimplementasikan oleh layar
 * (ChatScreen) dengan WebView sungguhan; ViewModel hanya memakai
 * interface ini supaya logika chat terpisah dari Android WebView.
 */
interface RelayWebOps {
    /** Muat URL dan tunggu sampai halaman selesai dimuat. */
    suspend fun load(url: String)

    /** Jalankan JS dan kembalikan hasil evaluateJavascript (string JSON). */
    suspend fun eval(js: String): String?

    /**
     * Pulihkan cookie akun (ganti sesi WebView ke akun itu).
     * Mengembalikan true kalau setelah dipulihkan ada cookie muse.ai
     * di WebView (sesi akun itu benar-benar terpasang).
     */
    suspend fun restoreCookies(snapshotJson: String): Boolean
}

/** Hasil menunggu kolom chat Muse siap. */
private enum class ChatReadyResult { READY, SESSION_EXPIRED, TIMEOUT }

class ChatViewModel(app: Application) : AndroidViewModel(app) {
    private val db = AppDatabase.get(app)
    private val accountDao = db.accountDao()
    private val chatDao = db.chatDao()

    val accounts: StateFlow<List<Account>> =
        accountDao.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val threads: StateFlow<List<ChatThread>> =
        chatDao.observeThreads().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** WebView ops, dipasang oleh ChatScreen saat WebView siap. */
    var webOps: RelayWebOps? = null

    private val _threadId = MutableStateFlow<Long?>(null)
    val threadId: StateFlow<Long?> = _threadId.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status.asStateFlow()

    /** Muse yang sedang dipilih untuk chat langsung. */
    private val _selectedDirectAccountId = MutableStateFlow<Long?>(null)
    val selectedDirectAccountId: StateFlow<Long?> = _selectedDirectAccountId.asStateFlow()

    /** True saat pesan chat langsung sedang dikirim/ditunggu balasannya. */
    private val _directBusy = MutableStateFlow(false)
    val directBusy: StateFlow<Boolean> = _directBusy.asStateFlow()

    /** Thread yang sedang dibuka di layar chat (untuk badge belum dibaca). */
    private var openThreadId: Long? = null

    private var relayJob: Job? = null
    private var observeJob: Job? = null
    private var currentThreadMessages: MutableStateFlow<List<ChatMessage>> =
        MutableStateFlow(emptyList())

    /** Balasan terakhir yang sudah dicatat, per thread (untuk mendeteksi balasan baru). */
    private val lastReplyByThread = mutableMapOf<Long, String>()

    fun observeThreadMessages(threadId: Long) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            chatDao.observeMessages(threadId).collect {
                currentThreadMessages.value = it
            }
        }
    }

    fun threadMessages(): StateFlow<List<ChatMessage>> = currentThreadMessages

    /** Tandai thread sedang dibuka (badge belum dibaca direset). */
    fun markThreadOpen(threadId: Long?) {
        openThreadId = threadId
        if (threadId == null) return
        viewModelScope.launch {
            val thread = chatDao.getThreadById(threadId) ?: return@launch
            if (thread.unreadCount > 0) {
                chatDao.updateThread(thread.copy(unreadCount = 0))
            }
        }
    }

    // ------------------------------------------------------------------
    // Thread: pastikan tiap akun yang masuk punya chat 1 lawan 1, dan
    // ada satu thread grup (relay) kalau minimal 2 akun masuk.
    // Dipanggil dari daftar chat setiap kali daftar akun berubah.
    // ------------------------------------------------------------------
    fun ensureThreads() {
        viewModelScope.launch {
            val signedIn = accountDao.getAll().filter { it.signedIn }
            for (acc in signedIn) {
                val topic = directTopic(acc.id)
                if (chatDao.getThreadByTopic(topic) == null) {
                    chatDao.insertThread(
                        ChatThread(
                            kind = "DIRECT",
                            title = acc.label,
                            accountIdsCsv = acc.id.toString(),
                            topic = topic
                        )
                    )
                }
            }
            if (signedIn.size >= 2) {
                val title = signedIn.joinToString(" + ") { it.label }
                val existing = chatDao.getThreadByTopic(GROUP_TOPIC)
                if (existing == null) {
                    chatDao.insertThread(
                        ChatThread(
                            kind = "GROUP",
                            title = title,
                            accountIdsCsv = signedIn.joinToString(",") { it.id.toString() },
                            topic = GROUP_TOPIC
                        )
                    )
                } else if (existing.title != title ||
                    existing.accountIdsCsv != signedIn.joinToString(",") { it.id.toString() }
                ) {
                    chatDao.updateThread(
                        existing.copy(
                            title = title,
                            accountIdsCsv = signedIn.joinToString(",") { it.id.toString() }
                        )
                    )
                }
            }
        }
    }

    /** Hapus thread chat langsung milik akun yang dihapus/keluar. */
    fun removeDirectThread(accountId: Long) {
        viewModelScope.launch {
            chatDao.deleteThreadByTopic(directTopic(accountId))
        }
    }

    companion object {
        const val GROUP_TOPIC = "grup"
    }

    // ------------------------------------------------------------------
    // Chat langsung: pilih SATU Muse, beri tugas, baca balasannya.
    // Tiap Muse punya thread-nya sendiri, tersimpan di Room sehingga
    // tetap ada setelah aplikasi dibuka lagi.
    // ------------------------------------------------------------------

    /** Buka thread yang sudah ada (dari daftar chat): amati pesannya, tandai dibaca. */
    fun openThread(thread: ChatThread) {
        _threadId.value = thread.id
        observeThreadMessages(thread.id)
        markThreadOpen(thread.id)
        if (thread.kind == "DIRECT") {
            thread.accountIdsCsv.toLongOrNull()?.let { _selectedDirectAccountId.value = it }
        }
    }

    /** Buka thread chat langsung dengan akun ini. */
    fun openDirectChat(account: Account) {
        _selectedDirectAccountId.value = account.id
        viewModelScope.launch {
            val topic = directTopic(account.id)
            val existing = chatDao.getThreadByTopic(topic)
            val tid = existing?.id ?: chatDao.insertThread(
                ChatThread(
                    kind = "DIRECT",
                    title = account.label,
                    accountIdsCsv = account.id.toString(),
                    topic = topic
                )
            )
            _threadId.value = tid
            observeThreadMessages(tid)
            markThreadOpen(tid)
        }
    }

    /** Buka thread grup (relay Sofia + Cosmo). */
    fun openGroupChat() {
        viewModelScope.launch {
            val signedIn = accountDao.getAll().filter { it.signedIn }
            if (signedIn.size < 2) {
                _status.value = "Butuh minimal 2 akun yang masih masuk untuk obrolan grup."
                return@launch
            }
            val title = signedIn.joinToString(" + ") { it.label }
            val existing = chatDao.getThreadByTopic(GROUP_TOPIC)
            val tid = existing?.id ?: chatDao.insertThread(
                ChatThread(
                    kind = "GROUP",
                    title = title,
                    accountIdsCsv = signedIn.joinToString(",") { it.id.toString() },
                    topic = GROUP_TOPIC
                )
            )
            _threadId.value = tid
            observeThreadMessages(tid)
            markThreadOpen(tid)
        }
    }

    private fun directTopic(accountId: Long) = "langsung:$accountId"

    /** Simpan pesan + perbarui pratinjau & badge thread. */
    private suspend fun insertChatMessage(message: ChatMessage) {
        chatDao.insertMessage(message)
        val thread = chatDao.getThreadById(message.threadId) ?: return
        val isOpen = openThreadId == message.threadId
        val unread = if (isOpen || message.kind == "USER") {
            thread.unreadCount
        } else {
            thread.unreadCount + 1
        }
        chatDao.updateThread(
            thread.copy(
                lastMessage = message.content,
                lastMessageAt = message.timestamp,
                unreadCount = unread
            )
        )
    }

    /** Kirim pesan ke Muse yang sedang dipilih di chat langsung. */
    fun sendDirectMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val ops = webOps
        if (ops == null) {
            _status.value = "WebView belum siap. Coba lagi sebentar lagi."
            return
        }
        val accountId = _selectedDirectAccountId.value
        val account = accounts.value.firstOrNull { it.id == accountId }
        if (account == null) {
            _status.value = "Pilih dulu Muse yang mau diberi tugas."
            return
        }
        val tid = _threadId.value
        if (tid == null) {
            _status.value = "Buka dulu chat Muse ini."
            return
        }
        if (_directBusy.value) return
        _directBusy.value = true
        _status.value = "Mengirim ke ${account.label}…"
        viewModelScope.launch {
            try {
                insertChatMessage(
                    ChatMessage(
                        threadId = tid,
                        accountId = null,
                        senderLabel = "Anda",
                        content = trimmed,
                        kind = "USER"
                    )
                )
                // 0) Snapshot harus berisi cookie muse.ai.
                if (!CookieHelper.looksLikeMuseSession(account.cookiesJson)) {
                    insertSystemMessage(tid, sessionExpiredText(account))
                    return@launch
                }
                // 1) Ganti sesi WebView ke akun ini dan pastikan
                //    cookie-nya benar-benar terpasang.
                val restored = ops.restoreCookies(account.cookiesJson)
                if (!restored) {
                    insertSystemMessage(tid, sessionExpiredText(account))
                    return@launch
                }
                // 2) Muat Muse.
                ops.load(MuseDom.MUSE_HOME_URL)
                // 3) Tunggu kolom chat siap (poll tiap 2 detik, maks 60 detik).
                when (waitForChatReady(ops)) {
                    ChatReadyResult.READY -> Unit
                    ChatReadyResult.SESSION_EXPIRED -> {
                        insertSystemMessage(tid, sessionExpiredText(account))
                        return@launch
                    }
                    ChatReadyResult.TIMEOUT -> {
                        insertSystemMessage(
                            tid,
                            "Tidak menemukan kolom chat Muse dalam 60 detik. " +
                                "Tampilan web Muse mungkin berubah."
                        )
                        return@launch
                    }
                }
                // 4) Kirim pesan.
                val sendJson = ops.eval(MuseDom.sendMessageJs(trimmed))
                val sendOk = sendJson?.let { parseOk(it) } ?: false
                if (!sendOk) {
                    val reason = sendJson?.let { parseError(it) }
                        ?: "tidak bisa menemukan kolom chat"
                    insertSystemMessage(
                        tid,
                        "${account.label} tidak bisa mengirim pesan ke Muse ($reason). " +
                            "Tampilan web Muse mungkin berubah."
                    )
                    return@launch
                }
                // 5) Tunggu balasan.
                _status.value = "Menunggu balasan ${account.label}…"
                val previous = lastReplyByThread[tid] ?: ""
                val reply = waitForReply(ops, previous)
                if (reply == null) {
                    insertSystemMessage(
                        tid,
                        "Tidak ada balasan dari ${account.label} dalam batas waktu. " +
                            "Mungkin sesi akun ini sudah keluar atau tampilan web Muse berubah."
                    )
                    return@launch
                }
                // 6) Simpan balasan sebagai pesan Muse ini.
                insertChatMessage(
                    ChatMessage(
                        threadId = tid,
                        accountId = account.id,
                        senderLabel = account.label,
                        content = reply,
                        kind = "AGENT"
                    )
                )
                lastReplyByThread[tid] = reply
                _status.value = ""
            } catch (e: Exception) {
                if (isActive) {
                    insertSystemMessage(tid, "Gagal mengirim: ${e.message}")
                }
            } finally {
                _directBusy.value = false
            }
        }
    }

    private suspend fun insertSystemMessage(threadId: Long, content: String) {
        insertChatMessage(
            ChatMessage(
                threadId = threadId,
                accountId = null,
                senderLabel = "Sistem",
                content = content,
                kind = "SYSTEM"
            )
        )
        _status.value = content
    }

    private fun sessionExpiredText(account: Account): String {
        return "Sesi akun ${account.label} sudah keluar atau belum masuk — " +
            "buka akun itu dari menu Akun dan masuk lagi ke Muse, lalu coba lagi."
    }

    // ------------------------------------------------------------------
    // Relay otomatis: obrolan bergilir antar 2 akun atau lebih di thread grup.
    // ------------------------------------------------------------------

    /** Mulai relay di thread grup: simpan topik sebagai pesan pengguna, lalu jalan. */
    fun startRelay(topic: String, picked: List<Account>) {
        val ops = webOps
        if (ops == null) {
            _status.value = "WebView belum siap. Coba lagi sebentar lagi."
            return
        }
        if (picked.size < 2) {
            _status.value = "Pilih minimal 2 akun yang masih masuk."
            return
        }
        if (topic.isBlank()) {
            _status.value = "Tulis topik / pesan pertama dulu."
            return
        }
        val tid = _threadId.value
        if (tid == null) {
            _status.value = "Buka dulu obrolan grup."
            return
        }
        relayJob?.cancel()
        _running.value = true
        _status.value = "Memulai…"
        relayJob = viewModelScope.launch {
            insertChatMessage(
                ChatMessage(
                    threadId = tid,
                    accountId = null,
                    senderLabel = "Anda",
                    content = topic.trim(),
                    kind = "USER"
                )
            )
            try {
                runRelay(tid, topic.trim(), picked, ops)
            } catch (e: Exception) {
                if (isActive) {
                    _status.value = "Relay berhenti: ${e.message}"
                }
            } finally {
                _running.value = false
            }
        }
    }

    fun stopRelay() {
        relayJob?.cancel()
        relayJob = null
        _running.value = false
        _status.value = "Relay dihentikan."
    }

    private suspend fun runRelay(
        threadId: Long,
        firstMessage: String,
        picked: List<Account>,
        ops: RelayWebOps
    ) {
        var currentText = firstMessage
        var previousReply = ""
        var turn = 0
        while (true) {
            val account = picked[turn % picked.size]
            _status.value = "Giliran: ${account.label}"
            // 0) Snapshot harus berisi cookie muse.ai. Kalau tidak ada,
            //    sesi akun ini sudah tidak tersimpan — jangan buang waktu
            //    memuat halaman landing, langsung beri tahu pengguna.
            if (!CookieHelper.looksLikeMuseSession(account.cookiesJson)) {
                failSessionExpired(threadId, account)
                return
            }
            // 1) Ganti sesi WebView ke akun ini dan pastikan cookie-nya
            //    benar-benar terpasang sebelum halaman dimuat.
            val restored = ops.restoreCookies(account.cookiesJson)
            if (!restored) {
                failSessionExpired(threadId, account)
                return
            }
            // 2) Muat Muse.
            ops.load(MuseDom.MUSE_HOME_URL)
            // 3) Tunggu kolom chat siap (Muse adalah SPA — onPageFinished
            //    menyala sebelum UI chat selesai di-render). Poll tiap
            //    2 detik, maks 60 detik. Kalau yang tampil halaman
            //    landing, berarti sesi akun ini sudah keluar.
            when (waitForChatReady(ops)) {
                ChatReadyResult.READY -> Unit
                ChatReadyResult.SESSION_EXPIRED -> {
                    failSessionExpired(threadId, account)
                    return
                }
                ChatReadyResult.TIMEOUT -> {
                    failRelay(
                        threadId, account,
                        "tidak menemukan kolom chat Muse dalam 60 detik. " +
                            "Tampilan web Muse mungkin berubah."
                    )
                    return
                }
            }
            // 4) Kirim pesan (balasan sebelumnya / topik).
            val sendJson = ops.eval(MuseDom.sendMessageJs(currentText))
            val sendOk = sendJson?.let { parseOk(it) } ?: false
            if (!sendOk) {
                val reason = sendJson?.let { parseError(it) }
                    ?: "tidak bisa menemukan kolom chat"
                failRelay(
                    threadId, account,
                    "tidak bisa mengirim pesan ke Muse ($reason). " +
                        "Tampilan web Muse mungkin berubah."
                )
                return
            }
            // 5) Tunggu balasan.
            _status.value = "Menunggu balasan ${account.label}…"
            val reply = waitForReply(ops, previousReply)
            if (reply == null) {
                failRelay(
                    threadId, account,
                    "tidak ada balasan dari Muse dalam batas waktu. " +
                        "Mungkin sesi akun ini sudah keluar atau tampilan web Muse berubah."
                )
                return
            }
            // 6) Simpan balasan sebagai pesan akun ini.
            insertChatMessage(
                ChatMessage(
                    threadId = threadId,
                    accountId = account.id,
                    senderLabel = account.label,
                    content = reply,
                    kind = "AGENT"
                )
            )
            previousReply = reply
            currentText = reply
            turn++
            delay(2000)
        }
    }

    /**
     * Tunggu kolom chat Muse siap setelah halaman dimuat. Poll tiap 2 detik,
     * maks 60 detik. Dipanggil di SETIAP pengiriman (chat langsung maupun
     * tiap giliran relay), karena tiap pengiriman memuat ulang halaman
     * dengan sesi akun yang sedang dipakai.
     */
    private suspend fun waitForChatReady(ops: RelayWebOps): ChatReadyResult {
        val deadline = System.currentTimeMillis() + 60_000L
        while (System.currentTimeMillis() < deadline) {
            val inputJson = ops.eval(MuseDom.findInputJs())
            if (inputJson != null && parseOk(inputJson)) return ChatReadyResult.READY
            val stateJson = ops.eval(MuseDom.detectPageStateJs())
            val state = stateJson?.let { parseState(it) } ?: "unknown"
            if (state == "landing") return ChatReadyResult.SESSION_EXPIRED
            delay(2000)
        }
        return ChatReadyResult.TIMEOUT
    }

    /** Poll DOM sampai ada balasan baru (maks ~120 detik). */
    private suspend fun waitForReply(ops: RelayWebOps, previousReply: String): String? {
        val deadline = System.currentTimeMillis() + 120_000L
        while (System.currentTimeMillis() < deadline) {
            val json = ops.eval(MuseDom.readLastReplyJs(previousReply))
            if (json != null) {
                try {
                    val obj = JSONObject(json)
                    if (obj.optBoolean("ok", false) &&
                        obj.optBoolean("isNew", false)
                    ) {
                        val text = obj.optString("text", "").trim()
                        if (text.isNotEmpty()) return text
                    }
                } catch (_: Exception) {
                }
            }
            delay(3000)
        }
        return null
    }

    private suspend fun failRelay(threadId: Long, account: Account, reason: String) {
        insertChatMessage(
            ChatMessage(
                threadId = threadId,
                accountId = null,
                senderLabel = "Sistem",
                content = "Relay berhenti: ${account.label} $reason",
                kind = "SYSTEM"
            )
        )
        _status.value = "Relay berhenti: ${account.label} $reason"
        _running.value = false
    }

    private suspend fun failSessionExpired(threadId: Long, account: Account) {
        val text = "Relay berhenti: ${sessionExpiredText(account)}"
        insertChatMessage(
            ChatMessage(
                threadId = threadId,
                accountId = null,
                senderLabel = "Sistem",
                content = text,
                kind = "SYSTEM"
            )
        )
        _status.value = text
        _running.value = false
    }

    private fun parseOk(json: String): Boolean {
        return try {
            JSONObject(json).optBoolean("ok", false)
        } catch (_: Exception) {
            false
        }
    }

    private fun parseError(json: String): String {
        return try {
            JSONObject(json).optString("error", "unknown")
        } catch (_: Exception) {
            "unknown"
        }
    }

    private fun parseState(json: String): String {
        return try {
            JSONObject(json).optString("state", "unknown")
        } catch (_: Exception) {
            "unknown"
        }
    }
}
