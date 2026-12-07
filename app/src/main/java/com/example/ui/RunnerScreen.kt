package com.example.ui

import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import com.example.model.CountryOption
import com.example.model.LogEntry
import com.example.model.ProxyConfig
import com.example.model.TabRunState
import com.example.model.TabSlotId
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DeepBlue
import com.example.ui.theme.EmeraldAccent
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.NeonOrange
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.SpaceBg
import com.example.ui.theme.SpaceCardBorder
import com.example.ui.theme.SpaceSurface
import com.example.ui.theme.SpaceSurfaceElevated
import com.example.ui.theme.TelegramBlue
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun RunnerScreen(
    tabStates: Map<TabSlotId, TabRunState>,
    selectedTab: TabSlotId,
    zoomedTab: TabSlotId?,
    isPanelExpanded: Boolean,
    password: String,
    country: CountryOption,
    proxyConfig: ProxyConfig,
    enabledExtensionsCount: Int,
    savedAccountsCount: Int,
    logs: List<LogEntry>,
    webViewProvider: (TabSlotId) -> WebView,
    onSelectTab: (TabSlotId) -> Unit,
    onTogglePanelExpanded: () -> Unit,
    onToggleZoomTab: (TabSlotId) -> Unit,
    onShow4xGrid: () -> Unit,
    onPasswordChange: (String) -> Unit,
    onCountrySelect: (CountryOption) -> Unit,
    onStartOrStopTab: (TabSlotId) -> Unit,
    onStartOrStopAll: () -> Unit,
    onWipeTab: (TabSlotId) -> Unit,
    onSaveProxy: (ProxyConfig) -> Unit,
    onClearLogs: () -> Unit,
    onOpenExtensionsTab: () -> Unit,
    onOpenVaultTab: () -> Unit,
    modifier: Modifier = Modifier,
    isScreenVisible: Boolean = true
) {
    val context = LocalContext.current
    var showStatsDialog by remember { mutableStateOf(false) }
    var showProxyDialog by remember { mutableStateOf(false) }
    var showCountryDialog by remember { mutableStateOf(false) }

    val anyRunning = tabStates.values.any { it.isRunning }
    val activeState = tabStates[selectedTab] ?: TabRunState(slot = selectedTab)
    val scrollState = rememberScrollState()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(SpaceBg)
    ) {
        val useViewportFit = !isPanelExpanded && maxHeight >= 580.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState, enabled = !useViewportFit)
                .padding(horizontal = 10.dp)
        ) {
        Spacer(modifier = Modifier.height(6.dp))

        // 1. Top Header
        TopHeaderRow(
            anyRunning = anyRunning,
            onOpenStats = { showStatsDialog = true }
        )

        Spacer(modifier = Modifier.height(8.dp))

        // 2. Telegram Official Channel Banner
        TelegramChannelBanner(
            onJoinClick = {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/rsmarketin"))
                runCatching { context.startActivity(intent) }
            }
        )

        Spacer(modifier = Modifier.height(8.dp))

        // 3. T1..T4 Tab Strip + Start All Button
        TabStripAndStartAllRow(
            tabStates = tabStates,
            selectedTab = selectedTab,
            anyRunning = anyRunning,
            onSelectTab = onSelectTab,
            onStartOrStopAll = onStartOrStopAll
        )

        Spacer(modifier = Modifier.height(8.dp))

        // 4. Active Tab Control Panel (Expandable / Collapsible)
        ActiveTabControlPanel(
            slot = selectedTab,
            tabState = activeState,
            isExpanded = isPanelExpanded,
            isZoomed = zoomedTab != null,
            password = password,
            country = country,
            proxyConfig = proxyConfig,
            enabledExtensionsCount = enabledExtensionsCount,
            onToggleExpanded = onTogglePanelExpanded,
            onPasswordChange = onPasswordChange,
            onCountryChipClick = { opt -> onCountrySelect(opt) },
            onOpenAllCountries = { showCountryDialog = true },
            onStartOrStop = { onStartOrStopTab(selectedTab) },
            onWipe = { onWipeTab(selectedTab) },
            onOpenProxyDialog = { showProxyDialog = true },
            onOpenExtensions = onOpenExtensionsTab,
            onToggleGridMode = {
                if (zoomedTab != null) onShow4xGrid() else onToggleZoomTab(selectedTab)
            }
        )

        Spacer(modifier = Modifier.height(8.dp))

        // 5. Quad 2x2 WebView Grid (all 4 WebViews mounted without reparenting)
        val gridModifier = if (!useViewportFit) {
            Modifier
                .fillMaxWidth()
                .height(470.dp)
        } else {
            Modifier
                .fillMaxWidth()
                .weight(1f)
        }

        QuadWebViewGrid(
            tabStates = tabStates,
            selectedTab = selectedTab,
            zoomedTab = zoomedTab,
            isScreenVisible = isScreenVisible,
            webViewProvider = webViewProvider,
            onSelectTab = onSelectTab,
            onRunStop = onStartOrStopTab,
            onWipe = onWipeTab,
            onZoomToggle = onToggleZoomTab,
            modifier = gridModifier
        )

        // Bottom padding so content never collides with floating bottom nav
        Spacer(modifier = Modifier.height(78.dp))
    }
    }

    if (showStatsDialog) {
        StatsAndLogsDialog(
            tabStates = tabStates,
            savedAccountsCount = savedAccountsCount,
            enabledExtensionsCount = enabledExtensionsCount,
            logs = logs,
            onClearLogs = onClearLogs,
            onOpenVault = {
                showStatsDialog = false
                onOpenVaultTab()
            },
            onDismiss = { showStatsDialog = false }
        )
    }

    if (showProxyDialog) {
        ProxyConfigDialog(
            initial = proxyConfig,
            onSave = {
                onSaveProxy(it)
                showProxyDialog = false
            },
            onDismiss = { showProxyDialog = false }
        )
    }

    if (showCountryDialog) {
        CountryPickerDialog(
            selected = country,
            onSelect = {
                onCountrySelect(it)
                showCountryDialog = false
            },
            onDismiss = { showCountryDialog = false }
        )
    }
}

