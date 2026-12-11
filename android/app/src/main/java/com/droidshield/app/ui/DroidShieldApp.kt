package com.droidshield.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.droidshield.app.DroidShieldViewModel
import com.droidshield.app.ui.components.StatusBadge
import com.droidshield.app.ui.screens.DeviceScreen
import com.droidshield.app.ui.screens.HomeScreen
import com.droidshield.app.ui.screens.IncidentsScreen
import com.droidshield.app.ui.screens.LocationScreen
import com.droidshield.app.ui.screens.SettingsScreen
import com.droidshield.app.ui.theme.SocAmber
import com.droidshield.app.ui.theme.SocCyan
import com.droidshield.app.ui.theme.SocEmerald

enum class SocDestination(val route: String, val label: String, val icon: ImageVector) {
    HOME("home", "Home", Icons.Default.Home),
    DEVICE("device", "Device", Icons.Default.PhoneAndroid),
    INCIDENTS("incidents", "Incidents", Icons.Default.Warning),
    LOCATION("location", "Location", Icons.Default.LocationOn),
    SETTINGS("settings", "Settings", Icons.Default.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DroidShieldApp(viewModel: DroidShieldViewModel) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: SocDestination.HOME.route

    val cloudConnected by viewModel.cloudConnected.collectAsStateWithLifecycle()
    val firebaseConfigured by viewModel.firebaseConfigured.collectAsStateWithLifecycle()

    LaunchedEffect(currentRoute) {
        viewModel.refreshCompatibility()
    }

    Scaffold(
        contentWindowInsets = WindowInsets.safeDrawing,
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = null,
                                tint = SocCyan,
                                modifier = Modifier.size(20.dp),
                            )
                            Text("DroidShield", style = MaterialTheme.typography.titleLarge)
                        }
                    },
                    actions = {
                        val (connLabel, connTone) = when {
                            cloudConnected -> "CLOUD" to SocEmerald
                            firebaseConfigured -> "AUTH" to SocAmber
                            else -> "LOCAL" to SocCyan
                        }
                        StatusBadge(
                            label = connLabel,
                            tone = connTone,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
            }
        },
        bottomBar = {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp,
                ) {
                    SocDestination.entries.forEach { dest ->
                        val selected = currentRoute == dest.route
                        NavigationBarItem(
                            selected = selected,
                            onClick = {
                                if (!selected) {
                                    navController.navigate(dest.route) {
                                        popUpTo(SocDestination.HOME.route) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                }
                            },
                            icon = { Icon(dest.icon, contentDescription = dest.label, modifier = Modifier.size(20.dp)) },
                            label = { Text(dest.label, style = MaterialTheme.typography.labelSmall, maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = SocCyan,
                                selectedTextColor = SocCyan,
                                indicatorColor = SocCyan.copy(alpha = 0.14f),
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            NavHost(
                navController = navController,
                startDestination = SocDestination.HOME.route,
            ) {
                composable(SocDestination.HOME.route) {
                    HomeScreen(
                        viewModel = viewModel,
                        onNavigateToDevice = {
                            navController.navigate(SocDestination.DEVICE.route) {
                                popUpTo(SocDestination.HOME.route) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        onNavigateToLocation = {
                            navController.navigate(SocDestination.LOCATION.route) {
                                popUpTo(SocDestination.HOME.route) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                    )
                }
                composable(SocDestination.DEVICE.route) { DeviceScreen(viewModel) }
                composable(SocDestination.INCIDENTS.route) { IncidentsScreen(viewModel) }
                composable(SocDestination.LOCATION.route) { LocationScreen(viewModel) }
                composable(SocDestination.SETTINGS.route) { SettingsScreen(viewModel) }
            }
        }
    }
}
