package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.model.NodeStatus
import com.example.ui.components.AnimatedGridBackground
import com.example.ui.screens.NodesScreen
import com.example.ui.screens.ScannerScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.GoldBorder
import com.example.ui.theme.GoldBright
import com.example.ui.theme.GoldTint
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.SurfaceHeader
import com.example.ui.theme.TextMuted
import kotlinx.serialization.Serializable

@Serializable
sealed interface AppRoute {
    @Serializable
    data object Scanner : AppRoute

    @Serializable
    data object Nodes : AppRoute

    @Serializable
    data object Settings : AppRoute
}

private data class NavItem(
    val route: AppRoute,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String,
    val index: Int
)

@Composable
fun MainScreen(viewModel: ScannerViewModel = viewModel()) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentDest = backStack?.destination?.route
    val snackbarHostState = remember { SnackbarHostState() }

    val settingsScrollState = rememberScrollState()

    LaunchedEffect(uiState.toastMessage) {
        val msg = uiState.toastMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearToast()
        }
    }

    val navItems = remember {
        listOf(
            NavItem(AppRoute.Scanner, R.string.tab_scanner, Icons.Filled.Radar, Icons.Outlined.Radar, "nav_scanner", 0),
            NavItem(AppRoute.Nodes, R.string.tab_nodes, Icons.Filled.Analytics, Icons.Outlined.Analytics, "nav_nodes", 1),
            NavItem(AppRoute.Settings, R.string.tab_settings, Icons.Filled.Tune, Icons.Outlined.Tune, "nav_settings", 2)
        )
    }

    val liveNodeCount = remember(uiState.allNodes) {
        val verified = uiState.allNodes.count { it.status == NodeStatus.VERIFIED }
        if (verified > 0) verified
        else uiState.allNodes.count { it.status == NodeStatus.ALIVE }
    }

    var selectedIndex by remember { mutableIntStateOf(0) }

    fun indexForRoute(route: String?): Int = when {
        route?.contains("Nodes") == true -> 1
        route?.contains("Settings") == true -> 2
        else -> 0
    }

    LaunchedEffect(currentDest) {
        selectedIndex = indexForRoute(currentDest)
    }

    fun isSelected(item: NavItem): Boolean = selectedIndex == item.index

    fun navigateTo(route: AppRoute, index: Int) {
        selectedIndex = index
        navController.navigate(route) {
            popUpTo(AppRoute.Scanner) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AnimatedGridBackground()
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 840.dp
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(
                            containerColor = SurfaceHeader.copy(alpha = 0.9f),
                            contentColor = GoldAccent
                        ) {
                            navItems.forEach { item ->
                                val selected = isSelected(item)
                                val baseLabel = stringResource(item.labelRes)
                                val badgeCount = if (liveNodeCount > 0) liveNodeCount else uiState.allNodes.size
                                val label = if (item.route == AppRoute.Nodes && badgeCount > 0) {
                                    "$baseLabel ($badgeCount)"
                                } else {
                                    baseLabel
                                }
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTo(item.route, item.index) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = label
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = label,
                                            fontFamily = JetBrainsMonoFamily,
                                            fontSize = 10.sp
                                        )
                                    },
                                    colors = NavigationRailItemDefaults.colors(
                                        selectedIconColor = GoldAccent,
                                        selectedTextColor = GoldAccent,
                                        indicatorColor = GoldTint,
                                        unselectedIconColor = TextMuted,
                                        unselectedTextColor = TextMuted
                                    ),
                                    modifier = Modifier.padding(vertical = 4.dp).testTag(item.tag)
                                )
                            }
                        }
                    }

                    Column(modifier = Modifier.fillMaxSize()) {
                        if (!useRail) {
                            val badgeCount = if (liveNodeCount > 0) liveNodeCount else uiState.allNodes.size
                            TopSegmentedNavBar(
                                navItems = navItems,
                                nodeCount = badgeCount,
                                isSelected = ::isSelected,
                                onSelect = ::navigateTo
                            )
                        }

                        NavHost(
                            navController = navController,
                            startDestination = AppRoute.Scanner,
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        ) {
                            composable<AppRoute.Scanner> {
                                ScannerScreen(
                                    uiState = uiState,
                                    onRawInputChange = viewModel::updateRawInput,
                                    onAttachFile = viewModel::appendFileContent,
                                    onRemarkChange = viewModel::updateRemark,
                                    onMaxOutputChange = viewModel::updateMaxOutput,
                                    onSelectMaxOutputPreset = viewModel::selectMaxOutputPreset,
                                    onToggleProtocol = viewModel::toggleProtocol,
                                    onToggleTransport = viewModel::toggleTransport,
                                    onToggleAutoRunHybrid = viewModel::toggleAutoRunHybrid,
                                    onToggleExportFormat = viewModel::toggleExportFormat,
                                    onStartExtraction = viewModel::startExtraction,
                                    onStartHybridScan = viewModel::startHybridScan,
                                    onResumeScan = viewModel::resumeInterruptedScan,
                                    onCancelOperation = viewModel::cancelOperation,
                                    onResetSession = viewModel::resetSession,
                                    onClearTerminal = viewModel::clearTerminal,
                                    onRefreshPreflight = viewModel::refreshPreflight,
                                    onSetResultMode = viewModel::setResultMode,
                                    onExportContent = viewModel::getExportContent,
                                    onNotify = viewModel::notifyToast,
                                    onLog = viewModel::appendLog
                                )
                            }
                            composable<AppRoute.Nodes> {
                                NodesScreen(
                                    uiState = uiState,
                                    onFilterQueryChange = viewModel::updateNodeFilter,
                                    onSortModeChange = viewModel::setNodeSortMode,
                                    onStatusFilterChange = viewModel::setNodeStatusFilter,
                                    onNotify = viewModel::notifyToast
                                )
                            }
                            composable<AppRoute.Settings> {
                                SettingsScreen(
                                    config = uiState.scanConfig,
                                    autoRunHybrid = uiState.autoRunHybrid,
                                    xrayReady = uiState.xrayReady,
                                    xrayVersion = uiState.xrayVersion,
                                    xrayMajorVersion = uiState.xrayMajorVersion,
                                    onUpdateConfig = viewModel::updateScanConfig,
                                    onToggleAutoRunHybrid = viewModel::toggleAutoRunHybrid,
                                    onResetDefaults = viewModel::resetConfigDefaults,
                                    onFullReset = viewModel::fullFactoryReset,
                                    scrollState = settingsScrollState
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopSegmentedNavBar(
    navItems: List<NavItem>,
    nodeCount: Int,
    isSelected: (NavItem) -> Boolean,
    onSelect: (AppRoute, Int) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xCC0D0F14),
            border = BorderStroke(1.dp, SubtleBorder),
            modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                navItems.forEach { item ->
                    val selected = isSelected(item)
                    val baseLabel = stringResource(item.labelRes)
                    val label = if (item.route == AppRoute.Nodes && nodeCount > 0) {
                        "$baseLabel ($nodeCount)"
                    } else {
                        baseLabel
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .heightIn(min = 38.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) GoldTint else Color.Transparent)
                            .then(
                                if (selected) {
                                    Modifier.border(1.dp, GoldBorder, RoundedCornerShape(10.dp))
                                } else {
                                    Modifier
                                }
                            )
                            .clickable { onSelect(item.route, item.index) }
                            .padding(horizontal = 8.dp, vertical = 7.dp)
                            .testTag(item.tag),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                            contentDescription = null,
                            tint = if (selected) GoldBright else TextMuted,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = " $label",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
                            fontSize = 11.sp,
                            color = if (selected) GoldBright else TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
