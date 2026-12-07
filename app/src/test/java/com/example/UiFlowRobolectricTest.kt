package com.example

import android.content.Context
import android.webkit.WebView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.extensions.ExtensionManager
import com.example.model.BottomNavTab
import com.example.model.CountryOption
import com.example.model.ProxyConfig
import com.example.model.SavedAccount
import com.example.model.TabRunState
import com.example.model.TabSlotId
import com.example.ui.ExtensionsScreen
import com.example.ui.RunnerScreen
import com.example.ui.VaultScreen
import com.example.ui.theme.MetaAutoProTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class UiFlowRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `runner screen displays quad 2x2 webview grid and handles tab selection, password, and country`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val webViews = TabSlotId.entries.associateWith {
            WebView(context).apply { settings.setSupportZoom(false) }
        }
        val selectedTabState = androidx.compose.runtime.mutableStateOf(TabSlotId.T1)
        val passwordState = androidx.compose.runtime.mutableStateOf("")
        val countryState = androidx.compose.runtime.mutableStateOf(CountryOption.US)
        var startClickedFor: TabSlotId? = null

        val tabStates = TabSlotId.entries.associateWith { TabRunState(slot = it) }

        composeRule.setContent {
            MetaAutoProTheme {
                RunnerScreen(
                    tabStates = tabStates,
                    selectedTab = selectedTabState.value,
                    zoomedTab = null,
                    isPanelExpanded = true,
                    password = passwordState.value,
                    country = countryState.value,
                    proxyConfig = ProxyConfig(),
                    enabledExtensionsCount = 1,
                    savedAccountsCount = 0,
                    logs = emptyList(),
                    webViewProvider = { slot -> webViews.getValue(slot) },
                    onSelectTab = { selectedTabState.value = it },
                    onTogglePanelExpanded = {},
                    onToggleZoomTab = {},
                    onShow4xGrid = {},
                    onPasswordChange = { passwordState.value = it },
                    onCountrySelect = { countryState.value = it },
                    onStartOrStopTab = { startClickedFor = it },
                    onStartOrStopAll = {},
                    onWipeTab = {},
                    onSaveProxy = {},
                    onClearLogs = {},
                    onOpenExtensionsTab = {},
                    onOpenVaultTab = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("META AUTO PRO").assertIsDisplayed()
        composeRule.onNodeWithTag("status_ready_pill").assertIsDisplayed()
        composeRule.onNodeWithText("AutoTask Official Channel").assertIsDisplayed()
        composeRule.onNodeWithTag("start_all_button").assertIsDisplayed()
        composeRule.onNodeWithTag("webview_card_t1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("webview_card_t2").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("webview_card_t3").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("webview_card_t4").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("tab_pill_t2").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(TabSlotId.T2, selectedTabState.value)

        composeRule.onNodeWithTag("country_bd").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(CountryOption.BD, countryState.value)

        composeRule.onNodeWithTag("password_input").performScrollTo().performTextInput("Secret123")
        composeRule.waitForIdle()
        assertTrue(passwordState.value.contains("Secret123"))

        composeRule.onNodeWithTag("start_automation_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(TabSlotId.T2, startClickedFor)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp")
    fun `collapsed runner screen shows all 4 quad webviews simultaneously in 2x2 grid`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val webViews = TabSlotId.entries.associateWith {
            WebView(context).apply { settings.setSupportZoom(false) }
        }
        val zoomedState = androidx.compose.runtime.mutableStateOf<TabSlotId?>(null)
        val tabStates = TabSlotId.entries.associateWith { TabRunState(slot = it) }

        composeRule.setContent {
            MetaAutoProTheme {
                RunnerScreen(
                    tabStates = tabStates,
                    selectedTab = TabSlotId.T1,
                    zoomedTab = zoomedState.value,
                    isPanelExpanded = false,
                    password = "Password1",
                    country = CountryOption.US,
                    proxyConfig = ProxyConfig(),
                    enabledExtensionsCount = 1,
                    savedAccountsCount = 0,
                    logs = emptyList(),
                    webViewProvider = { slot -> webViews.getValue(slot) },
                    onSelectTab = {},
                    onTogglePanelExpanded = {},
                    onToggleZoomTab = { zoomedState.value = if (zoomedState.value == it) null else it },
                    onShow4xGrid = { zoomedState.value = null },
                    onPasswordChange = {},
                    onCountrySelect = {},
                    onStartOrStopTab = {},
                    onStartOrStopAll = {},
                    onWipeTab = {},
                    onSaveProxy = {},
                    onClearLogs = {},
                    onOpenExtensionsTab = {},
                    onOpenVaultTab = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("webview_card_t1").assertIsDisplayed()
        composeRule.onNodeWithTag("webview_card_t2").assertIsDisplayed()
        composeRule.onNodeWithTag("webview_card_t3").assertIsDisplayed()
        composeRule.onNodeWithTag("webview_card_t4").assertIsDisplayed()

        composeRule.onNodeWithTag("card_zoom_t1").performClick()
        composeRule.waitForIdle()
        assertEquals(TabSlotId.T1, zoomedState.value)
    }

    @Test
    fun `extensions and vault screens render key controls and actions`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val extManager = ExtensionManager(context)
        var addClicked = false
        var downloadClicked = false

        composeRule.setContent {
            MetaAutoProTheme {
                ExtensionsScreen(
                    extensions = emptyList(),
                    extensionManager = extManager,
                    onAddExtensionClick = { addClicked = true },
                    onToggleExtension = { _, _ -> },
                    onRemoveExtension = {}
                )
            }
        }

        composeRule.onNodeWithText("Browser Extensions").assertIsDisplayed()
        composeRule.onNodeWithTag("add_extension_button").performClick()
        assertTrue(addClicked)
    }

    @Test
    fun `vault screen shows saved accounts and download trigger`() {
        var downloadClicked = false
        val sample = listOf(
            SavedAccount(
                phone = "+12025550123",
                password = "PassWord99",
                twoFaKey = "JBSWY3DPEHPK3PXP",
                email = "demo@tempmail.plus",
                country = "US"
            )
        )

        composeRule.setContent {
            MetaAutoProTheme {
                VaultScreen(
                    accounts = sample,
                    onDownloadXlsx = { downloadClicked = true },
                    onExportAsUri = {},
                    onDeleteAccount = {},
                    onDeleteAll = {},
                    onShowCopiedFeedback = {}
                )
            }
        }

        composeRule.onNodeWithText("Credential Vault").assertIsDisplayed()
        composeRule.onNodeWithText("+12025550123").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_download_xlsx").performClick()
        assertTrue(downloadClicked)
    }

    @Test
    fun `floating bottom bar switches navigation tabs`() {
        var current = BottomNavTab.RUNNER
        composeRule.setContent {
            MetaAutoProTheme {
                FloatingDeepSpaceBottomBar(
                    activeTab = current,
                    extensionsCount = 1,
                    vaultCount = 2,
                    onSelect = { current = it }
                )
            }
        }
        composeRule.onNodeWithTag("nav_extensions").performClick()
        assertEquals(BottomNavTab.EXTENSIONS, current)
        composeRule.onNodeWithTag("nav_vault").performClick()
        assertEquals(BottomNavTab.VAULT, current)
        composeRule.onNodeWithTag("nav_runner").performClick()
        assertEquals(BottomNavTab.RUNNER, current)
    }
}
