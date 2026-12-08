package dev.bluscope.diagnostics.ui

import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.bluscope.diagnostics.ui.screens.PeerDetailScreen
import dev.bluscope.diagnostics.ui.screens.ScanScreen
import dev.bluscope.diagnostics.ui.screens.SettingsScreen

object Routes {
    const val SCAN = "scan"
    const val SETTINGS = "settings"
    const val PEER = "peer/{peerId}"

    fun peer(peerId: Long): String = "peer/$peerId"
}

@Composable
fun BluScopeNavHost() {
    val navController = rememberNavController()

    NavHost(navController = navController, startDestination = Routes.SCAN) {
        composable(Routes.SCAN) {
            ScanScreen(
                onOpenPeer = { peerId -> navController.navigate(Routes.peer(peerId)) },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) },
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(onBack = { navController.popBackStack() })
        }
        composable(
            route = Routes.PEER,
            arguments = listOf(navArgument("peerId") { type = NavType.LongType }),
        ) {
            PeerDetailScreen(onBack = { navController.popBackStack() })
        }
    }
}
