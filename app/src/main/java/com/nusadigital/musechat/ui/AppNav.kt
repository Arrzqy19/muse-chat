package com.nusadigital.musechat.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.nusadigital.musechat.viewmodel.AccountsViewModel
import com.nusadigital.musechat.viewmodel.ChatViewModel

object Routes {
    const val CHAT_LIST = "chat_list"
    const val CHAT = "chat/{threadId}"
    const val LOGIN = "login"
    const val ACCOUNTS = "accounts"
    const val OPEN = "open/{accountId}"

    fun chat(threadId: Long) = "chat/$threadId"
    fun open(accountId: Long) = "open/$accountId"
}

@Composable
fun AppNav() {
    val navController = rememberNavController()
    val chatVm: ChatViewModel = viewModel()
    val accountsVm: AccountsViewModel = viewModel()

    NavHost(navController = navController, startDestination = Routes.CHAT_LIST) {
        composable(Routes.CHAT_LIST) {
            ChatListScreen(
                chatViewModel = chatVm,
                accountsViewModel = accountsVm,
                onAddAccount = { navController.navigate(Routes.LOGIN) },
                onOpenAccounts = { navController.navigate(Routes.ACCOUNTS) },
                onOpenChat = { threadId -> navController.navigate(Routes.chat(threadId)) }
            )
        }
        composable(
            route = Routes.CHAT,
            arguments = listOf(navArgument("threadId") { type = NavType.LongType })
        ) { backStackEntry ->
            val threadId = backStackEntry.arguments?.getLong("threadId") ?: 0L
            ChatScreen(
                threadId = threadId,
                viewModel = chatVm,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Routes.LOGIN) {
            LoginScreen(
                onBack = { navController.popBackStack() },
                onSaved = { navController.popBackStack() }
            )
        }
        composable(Routes.ACCOUNTS) {
            AccountsScreen(
                viewModel = accountsVm,
                onAddAccount = { navController.navigate(Routes.LOGIN) },
                onOpenAccount = { id -> navController.navigate(Routes.open(id)) },
                onBack = { navController.popBackStack() }
            )
        }
        composable(
            route = Routes.OPEN,
            arguments = listOf(navArgument("accountId") { type = NavType.LongType })
        ) { backStackEntry ->
            val id = backStackEntry.arguments?.getLong("accountId") ?: 0L
            OpenAccountScreen(
                accountId = id,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
