package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.PlayCircleFilled
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.BottomNavTab
import com.example.ui.ExtensionsScreen
import com.example.ui.RunnerScreen
import com.example.ui.VaultScreen
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.MetaAutoProTheme
import com.example.ui.theme.NeonOrange
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.SpaceBg
import com.example.ui.theme.SpaceCardBorder
import com.example.ui.theme.SpaceSurface
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.viewmodel.QuadRunnerViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val darkScrim = SpaceBg.toArgb()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(darkScrim),
            navigationBarStyle = SystemBarStyle.dark(darkScrim)
        )
        setContent {
            MetaAutoProTheme {
                MetaAutoProRoot()
            }
        }
    }
}

@Composable
fun MetaAutoProRoot(
    viewModel: QuadRunnerViewModel = viewModel()
) {
    val tabStates by viewModel.tabStates.collectAsStateWithLifecycle()
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val zoomedTab by viewModel.zoomedTab.collectAsStateWithLifecycle()
    val isPanelExpanded by viewModel.isPanelExpanded.collectAsStateWithLifecycle()
    val activeNavTab by viewModel.activeNavTab.collectAsStateWithLifecycle()
    val password by viewModel.password.collectAsStateWithLifecycle()
    val country by viewModel.country.collectAsStateWithLifecycle()
    val proxyConfig by viewModel.proxyConfig.collectAsStateWithLifecycle()
    val extensions by viewModel.extensions.collectAsStateWithLifecycle()
    val savedAccounts by viewModel.savedAccounts.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.dismissBanner()
        }
    }

    val openExtensionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importExtension(uri)
        }
    }

    val exportXlsxLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        )
    ) { uri ->
        if (uri != null) {
            viewModel.exportVaultToUri(uri)
        }
    }

    BackHandler(enabled = activeNavTab != BottomNavTab.RUNNER || zoomedTab != null) {
        when {
            activeNavTab != BottomNavTab.RUNNER -> viewModel.setNavTab(BottomNavTab.RUNNER)
            zoomedTab != null -> viewModel.show4xGrid()
        }
    }

    val enabledExtCount = extensions.count { it.enabled }

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(SpaceBg),
        containerColor = SpaceBg,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = 78.dp)
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
        ) {
            // Keep RunnerScreen (and its 4 WebViews) always mounted so background automation continues seamlessly
            RunnerScreen(
                tabStates = tabStates,
                selectedTab = selectedTab,
                zoomedTab = zoomedTab,
                isPanelExpanded = isPanelExpanded,
                password = password,
                country = country,
                proxyConfig = proxyConfig,
                enabledExtensionsCount = enabledExtCount,
                savedAccountsCount = savedAccounts.size,
                logs = logs,
                webViewProvider = { slot -> viewModel.getController(slot).pageWebView },
                onSelectTab = viewModel::selectTab,
                onTogglePanelExpanded = viewModel::togglePanelExpanded,
                onToggleZoomTab = viewModel::toggleZoomTab,
                onShow4xGrid = viewModel::show4xGrid,
                onPasswordChange = viewModel::updatePassword,
                onCountrySelect = viewModel::selectCountry,
                onStartOrStopTab = viewModel::startOrStopTab,
                onStartOrStopAll = viewModel::startAllOrStopAll,
                onWipeTab = viewModel::wipeTab,
                onSaveProxy = viewModel::saveProxyConfig,
                onClearLogs = viewModel::clearLogs,
                onOpenExtensionsTab = { viewModel.setNavTab(BottomNavTab.EXTENSIONS) },
                onOpenVaultTab = { viewModel.setNavTab(BottomNavTab.VAULT) },
                modifier = Modifier.zIndex(if (activeNavTab == BottomNavTab.RUNNER) 2f else 0f),
                isScreenVisible = activeNavTab == BottomNavTab.RUNNER
            )

            if (activeNavTab == BottomNavTab.EXTENSIONS) {
                ExtensionsScreen(
                    extensions = extensions,
                    extensionManager = viewModel.extensionManager,
                    onAddExtensionClick = {
                        openExtensionLauncher.launch(
                            arrayOf(
                                "application/zip",
                                "application/x-zip-compressed",
                                "application/x-chrome-extension",
                                "application/octet-stream",
                                "*/*"
                            )
                        )
                    },
                    onToggleExtension = viewModel::toggleExtension,
                    onRemoveExtension = viewModel::removeExtension,
                    modifier = Modifier.zIndex(3f)
                )
            }

            if (activeNavTab == BottomNavTab.VAULT) {
                VaultScreen(
                    accounts = savedAccounts,
                    onDownloadXlsx = viewModel::exportVaultToDownloads,
                    onExportAsUri = { exportXlsxLauncher.launch("meta_vault.xlsx") },
                    onDeleteAccount = viewModel::deleteAccount,
                    onDeleteAll = viewModel::deleteAllAccounts,
                    onShowCopiedFeedback = { msg ->
                        // Lightweight confirmation via snackbar
                        viewModel.saveCopiedNotice(msg)
                    },
                    modifier = Modifier.zIndex(3f)
                )
            }

            // Floating Deep Space Bottom Navigation Bar
            FloatingDeepSpaceBottomBar(
                activeTab = activeNavTab,
                extensionsCount = enabledExtCount,
                vaultCount = savedAccounts.size,
                onSelect = viewModel::setNavTab,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(5f)
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
fun FloatingDeepSpaceBottomBar(
    activeTab: BottomNavTab,
    extensionsCount: Int,
    vaultCount: Int,
    onSelect: (BottomNavTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = SpaceSurface.copy(alpha = 0.96f),
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.horizontalGradient(
                listOf(
                    NeonPurple.copy(alpha = 0.65f),
                    SpaceCardBorder,
                    NeonOrange.copy(alpha = 0.55f)
                )
            )
        ),
        shadowElevation = 12.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            BottomNavItem(
                label = "Runner",
                icon = Icons.Default.PlayCircleFilled,
                selected = activeTab == BottomNavTab.RUNNER,
                badgeCount = 0,
                onClick = { onSelect(BottomNavTab.RUNNER) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("nav_runner")
            )
            BottomNavItem(
                label = "Extensions",
                icon = Icons.Default.Extension,
                selected = activeTab == BottomNavTab.EXTENSIONS,
                badgeCount = extensionsCount,
                onClick = { onSelect(BottomNavTab.EXTENSIONS) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("nav_extensions")
            )
            BottomNavItem(
                label = "Vault",
                icon = Icons.Default.Inventory2,
                selected = activeTab == BottomNavTab.VAULT,
                badgeCount = vaultCount,
                onClick = { onSelect(BottomNavTab.VAULT) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("nav_vault")
            )
        }
    }
}

@Composable
private fun BottomNavItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    badgeCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) TextPrimary else TextMuted,
                modifier = Modifier.size(23.dp)
            )
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .offset(x = 8.dp, y = (-3).dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(if (label == "Extensions") NeonPurple else CyanAccent),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (badgeCount > 99) "99" else badgeCount.toString(),
                        style = TextStyle(
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                color = if (selected) TextPrimary else TextSecondary,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
        )
        Spacer(modifier = Modifier.height(3.dp))
        if (selected) {
            Box(
                modifier = Modifier
                    .width(24.dp)
                    .height(2.5.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(Brush.horizontalGradient(listOf(NeonPurple, NeonOrange)))
            )
        } else {
            Spacer(modifier = Modifier.height(2.5.dp))
        }
    }
}
