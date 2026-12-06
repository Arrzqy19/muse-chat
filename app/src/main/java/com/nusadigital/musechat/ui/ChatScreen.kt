package com.nusadigital.musechat.ui

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.nusadigital.musechat.data.Account
import com.nusadigital.musechat.data.ChatMessage
import com.nusadigital.musechat.data.CookieHelper
import com.nusadigital.musechat.data.MuseDom
import com.nusadigital.musechat.ui.theme.ActiveGreen
import com.nusadigital.musechat.ui.theme.BackgroundDark
import com.nusadigital.musechat.ui.theme.DangerBg
import com.nusadigital.musechat.ui.theme.DangerRed
import com.nusadigital.musechat.ui.theme.GradientStart
import com.nusadigital.musechat.ui.theme.OnSurfaceMuted
import com.nusadigital.musechat.ui.theme.SurfaceDark
import com.nusadigital.musechat.ui.theme.SurfaceDark2
import com.nusadigital.musechat.viewmodel.ChatViewModel
import com.nusadigital.musechat.viewmodel.RelayWebOps
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

private fun formatTime(millis: Long): String {
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))
}

/**
 * Controller WebView untuk chat/relay: membungkus WebView asli dan menyediakan
 * operasi suspend (load, eval JS, ganti cookie) yang dipakai ViewModel.
 */
private class RelayWebController(val webView: WebView) : RelayWebOps {
    @Volatile
    private var pageFinished: (() -> Unit)? = null

