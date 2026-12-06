package com.nusadigital.musechat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nusadigital.musechat.data.Account
import com.nusadigital.musechat.data.ChatThread
import com.nusadigital.musechat.ui.theme.ActiveGreen
import com.nusadigital.musechat.ui.theme.BackgroundDark
import com.nusadigital.musechat.ui.theme.GradientEnd
import com.nusadigital.musechat.ui.theme.GradientStart
import com.nusadigital.musechat.ui.theme.OnSurfaceMuted
import com.nusadigital.musechat.ui.theme.SurfaceDark
import com.nusadigital.musechat.viewmodel.AccountsViewModel
import com.nusadigital.musechat.viewmodel.ChatViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Jam ala WhatsApp: HH:mm kalau hari ini, "Kemarin" kalau kemarin, dd/MM kalau lebih lama. */
internal fun formatChatTime(millis: Long): String {
    if (millis <= 0L) return ""
    val now = Calendar.getInstance()
    val date = Calendar.getInstance().apply { timeInMillis = millis }
    val sameDay = now.get(Calendar.YEAR) == date.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == date.get(Calendar.DAY_OF_YEAR)
    if (sameDay) {
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))
    }
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    val isYesterday = yesterday.get(Calendar.YEAR) == date.get(Calendar.YEAR) &&
        yesterday.get(Calendar.DAY_OF_YEAR) == date.get(Calendar.DAY_OF_YEAR)
    if (isYesterday) return "Kemarin"
    return SimpleDateFormat("dd/MM", Locale.getDefault()).format(Date(millis))
}

/**
 * Layar utama ala WhatsApp: daftar chat.
 *
 * Baris chat: avatar (huruf awal), nama, pratinjau pesan terakhir, jam,
 * dan badge jumlah pesan belum dibaca. Ada satu baris per akun Muse
 * (chat 1 lawan 1) dan satu baris grup "Sofia + Cosmo" (relay otomatis)
 * kalau minimal 2 akun masuk.
 */
@Composable
fun ChatListScreen(
    chatViewModel: ChatViewModel,
    accountsViewModel: AccountsViewModel,
    onAddAccount: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenChat: (Long) -> Unit
) {
    val threads by chatViewModel.threads.collectAsState()
    val accounts by accountsViewModel.accounts.collectAsState()
    val refreshing by accountsViewModel.refreshing.collectAsState()
    val message by accountsViewModel.message.collectAsState()

    val signedIn = accounts.filter { it.signedIn }
    val signedInCount = signedIn.size

    // Pastikan thread chat ada untuk tiap akun + thread grup.
    LaunchedEffect(signedInCount) {
        chatViewModel.ensureThreads()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(BackgroundDark)
    ) {
        // Bar atas ala WhatsApp: nama aplikasi + aksi.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF1E1E28))
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Muse Chat",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.weight(1f)
            )
            if (refreshing) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    color = Color.White,
                    strokeWidth = 2.dp
                )
            } else {
                IconButton(onClick = { accountsViewModel.refreshAll() }) {
                    Text(text = "↻", fontSize = 24.sp, color = Color.White)
                }
            }
            IconButton(onClick = onOpenAccounts) {
                Text(text = "☰", fontSize = 22.sp, color = Color.White)
            }
            IconButton(onClick = onAddAccount) {
                Text(text = "+", fontSize = 28.sp, color = Color.White)
            }
        }

        if (message != null) {
            Text(
                text = message ?: "",
                fontSize = 13.sp,
                color = OnSurfaceMuted,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }

        if (accounts.isEmpty()) {
            // Belum ada akun sama sekali.
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Spacer(modifier = Modifier.height(48.dp))
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(
                            androidx.compose.ui.graphics.Brush.linearGradient(
                                colors = listOf(GradientStart, GradientEnd)
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "M",
                        fontSize = 48.sp,
                        fontWeight = FontWeight.Black,
                        color = Color.White
                    )
                }
                Spacer(modifier = Modifier.height(20.dp))
                Text(
                    text = "Selamat datang di Muse Chat",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Ketuk + di atas, lalu masuk dengan Google ke Muse. " +
                        "Satu akun Muse = satu chat. Kalau ada 2 akun, muncul " +
                        "juga chat grup supaya Sofia dan Cosmo bisa mengobrol otomatis.",
                    fontSize = 14.sp,
                    color = OnSurfaceMuted
                )
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(threads, key = { it.id }) { thread ->
                    ChatRow(
                        thread = thread,
                        accounts = accounts,
                        onClick = { onOpenChat(thread.id) }
                    )
                }
                item {
                    Text(
                        text = if (signedInCount < 2) {
                            "Tambah satu akun Muse lagi untuk membuka chat grup " +
                                "(Sofia + Cosmo mengobrol otomatis)."
                        } else {
                            "$signedInCount akun aktif • Ketuk ☰ untuk mengelola akun"
                        },
                        fontSize = 12.sp,
                        color = OnSurfaceMuted,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
    }
}

/** Satu baris chat ala WhatsApp. */
@Composable
private fun ChatRow(
    thread: ChatThread,
    accounts: List<Account>,
    onClick: () -> Unit
) {
    val isGroup = thread.kind == "GROUP"
    val account = if (!isGroup) {
        accounts.firstOrNull { it.id.toString() == thread.accountIdsCsv }
    } else {
        null
    }
    val avatarColor = if (isGroup) GradientStart else account?.let { Color(it.color) } ?: GradientStart
    val avatarText = if (isGroup) {
        // Grup: huruf awal tiap peserta, mis. "SC".
        thread.title.split("+").mapNotNull { it.trim().firstOrNull()?.uppercase() }
            .take(2).joinToString("")
    } else {
        thread.title.firstOrNull()?.uppercase() ?: "?"
    }
    val preview = thread.lastMessage.ifBlank {
        if (isGroup) "Ketuk untuk memulai obrolan otomatis" else "Ketuk untuk mengobrol"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(avatarColor),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = avatarText,
                fontSize = if (isGroup) 18.sp else 24.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = thread.title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = formatChatTime(thread.lastMessageAt),
                    fontSize = 12.sp,
                    color = if (thread.unreadCount > 0) ActiveGreen else OnSurfaceMuted
                )
            }
            Spacer(modifier = Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = preview,
                    fontSize = 14.sp,
                    color = OnSurfaceMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (thread.unreadCount > 0) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(ActiveGreen)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (thread.unreadCount > 99) "99+" else thread.unreadCount.toString(),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
    // Garis pemisah halus.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 82.dp)
            .height(1.dp)
            .background(SurfaceDark)
    )
}
