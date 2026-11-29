package app.x360pocket.presentation.navigation

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.navArgument
import app.x360pocket.R
import app.x360pocket.presentation.screens.ContentManagerScreen
import app.x360pocket.presentation.screens.ContentViewModel
import app.x360pocket.presentation.screens.ConverterScreen
import app.x360pocket.presentation.screens.GameDetailScreen
import app.x360pocket.presentation.screens.FilesScreen
import app.x360pocket.presentation.screens.FtpScreen
import app.x360pocket.presentation.screens.StorageScreen
import app.x360pocket.presentation.screens.ToolsScreen
import app.x360pocket.presentation.screens.TransferViewModel
import app.x360pocket.presentation.screens.HistoryScreen
import app.x360pocket.presentation.screens.HomeScreen

enum class Destination(val route: String, val label: String, @DrawableRes val icon: Int) {
    Home("inicio", "Início", R.drawable.nav_home),
    Converter("conversor", "Conversor", R.drawable.nav_swap_horiz),
    Ftp("ftp", "FTP", R.drawable.nav_cloud),
    Files("arquivos", "Arquivos", R.drawable.nav_folder),
    History("historico", "Histórico", R.drawable.nav_history),
}

private fun NavHostController.goTo(d: Destination) = navigate(d.route) {
    popUpTo(graph.findStartDestination().id) { saveState = true }
    launchSingleTop = true
    restoreState = true
}

@Composable
fun X360App() {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val current = entry?.destination?.route
    val contentVm: ContentViewModel = viewModel()
    val transferVm: TransferViewModel = viewModel()
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    fun selectedRoute(d: Destination): Boolean =
        current == d.route || (d == Destination.Files && current != null &&
            (current.startsWith("conteudo") || current in listOf("armazenamento", "ferramentas")))

    Scaffold(
        bottomBar = {
            if (!wide) NavigationBar {
                Destination.entries.forEach { d ->
                    NavigationBarItem(
                        selected = selectedRoute(d),
                        onClick = { nav.goTo(d) },
                        icon = { Icon(painterResource(d.icon), contentDescription = d.label) },
                        label = { Text(d.label) },
                    )
                }
            }
        },
    ) { padding ->
        Row(Modifier.padding(padding)) {
            if (wide) NavigationRail(Modifier.fillMaxHeight()) {
                Destination.entries.forEach { d ->
                    NavigationRailItem(selected = selectedRoute(d), onClick = { nav.goTo(d) },
                        icon = { Icon(painterResource(d.icon), contentDescription = null) },
                        label = { Text(d.label) })
                }
            }
            NavHost(nav, startDestination = Destination.Home.route, modifier = Modifier.weight(1f)) {
                composable(Destination.Home.route) { HomeScreen(onOpen = { nav.goTo(it) }) }
                composable(Destination.Converter.route) { ConverterScreen() }
                composable(Destination.Ftp.route) { FtpScreen(transferVm) }
                composable(Destination.Files.route) {
                    FilesScreen(
                        onOpenContentManager = { nav.navigate("conteudo") },
                        onOpenStorage = { nav.navigate("armazenamento") },
                        onOpenTools = { nav.navigate("ferramentas") },
                    )
                }
                composable("ferramentas") { ToolsScreen(onBack = { nav.popBackStack() }) }
                composable("armazenamento") { StorageScreen(transferVm, onBack = { nav.popBackStack() }) }
                composable("conteudo") {
                    ContentManagerScreen(contentVm, onOpenGame = { nav.navigate("conteudo/$it") })
                }
                composable("conteudo/{titleId}", arguments = listOf(navArgument("titleId") { type = NavType.StringType })) { e ->
                    GameDetailScreen(contentVm, e.arguments?.getString("titleId") ?: "", onBack = { nav.popBackStack() })
                }
                composable(Destination.History.route) { HistoryScreen(transferVm) }
            }
        }
    }
}