@Composable
private fun TopHeaderRow(
    anyRunning: Boolean,
    onOpenStats: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "META AUTO PRO",
                style = MaterialTheme.typography.titleLarge.copy(
                    brush = Brush.horizontalGradient(
                        listOf(NeonPurple, Color(0xFFEC4899), NeonOrange)
                    ),
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = if (anyRunning) "Deep Space Quad Runner • Running" else "Deep Space Quad Runner • Ready",
                style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onOpenStats,
                modifier = Modifier.testTag("stats_button"),
                shape = RoundedCornerShape(50),
                color = SpaceSurface,
                border = BorderStroke(1.dp, SpaceCardBorder)
            ) {
                Text(
                    text = "Stats ▼",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }

            val badgeAccent = if (anyRunning) EmeraldAccent else NeonPurple
            val badgeBorder = if (anyRunning) EmeraldAccent.copy(alpha = 0.6f) else NeonOrange.copy(alpha = 0.45f)
            Surface(
                shape = RoundedCornerShape(50),
                color = SpaceSurfaceElevated,
                border = BorderStroke(1.dp, badgeBorder),
                modifier = Modifier.testTag("status_ready_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(badgeAccent)
                    )
                    Text(
                        text = if (anyRunning) "RUNNING" else "READY",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.6.sp
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun TelegramChannelBanner(
    onJoinClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("telegram_banner"),
        shape = RoundedCornerShape(16.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, DeepBlue.copy(alpha = 0.65f))
    ) {
        Row(
            modifier = Modifier
                .background(
                    Brush.horizontalGradient(
                        listOf(Color(0xFF0E1B33), Color(0xFF12182C))
                    )
                )
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(TelegramBlue),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = "Telegram channel",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "AutoTask Official Channel",
                    style = MaterialTheme.typography.titleSmall.copy(
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "t.me/rsmarketin",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = TelegramBlue
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                onClick = onJoinClick,
                modifier = Modifier.testTag("telegram_join_button"),
                shape = RoundedCornerShape(10.dp),
                color = TelegramBlue
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = "Join channel",
                        tint = Color.White,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Join",
                        style = MaterialTheme.typography.labelMedium.copy(
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun TabStripAndStartAllRow(
    tabStates: Map<TabSlotId, TabRunState>,
    selectedTab: TabSlotId,
    anyRunning: Boolean,
    onSelectTab: (TabSlotId) -> Unit,
    onStartOrStopAll: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(16.dp),
            color = SpaceSurface,
            border = BorderStroke(1.dp, SpaceCardBorder)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                for (slot in TabSlotId.entries) {
                    val st = tabStates[slot] ?: TabRunState(slot = slot)
                    val isSelected = slot == selectedTab
                    Surface(
                        onClick = { onSelectTab(slot) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tab_pill_${slot.label.lowercase()}"),
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) slot.accentColor.copy(alpha = 0.16f) else SpaceBg,
                        border = BorderStroke(
                            width = if (isSelected) 1.3.dp else 1.dp,
                            color = if (isSelected) slot.accentColor else SpaceCardBorder
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 5.dp, horizontal = 3.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (st.isRunning) slot.accentColor else TextMuted)
                                )
                                Text(
                                    text = slot.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = TextPrimary,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                Box(
                                    modifier = Modifier
                                        .size(15.dp)
                                        .clip(CircleShape)
                                        .background(slot.accentColor.copy(alpha = 0.25f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = st.taskCount.toString(),
                                        style = TextStyle(
                                            color = slot.accentColor,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    )
                                }
                            }
                            Text(
                                text = st.currentStep,
                                style = TextStyle(
                                    color = if (st.isRunning) slot.accentColor else TextMuted,
                                    fontSize = 9.sp
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Start All / Stop All Gradient CTA
        val startAllBrush = if (anyRunning) {
            Brush.horizontalGradient(listOf(Color(0xFFDC2626), Color(0xFFEA580C)))
        } else {
            Brush.horizontalGradient(listOf(NeonPurple, NeonOrange))
        }
        Surface(
            onClick = onStartOrStopAll,
            modifier = Modifier
                .height(48.dp)
                .testTag("start_all_button"),
            shape = RoundedCornerShape(16.dp),
            color = Color.Transparent
        ) {
            Row(
                modifier = Modifier
                    .background(startAllBrush)
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = if (anyRunning) Icons.Default.Stop else Icons.Default.Bolt,
                    contentDescription = if (anyRunning) "Stop All" else "Start All",
                    tint = Color.White,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = if (anyRunning) "Stop All" else "Start All",
                    style = MaterialTheme.typography.labelLarge.copy(
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }
    }
}

@Composable
private fun ActiveTabControlPanel(
    slot: TabSlotId,
    tabState: TabRunState,
    isExpanded: Boolean,
    isZoomed: Boolean,
    password: String,
    country: CountryOption,
    proxyConfig: ProxyConfig,
    enabledExtensionsCount: Int,
    onToggleExpanded: () -> Unit,
    onPasswordChange: (String) -> Unit,
    onCountryChipClick: (CountryOption) -> Unit,
    onOpenAllCountries: () -> Unit,
    onStartOrStop: () -> Unit,
    onWipe: () -> Unit,
    onOpenProxyDialog: () -> Unit,
    onOpenExtensions: () -> Unit,
    onToggleGridMode: () -> Unit
) {
    var passwordVisible by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = SpaceSurface,
        border = BorderStroke(1.dp, SpaceCardBorder)
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            // Top bar of active tab control card
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = slot.accentColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, slot.accentColor.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = slot.accentColor,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = slot.label,
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = tabState.currentStep,
                        style = MaterialTheme.typography.titleSmall.copy(
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = tabState.currentUrl,
                        style = TextStyle(
                            color = TextMuted,
                            fontFamily = JetBrainsMonoFont,
                            fontSize = 11.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!isExpanded) {
                    IconButton(
                        onClick = onStartOrStop,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("collapsed_run_button")
                    ) {
                        Icon(
                            imageVector = if (tabState.isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = if (tabState.isRunning) "Stop" else "Start",
                            tint = if (tabState.isRunning) NeonOrange else NeonPurple
                        )
                    }
                    IconButton(
                        onClick = onWipe,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("collapsed_wipe_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CleaningServices,
                            contentDescription = "Wipe session",
                            tint = CyanAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onToggleExpanded,
                    modifier = Modifier
                        .size(36.dp)
                        .testTag("panel_expand_toggle")
                ) {
                    Icon(
                        imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (isExpanded) "Collapse panel" else "Expand panel",
                        tint = TextPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Quick status chips row (Proxy, Extensions count, 4x Grid)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onOpenProxyDialog,
                    modifier = Modifier.testTag("chip_proxy_status"),
                    shape = RoundedCornerShape(10.dp),
                    color = if (proxyConfig.isValid) EmeraldAccent.copy(alpha = 0.14f) else SpaceBg,
                    border = BorderStroke(
                        1.dp,
                        if (proxyConfig.isValid) EmeraldAccent.copy(alpha = 0.55f) else SpaceCardBorder
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = "Proxy",
                            tint = if (proxyConfig.isValid) EmeraldAccent else TextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (proxyConfig.isValid) "Proxy ON" else "Proxy OFF",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = if (proxyConfig.isValid) EmeraldAccent else TextSecondary
                            )
                        )
                    }
                }

                Surface(
                    onClick = onOpenExtensions,
                    modifier = Modifier.testTag("chip_extensions_count"),
                    shape = RoundedCornerShape(10.dp),
                    color = NeonPurple.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, NeonPurple.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Extension,
                            contentDescription = "Extensions",
                            tint = NeonPurple,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = enabledExtensionsCount.toString(),
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                }

                Surface(
                    onClick = onToggleGridMode,
                    modifier = Modifier.testTag("chip_grid_mode"),
                    shape = RoundedCornerShape(10.dp),
                    color = NeonPurple.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, NeonPurple.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.GridView,
                            contentDescription = "Grid mode",
                            tint = NeonPurple,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = if (isZoomed) "1x Focus" else "4x Grid",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                    }
                }
            }

            // Expanded controls matching Screenshot 1
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column {
                    Spacer(modifier = Modifier.height(10.dp))

                    // Outlined Password Field with floating top label
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = SpaceBg,
                            border = BorderStroke(1.dp, SpaceCardBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Lock,
                                    contentDescription = "Password",
                                    tint = NeonPurple,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (password.isEmpty()) {
                                        Text(
                                            text = "Enter password...",
                                            style = MaterialTheme.typography.bodyMedium.copy(color = TextMuted)
                                        )
                                    }
                                    BasicTextField(
                                        value = password,
                                        onValueChange = onPasswordChange,
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                                            color = TextPrimary,
                                            fontFamily = JetBrainsMonoFont
                                        ),
                                        visualTransformation = if (passwordVisible) {
                                            VisualTransformation.None
                                        } else {
                                            PasswordVisualTransformation()
                                        },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                        cursorBrush = SolidColor(NeonPurple),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("password_input")
                                    )
                                }
                                IconButton(
                                    onClick = { passwordVisible = !passwordVisible },
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("password_visibility_toggle")
                                ) {
                                    Icon(
                                        imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (passwordVisible) "Hide password" else "Show password",
                                        tint = TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        Text(
                            text = "Account Password (min 6 chars)",
                            modifier = Modifier
                                .padding(start = 14.dp)
                                .background(SpaceSurface)
                                .padding(horizontal = 6.dp),
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = TextSecondary,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Country selector row: All (42), US +1, BD +880, CA +1
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val allSelected = country == CountryOption.JP
                        CountryChip(
                            emojiOrIcon = null,
                            label = if (allSelected) "JP +81" else "All (42)",
                            selected = allSelected,
                            onClick = onOpenAllCountries,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("country_all")
                        )
                        CountryChip(
                            emojiOrIcon = CountryOption.US.flagEmoji,
                            label = CountryOption.US.shortLabel,
                            selected = country == CountryOption.US,
                            onClick = { onCountryChipClick(CountryOption.US) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("country_us")
                        )
                        CountryChip(
                            emojiOrIcon = CountryOption.BD.flagEmoji,
                            label = CountryOption.BD.shortLabel,
                            selected = country == CountryOption.BD,
                            onClick = { onCountryChipClick(CountryOption.BD) },
                            modifier = Modifier
                                .weight(1.08f)
                                .testTag("country_bd")
                        )
                        CountryChip(
                            emojiOrIcon = CountryOption.CA.flagEmoji,
                            label = CountryOption.CA.shortLabel,
                            selected = country == CountryOption.CA,
                            onClick = { onCountryChipClick(CountryOption.CA) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("country_ca")
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Start Automation • Tx + Wipe row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val actionBrush = if (tabState.isRunning) {
                            Brush.horizontalGradient(listOf(Color(0xFFDC2626), Color(0xFFEA580C)))
                        } else {
                            Brush.horizontalGradient(listOf(NeonPurple, NeonOrange))
                        }
                        Surface(
                            onClick = onStartOrStop,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("start_automation_button"),
                            shape = RoundedCornerShape(50),
                            color = Color.Transparent
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(actionBrush),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (tabState.isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (tabState.isRunning) {
                                        "Stop Automation • ${slot.label}"
                                    } else {
                                        "Start Automation • ${slot.label}"
                                    },
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                            }
                        }

                        Surface(
                            onClick = onWipe,
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("wipe_tab_button"),
                            shape = RoundedCornerShape(50),
                            color = SpaceBg,
                            border = BorderStroke(1.dp, SpaceCardBorder)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CleaningServices,
                                    contentDescription = "Wipe",
                                    tint = TextPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Wipe",
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // Device & Mail Proxy Card Row
                    Surface(
                        onClick = onOpenProxyDialog,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("device_mail_proxy_card"),
                        shape = RoundedCornerShape(14.dp),
                        color = SpaceBg,
                        border = BorderStroke(1.dp, SpaceCardBorder)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Public,
                                contentDescription = "Device and Mail Proxy",
                                tint = if (proxyConfig.isValid) EmeraldAccent else TextSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Device & Mail Proxy",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        color = TextPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                                Text(
                                    text = if (proxyConfig.isValid) {
                                        "${proxyConfig.host}:${proxyConfig.port} (WebView & TempMail)"
                                    } else {
                                        "Direct connection (WebView & TempMail)"
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = SpaceSurface,
                                border = BorderStroke(
                                    1.dp,
                                    if (proxyConfig.isValid) EmeraldAccent.copy(alpha = 0.55f) else SpaceCardBorder
                                )
                            ) {
                                Text(
                                    text = if (proxyConfig.isValid) "Proxy ON" else "Proxy OFF",
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = if (proxyConfig.isValid) EmeraldAccent else TextSecondary,
                                        fontFamily = JetBrainsMonoFont
                                    )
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
private fun CountryChip(
    emojiOrIcon: String?,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(38.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) NeonPurple.copy(alpha = 0.14f) else SpaceBg,
        border = BorderStroke(
            width = if (selected) 1.3.dp else 1.dp,
            color = if (selected) NeonPurple else SpaceCardBorder
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 5.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (emojiOrIcon != null) {
                Text(text = emojiOrIcon, fontSize = 13.sp)
            } else {
                Icon(
                    imageVector = Icons.Default.Public,
                    contentDescription = null,
                    tint = NeonOrange,
                    modifier = Modifier.size(14.dp)
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    color = TextPrimary,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun QuadWebViewGrid(
    tabStates: Map<TabSlotId, TabRunState>,
    selectedTab: TabSlotId,
    zoomedTab: TabSlotId?,
    isScreenVisible: Boolean,
    webViewProvider: (TabSlotId) -> WebView,
    onSelectTab: (TabSlotId) -> Unit,
    onRunStop: (TabSlotId) -> Unit,
    onWipe: (TabSlotId) -> Unit,
    onZoomToggle: (TabSlotId) -> Unit,
    modifier: Modifier = Modifier
) {
    BoxWithConstraints(modifier = modifier) {
        val gap = 6.dp
        val halfW = (maxWidth - gap) / 2
        val halfH = (maxHeight - gap) / 2

        for (slot in TabSlotId.entries) {
            val isZoomedThis = zoomedTab == slot
            val isOtherHiddenByZoom = zoomedTab != null && zoomedTab != slot
            val cardW = if (zoomedTab != null) maxWidth else halfW
            val cardH = if (zoomedTab != null) maxHeight else halfH

            val xOff = if (zoomedTab != null) {
                0.dp
            } else if (slot == TabSlotId.T2 || slot == TabSlotId.T4) {
                halfW + gap
            } else {
                0.dp
            }
            val yOff = if (zoomedTab != null) {
                0.dp
            } else if (slot == TabSlotId.T3 || slot == TabSlotId.T4) {
                halfH + gap
            } else {
                0.dp
            }

            val st = tabStates[slot] ?: TabRunState(slot = slot)
            val isSelected = selectedTab == slot

            WebViewGridCard(
                slot = slot,
                tabState = st,
                isSelected = isSelected,
                isZoomed = isZoomedThis,
                isOccluded = !isScreenVisible || isOtherHiddenByZoom,
                webView = webViewProvider(slot),
                onSelect = { onSelectTab(slot) },
                onRunStop = { onRunStop(slot) },
                onWipe = { onWipe(slot) },
                onZoomToggle = { onZoomToggle(slot) },
                modifier = Modifier
                    .offset(x = xOff, y = yOff)
                    .size(width = cardW, height = cardH)
                    .zIndex(
                        when {
                            isZoomedThis -> 2f
                            isOtherHiddenByZoom -> 0f
                            else -> 1f
                        }
                    )
            )
        }
    }
}

@Composable
private fun WebViewGridCard(
    slot: TabSlotId,
    tabState: TabRunState,
    isSelected: Boolean,
    isZoomed: Boolean,
    isOccluded: Boolean,
    webView: WebView,
    onSelect: () -> Unit,
    onRunStop: () -> Unit,
    onWipe: () -> Unit,
    onZoomToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = if (isSelected || tabState.isRunning || isZoomed) {
        slot.accentColor
    } else {
        SpaceCardBorder
    }

    Surface(
        modifier = modifier
            .clickable(onClick = onSelect)
            .testTag("webview_card_${slot.label.lowercase()}"),
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF070B12),
        border = BorderStroke(if (isSelected) 1.4.dp else 1.dp, borderColor)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Card mini toolbar matching Screenshots 1 & 3
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SpaceSurface)
                    .padding(horizontal = 5.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(slot.accentColor.copy(alpha = 0.16f))
                        .border(1.dp, slot.accentColor.copy(alpha = 0.7f), RoundedCornerShape(50))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = slot.label,
                        style = TextStyle(
                            color = TextPrimary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }

                Spacer(modifier = Modifier.width(3.dp))

                Text(
                    text = tabState.currentStep,
                    style = TextStyle(
                        color = if (tabState.isRunning) slot.accentColor else TextSecondary,
                        fontSize = 9.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(slot.accentColor.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = tabState.taskCount.toString(),
                        style = TextStyle(
                            color = slot.accentColor,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }

                Spacer(modifier = Modifier.width(3.dp))

                MiniToolbarButton(
                    label = if (tabState.isRunning) "Stop" else "Run",
                    accent = if (tabState.isRunning) NeonOrange else TextPrimary,
                    onClick = onRunStop,
                    modifier = Modifier.testTag("card_run_${slot.label.lowercase()}")
                )
                Spacer(modifier = Modifier.width(2.dp))
                MiniToolbarButton(
                    label = "Wipe",
                    accent = TextPrimary,
                    onClick = onWipe,
                    modifier = Modifier.testTag("card_wipe_${slot.label.lowercase()}")
                )
                Spacer(modifier = Modifier.width(2.dp))
                MiniToolbarButton(
                    label = if (isZoomed) "Grid" else "Zoom",
                    accent = if (isZoomed) slot.accentColor else TextPrimary,
                    onClick = onZoomToggle,
                    modifier = Modifier.testTag("card_zoom_${slot.label.lowercase()}")
                )

                Spacer(modifier = Modifier.width(3.dp))

                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (tabState.isRunning) slot.accentColor else TextMuted)
                )
            }

            HorizontalDivider(color = SpaceCardBorder, thickness = 0.5.dp)

            // Actual WebView + Standby Overlay when idle/blank
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                val showStandby = !tabState.isRunning &&
                    (tabState.currentUrl == "about:blank" || tabState.currentUrl.isBlank())
                val shouldBeVisible = !isOccluded && !showStandby

                AndroidView(
                    factory = {
                        (webView.parent as? ViewGroup)?.removeView(webView)
                        webView.visibility = if (shouldBeVisible) View.VISIBLE else View.INVISIBLE
                        webView
                    },
                    update = { wv ->
                        val targetVis = if (shouldBeVisible) View.VISIBLE else View.INVISIBLE
                        if (wv.visibility != targetVis) {
                            wv.visibility = targetVis
                            if (targetVis == View.VISIBLE) {
                                wv.requestLayout()
                                wv.invalidate()
                            }
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )

                if (showStandby) {
                    StandbyOverlay(slot = slot)
                }
            }
        }
    }
}

@Composable
private fun MiniToolbarButton(
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = SpaceSurfaceElevated,
        border = BorderStroke(0.5.dp, SpaceCardBorder)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
            style = TextStyle(
                color = accent,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        )
    }
}

@Composable
private fun StandbyOverlay(slot: TabSlotId) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF070A12))
            .padding(10.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(46.dp)
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(SpaceSurfaceElevated)
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(slot.accentColor)
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .height(54.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                SpaceSurfaceElevated.copy(alpha = 0.7f),
                                slot.accentColor.copy(alpha = 0.25f)
                            )
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                SpaceSurfaceElevated,
                                slot.accentColor.copy(alpha = 0.35f)
                            )
                        )
                    )
            )
        }

        Column {
            Text(
                text = "Engine ${slot.label} Standby",
                style = MaterialTheme.typography.labelMedium.copy(
                    color = TextSecondary,
                    fontWeight = FontWeight.Medium
                )
            )
            Text(
                text = "Tap Start Automation",
                style = MaterialTheme.typography.labelSmall.copy(color = TextMuted),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun StatsAndLogsDialog(
    tabStates: Map<TabSlotId, TabRunState>,
    savedAccountsCount: Int,
    enabledExtensionsCount: Int,
    logs: List<LogEntry>,
    onClearLogs: () -> Unit,
    onOpenVault: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SpaceSurface,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Quad Runner Stats & Logs",
                    style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary)
                )
                IconButton(onClick = onClearLogs) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "Clear logs",
                        tint = TextSecondary
                    )
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val totalTasks = tabStates.values.sumOf { it.taskCount }
                val runningCount = tabStates.values.count { it.isRunning }
                Text(
                    text = "Running: $runningCount/4 • Tasks Done: $totalTasks • Vault: $savedAccountsCount • Extensions: $enabledExtensionsCount",
                    style = MaterialTheme.typography.bodySmall.copy(color = CyanAccent)
                )

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = SpaceBg,
                    border = BorderStroke(1.dp, SpaceCardBorder)
                ) {
                    if (logs.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "No automation logs yet.",
                                style = MaterialTheme.typography.bodySmall.copy(color = TextMuted)
                            )
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(logs.reversed(), key = { it.id }) { entry ->
                                Text(
                                    text = "[${entry.tabLabel} ${entry.timestamp}] ${entry.message}",
                                    style = TextStyle(
                                        color = TextSecondary,
                                        fontFamily = JetBrainsMonoFont,
                                        fontSize = 11.sp
                                    )
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onOpenVault,
                colors = ButtonDefaults.buttonColors(containerColor = NeonPurple)
            ) {
                Text("Open Vault ($savedAccountsCount)")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun ProxyConfigDialog(
    initial: ProxyConfig,
    onSave: (ProxyConfig) -> Unit,
    onDismiss: () -> Unit
) {
    var enabled by remember { mutableStateOf(initial.enabled) }
    var host by remember { mutableStateOf(initial.host) }
    var portText by remember { mutableStateOf(initial.port.toString()) }
    var username by remember { mutableStateOf(initial.username) }
    var password by remember { mutableStateOf(initial.password) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SpaceSurface,
        title = {
            Text(
                text = "Device & Mail Proxy",
                style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Enable HTTP Proxy",
                        style = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary)
                    )
                    Switch(
                        checked = enabled,
                        onCheckedChange = { enabled = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = EmeraldAccent)
                    )
                }
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Host / IP") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = portText,
                    onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Port") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val port = portText.toIntOrNull()?.coerceIn(1, 65535) ?: 8080
                    onSave(
                        ProxyConfig(
                            enabled = enabled,
                            host = host.trim(),
                            port = port,
                            username = username,
                            password = password
                        )
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldAccent)
            ) {
                Text("Save", color = SpaceBg, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = TextSecondary)
            }
        }
    )
}

@Composable
private fun CountryPickerDialog(
    selected: CountryOption,
    onSelect: (CountryOption) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SpaceSurface,
        title = {
            Text(
                text = "Select 2FA Country",
                style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (opt in CountryOption.entries) {
                    val isSel = opt == selected
                    Surface(
                        onClick = { onSelect(opt) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSel) NeonPurple.copy(alpha = 0.16f) else SpaceBg,
                        border = BorderStroke(1.dp, if (isSel) NeonPurple else SpaceCardBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(text = opt.flagEmoji, fontSize = 18.sp)
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = opt.displayName,
                                        style = MaterialTheme.typography.titleSmall.copy(color = TextPrimary)
                                    )
                                    Text(
                                        text = "${opt.code} (${opt.dialCode})",
                                        style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                                    )
                                }
                            }
                            if (isSel) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = NeonPurple
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = TextSecondary)
            }
        }
    )
}
