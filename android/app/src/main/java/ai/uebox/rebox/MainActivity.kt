package ai.uebox.rebox

import ai.uebox.rebox.ui.chat.ChatScreen
import ai.uebox.rebox.ui.chats.ChatListScreen
import ai.uebox.rebox.ui.pair.PairScreen
import ai.uebox.rebox.ui.pair.ScanScreen
import ai.uebox.rebox.ui.play.PlaytestLinks
import ai.uebox.rebox.ui.settings.SettingsScreen
import ai.uebox.rebox.ui.theme.Rb
import ai.uebox.rebox.ui.components.InstallWhenReady
import ai.uebox.rebox.ui.theme.ReboxTheme
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.flow.first

class MainActivity : ComponentActivity() {
    private var pendingChat by mutableStateOf<String?>(null)
    private var sharedLink by mutableStateOf<String?>(null)

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        readIntent(intent)
        setContent {
            ReboxTheme {
                PlaytestLinks {
                    Box(Modifier.fillMaxSize().background(Rb.colors.page)) {
                        InstallWhenReady()
                        AppNav(
                            pendingChat = pendingChat,
                            sharedLink = sharedLink,
                            consumeChat = { pendingChat = null },
                            consumeLink = { sharedLink = null },
                            askNotifications = ::askNotifications,
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(EXTRA_CHAT_ID)?.let { pendingChat = it }
        if (intent.action == Intent.ACTION_SEND) {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.let { sharedLink = it }
        }
        intent.data?.takeIf { it.scheme == "http" || it.scheme == "https" }?.let { sharedLink = it.toString() }
    }

    private fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    companion object {
        const val EXTRA_CHAT_ID = "chatId"
    }
}

private const val DURATION = 320

@Composable
private fun AppNav(
    pendingChat: String?,
    sharedLink: String?,
    consumeChat: () -> Unit,
    consumeLink: () -> Unit,
    askNotifications: () -> Unit,
) {
    val app = ReboxApp.instance
    val nav = rememberNavController()
    val hosts by app.store.hosts.collectAsStateWithLifecycle(null)
    val list = hosts ?: return
    var scanned by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (app.store.hosts.first().isNotEmpty()) askNotifications()
    }
    LaunchedEffect(pendingChat) {
        val chat = pendingChat ?: return@LaunchedEffect
        nav.navigate("chat/${Uri.encode(chat)}") { launchSingleTop = true }
        consumeChat()
    }
    LaunchedEffect(sharedLink) {
        if (sharedLink != null) nav.navigate("pair") { launchSingleTop = true }
    }

    NavHost(
        navController = nav,
        startDestination = if (list.isEmpty()) "pair" else "chats",
        enterTransition = { slideInHorizontally(tween(DURATION, easing = FastOutSlowInEasing)) { it / 4 } + fadeIn(tween(DURATION)) },
        exitTransition = { slideOutHorizontally(tween(DURATION, easing = FastOutSlowInEasing)) { -it / 8 } + fadeOut(tween(DURATION / 2)) },
        popEnterTransition = { slideInHorizontally(tween(DURATION, easing = FastOutSlowInEasing)) { -it / 8 } + fadeIn(tween(DURATION)) },
        popExitTransition = { slideOutHorizontally(tween(DURATION, easing = FastOutSlowInEasing)) { it / 4 } + fadeOut(tween(DURATION / 2)) },
    ) {
        composable("pair", enterTransition = { fadeIn(tween(DURATION)) }, exitTransition = { ExitTransition.None }) {
            PairScreen(
                incomingLink = scanned ?: sharedLink,
                canGoBack = nav.previousBackStackEntry != null,
                onBack = { nav.popBackStack() },
                onScan = {
                    scanned = null
                    nav.navigate("scan") { launchSingleTop = true }
                },
                onPaired = {
                    scanned = null
                    consumeLink()
                    askNotifications()
                    nav.navigate("chats") { popUpTo(0) }
                },
            )
        }
        composable("scan", enterTransition = { fadeIn(tween(DURATION)) }, exitTransition = { fadeOut(tween(DURATION / 2)) }) {
            ScanScreen(
                onBack = { nav.popBackStack() },
                onLink = { link ->
                    scanned = link
                    nav.popBackStack()
                },
            )
        }
        composable("chats", enterTransition = { EnterTransition.None }) {
            ChatListScreen(
                onOpenChat = { nav.navigate("chat/${Uri.encode(it)}") },
                onNewChat = { nav.navigate("new") },
                onSettings = { nav.navigate("settings") },
                onRepair = { nav.navigate("pair") },
            )
        }
        composable("chat/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) { entry ->
            val id = entry.arguments?.getString("id") ?: return@composable
            ChatScreen(chatId = id, onBack = { nav.popBackStack() }, onCreated = {})
        }
        composable("new") {
            ChatScreen(
                chatId = null,
                onBack = { nav.popBackStack() },
                onCreated = { id ->
                    nav.navigate("chat/${Uri.encode(id)}") { popUpTo("new") { inclusive = true } }
                },
            )
        }
        composable("settings") {
            SettingsScreen(onBack = { nav.popBackStack() }, onAddHost = { nav.navigate("pair") })
        }
    }

    // 主机全删光了就回配对页
    LaunchedEffect(list.isEmpty()) {
        if (list.isEmpty() && nav.currentDestination?.route != "pair") nav.navigate("pair") { popUpTo(0) }
    }
}