    init {
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                pageFinished?.invoke()
                pageFinished = null
            }
        }
    }

    override suspend fun load(url: String) {
        // onPageFinished bisa tidak kunjung menyala (mis. redirect SPA);
        // batasi 30 detik lalu lanjut — pemanggil mem-poll DOM sendiri.
        withTimeoutOrNull(30_000) {
            suspendCancellableCoroutine<Unit> { cont ->
                pageFinished = {
                    if (cont.isActive) cont.resume(Unit)
                }
                webView.post { webView.loadUrl(url) }
            }
        }
    }

    override suspend fun eval(js: String): String? {
        return suspendCancellableCoroutine { cont ->
            webView.post {
                try {
                    webView.evaluateJavascript(js) { result ->
                        if (cont.isActive) {
                            cont.resume(MuseDom.decodeJsResult(result))
                        }
                    }
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
    }

    override suspend fun restoreCookies(snapshotJson: String): Boolean {
        suspendCancellableCoroutine<Unit> { cont ->
            CookieHelper.restore(snapshotJson) {
                if (cont.isActive) cont.resume(Unit)
            }
        }
        // Beri waktu cookie terpasang di WebView, lalu verifikasi bahwa
        // cookie muse.ai benar-benar ada sebelum halaman dimuat.
        delay(500)
        return CookieHelper.hasMuseCookieNow()
    }
}

/**
 * Layar chat ala WhatsApp.
 *
 * - Chat 1 lawan 1 (DIRECT): gelembung pesan, kolom input + tombol kirim bulat.
 *   Pesan dikirim ke sesi Muse akun itu lewat WebView tersembunyi.
 * - Chat grup (GROUP): gelembung yang sama, tapi bar bawah berisi topik
 *   + tombol "Mulai Obrolan" / "Berhenti" untuk relay otomatis antar Muse.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ChatScreen(
    threadId: Long,
    viewModel: ChatViewModel,
    onBack: () -> Unit
) {
    val accounts by viewModel.accounts.collectAsState()
    val threads by viewModel.threads.collectAsState()
    val running by viewModel.running.collectAsState()
    val status by viewModel.status.collectAsState()
    val messages by viewModel.threadMessages().collectAsState()
    val selectedDirectId by viewModel.selectedDirectAccountId.collectAsState()
    val directBusy by viewModel.directBusy.collectAsState()

    val thread = threads.firstOrNull { it.id == threadId }
    val isGroup = thread?.kind == "GROUP"
    val signedIn = accounts.filter { it.signedIn }
    val directAccount = if (!isGroup) {
        accounts.firstOrNull { it.id.toString() == (thread?.accountIdsCsv ?: "") }
    } else {
        null
    }

    var directText by remember { mutableStateOf("") }
    var topic by remember { mutableStateOf("") }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val listState = rememberLazyListState()

    // Buka thread ini: amati pesannya, tandai sudah dibaca.
    LaunchedEffect(threadId) {
        viewModel.observeThreadMessages(threadId)
        viewModel.markThreadOpen(threadId)
        if (!isGroup && directAccount != null) {
            viewModel.openDirectChat(directAccount)
        }
    }

    // Pasang WebView ops ke ViewModel begitu WebView siap.
    LaunchedEffect(webViewRef) {
        val wv = webViewRef ?: return@LaunchedEffect
        viewModel.webOps = RelayWebController(wv)
    }

    // Berhenti relay saat keluar layar, dan lepas tanda "sedang dibuka".
    DisposableEffect(threadId) {
        onDispose {
            viewModel.stopRelay()
            viewModel.markThreadOpen(null)
        }
    }

    // Auto-scroll ke pesan terbaru.
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BackgroundDark)
    ) {
        // Bar atas chat: kembali, avatar, nama, status.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF1E1E28))
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Text(text = "‹", fontSize = 30.sp, color = Color.White)
            }
            val avatarColor = if (isGroup) {
                GradientStart
            } else {
                directAccount?.let { Color(it.color) } ?: GradientStart
            }
            val avatarText = if (isGroup) {
                (thread?.title ?: "?").split("+")
                    .mapNotNull { it.trim().firstOrNull()?.uppercase() }
                    .take(2).joinToString("")
            } else {
                (thread?.title ?: "?").firstOrNull()?.uppercase() ?: "?"
            }
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(avatarColor),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = avatarText,
                    fontSize = if (isGroup) 15.sp else 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = thread?.title ?: "Chat",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Text(
                    text = if (isGroup) {
                        if (running) "Relay berjalan…" else "Obrolan otomatis antar Muse"
                    } else {
                        directAccount?.email ?: ""
                    },
                    fontSize = 12.sp,
                    color = if (isGroup && running) ActiveGreen else OnSurfaceMuted
                )
            }
        }

        // WebView tersembunyi untuk mesin chat/relay (tetap harus terpasang
        // supaya evaluateJavascript jalan; tinggi 1dp agar tidak terlihat).
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.setSupportMultipleWindows(false)
                    settings.userAgentString =
                        "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 " +
                            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webChromeClient = WebChromeClient()
                    webViewRef = this
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
        )

        if (status.isNotBlank()) {
            Text(
                text = status,
                fontSize = 13.sp,
                color = if (status.startsWith("Relay berhenti") ||
                    status.contains("tidak bisa") ||
                    status.contains("Tidak menemukan") ||
                    status.contains("Tidak ada balasan") ||
                    status.contains("sudah keluar")
                ) DangerRed else ActiveGreen,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }

        // Log percakapan ala WhatsApp.
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (messages.isEmpty()) {
                item {
                    Text(
                        text = if (isGroup) {
                            "Tulis topik di bawah, lalu ketuk \"Mulai Obrolan\" — " +
                                "Sofia dan Cosmo akan saling membalas otomatis."
                        } else {
                            "Tulis tugas di bawah dan kirim ke ${thread?.title ?: "Muse"}."
                        },
                        fontSize = 13.sp,
                        color = OnSurfaceMuted,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    ChatMessageRow(msg, accounts)
                }
            }
        }

        // Bar bawah.
        if (isGroup) {
            // Grup: topik + Mulai/Berhenti relay.
            OutlinedTextField(
                value = topic,
                onValueChange = { topic = it },
                label = { Text("Topik / pesan pertama") },
                placeholder = { Text("Contoh: Buatkan video Short hujan untuk Nusa Digital…") },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                singleLine = false,
                maxLines = 3
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = {
                        val picked = signedIn.filter {
                            (thread?.accountIdsCsv ?: "").split(",").contains(it.id.toString())
                        }
                        viewModel.startRelay(topic, picked)
                    },
                    enabled = !running,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GradientStart,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Mulai Obrolan", fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { viewModel.stopRelay() },
                    enabled = running,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = DangerBg,
                        contentColor = DangerRed
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Berhenti")
                }
            }
        } else {
            // Chat langsung: input + tombol kirim bulat ala WA.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = directText,
                    onValueChange = { directText = it },
                    placeholder = { Text("Tulis pesan…") },
                    modifier = Modifier.weight(1f),
                    singleLine = false,
                    maxLines = 4,
                    shape = RoundedCornerShape(24.dp)
                )
                Button(
                    onClick = {
                        val text = directText
                        directText = ""
                        viewModel.sendDirectMessage(text)
                    },
                    enabled = directAccount != null && !directBusy && directText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GradientStart,
                        contentColor = Color.White,
                        disabledContainerColor = SurfaceDark2,
                        disabledContentColor = OnSurfaceMuted
                    ),
                    shape = CircleShape,
                    modifier = Modifier.size(48.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)
                ) {
                    Text(text = "➤", fontSize = 20.sp)
                }
            }
        }

        Text(
            text = "Pesan dikirim lewat WebView sesi Muse akun itu. Kalau tampilan " +
                "web Muse berubah, pengiriman bisa gagal — aplikasi akan memberi " +
                "tahu akun mana yang gagal dan kenapa.",
            fontSize = 11.sp,
            color = OnSurfaceMuted,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
    }
}

/** Satu gelembung pesan ala WhatsApp. */
@Composable
private fun ChatMessageRow(msg: ChatMessage, accounts: List<Account>) {
    val isUser = msg.kind == "USER"
    val isSystem = msg.kind == "SYSTEM"
    if (isSystem) {
        // Pesan sistem: kecil, di tengah.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = msg.content,
                fontSize = 12.sp,
                color = DangerRed,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(DangerBg)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            )
        }
        return
    }
    val account = accounts.firstOrNull { it.id == msg.accountId }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        if (!isUser) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        if (account != null) Color(account.color) else GradientStart
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = msg.senderLabel.firstOrNull()?.uppercase() ?: "?",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
        }
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .clip(
                    RoundedCornerShape(
                        topStart = 14.dp,
                        topEnd = 14.dp,
                        bottomStart = if (isUser) 14.dp else 4.dp,
                        bottomEnd = if (isUser) 4.dp else 14.dp
                    )
                )
                .background(if (isUser) GradientStart else SurfaceDark)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            if (!isUser) {
                Text(
                    text = msg.senderLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = GradientStart
                )
                Spacer(modifier = Modifier.height(2.dp))
            }
            Text(
                text = msg.content,
                fontSize = 14.sp,
                color = Color.White
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = formatTime(msg.timestamp),
                fontSize = 10.sp,
                color = if (isUser) Color(0xFFE0D4FF) else OnSurfaceMuted,
                modifier = Modifier.align(Alignment.End)
            )
        }
    }
}
