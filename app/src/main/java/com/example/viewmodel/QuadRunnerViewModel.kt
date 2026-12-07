package com.example.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.webkit.ProxyConfig as WebKitProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.example.engine.TabAutomationController
import com.example.extensions.ExtensionManager
import com.example.model.BottomNavTab
import com.example.model.CountryOption
import com.example.model.InstalledExtension
import com.example.model.LogEntry
import com.example.model.ProxyConfig
import com.example.model.SavedAccount
import com.example.model.TabRunState
import com.example.model.TabSlotId
import com.example.storage.AppVaultStorage
import com.example.util.XlsxExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

class QuadRunnerViewModel(application: Application) : AndroidViewModel(application) {

    init {
        TabAutomationController.ensureWebViewCacheDirs(application)
    }

    val storage = AppVaultStorage(application)
    val extensionManager = ExtensionManager(application)

    private val proxyExecutor = Executors.newSingleThreadExecutor()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val _selectedTab = MutableStateFlow(TabSlotId.T1)
    val selectedTab: StateFlow<TabSlotId> = _selectedTab.asStateFlow()

    private val _zoomedTab = MutableStateFlow<TabSlotId?>(null)
    val zoomedTab: StateFlow<TabSlotId?> = _zoomedTab.asStateFlow()

    private val _isPanelExpanded = MutableStateFlow(true)
    val isPanelExpanded: StateFlow<Boolean> = _isPanelExpanded.asStateFlow()

    private val _activeNavTab = MutableStateFlow(BottomNavTab.RUNNER)
    val activeNavTab: StateFlow<BottomNavTab> = _activeNavTab.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    val savedAccounts: StateFlow<List<SavedAccount>> = storage.savedAccounts
    val password: StateFlow<String> = storage.password
    val country: StateFlow<CountryOption> = storage.country
    val proxyConfig: StateFlow<ProxyConfig> = storage.proxyConfig
    val extensions: StateFlow<List<InstalledExtension>> = extensionManager.extensions

    private val controllers: Map<TabSlotId, TabAutomationController> = TabSlotId.entries.associateWith { slot ->
        TabAutomationController(
            context = application,
            slot = slot,
            storage = storage,
            extensionManager = extensionManager,
            onLog = { entry -> appendLog(entry) }
        )
    }

    val tabStates: StateFlow<Map<TabSlotId, TabRunState>> = combine(
        controllers.getValue(TabSlotId.T1).state,
        controllers.getValue(TabSlotId.T2).state,
        controllers.getValue(TabSlotId.T3).state,
        controllers.getValue(TabSlotId.T4).state
    ) { s1, s2, s3, s4 ->
        mapOf(
            TabSlotId.T1 to s1,
            TabSlotId.T2 to s2,
            TabSlotId.T3 to s3,
            TabSlotId.T4 to s4
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = TabSlotId.entries.associateWith { TabRunState(slot = it) }
    )

    init {
        applyProxyConfiguration(storage.proxyConfig.value)
    }

    fun getController(slot: TabSlotId): TabAutomationController = controllers.getValue(slot)

    fun selectTab(slot: TabSlotId) {
        _selectedTab.value = slot
    }

    fun togglePanelExpanded() {
        _isPanelExpanded.value = !_isPanelExpanded.value
    }

    fun setNavTab(tab: BottomNavTab) {
        _activeNavTab.value = tab
    }

    fun toggleZoomTab(slot: TabSlotId) {
        _zoomedTab.value = if (_zoomedTab.value == slot) null else slot
    }

    fun show4xGrid() {
        _zoomedTab.value = null
    }

    fun updatePassword(newPassword: String) {
        storage.setPassword(newPassword)
    }

    fun selectCountry(option: CountryOption) {
        storage.setCountry(option)
        controllers.values.forEach { it.setCountry(option) }
    }

    fun startOrStopTab(slot: TabSlotId) {
        val st = tabStates.value[slot] ?: return
        if (st.isRunning) {
            controllers.getValue(slot).stop()
        } else {
            val pw = password.value
            if (pw.length < 6) {
                _statusBanner.value = "Account Password must be at least 6 characters"
                return
            }
            controllers.getValue(slot).start(pw, country.value)
        }
    }

    fun startAllOrStopAll() {
        val anyRunning = tabStates.value.values.any { it.isRunning }
        if (anyRunning) {
            controllers.values.forEach { it.stop() }
        } else {
            val pw = password.value
            if (pw.length < 6) {
                _statusBanner.value = "Account Password must be at least 6 characters"
                return
            }
            val selectedCountry = country.value
            controllers.values.forEach { it.start(pw, selectedCountry) }
        }
    }

    fun wipeTab(slot: TabSlotId) {
        controllers.getValue(slot).wipe()
        _statusBanner.value = "Wiped session on ${slot.label}"
    }

    fun saveProxyConfig(config: ProxyConfig) {
        storage.setProxyConfig(config)
        applyProxyConfiguration(config)
        _statusBanner.value = if (config.isValid) {
            "Proxy active: ${config.host}:${config.port}"
        } else {
            "Proxy disabled (Direct connection)"
        }
    }

    private fun applyProxyConfiguration(config: ProxyConfig) {
        controllers.values.forEach { it.updateProxyConfig(config) }
        extensionManager.updateProxyConfig(config)

        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            runCatching {
                val controller = ProxyController.getInstance()
                if (config.isValid) {
                    val webKitProxy = WebKitProxyConfig.Builder()
                        .addProxyRule("${config.host}:${config.port}")
                        .build()
                    controller.setProxyOverride(webKitProxy, proxyExecutor) {}
                } else {
                    controller.clearProxyOverride(proxyExecutor) {}
                }
            }
        }
    }

    fun importExtension(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                extensionManager.importExtensionFromUri(uri)
            }
            result.onSuccess { ext ->
                _statusBanner.value = "Added extension: ${ext.name} v${ext.version}"
            }.onFailure { err ->
                _statusBanner.value = "Extension install failed: ${err.message ?: "Invalid archive"}"
            }
        }
    }

    fun toggleExtension(id: String, enabled: Boolean) {
        extensionManager.toggleExtension(id, enabled)
    }

    fun removeExtension(id: String) {
        extensionManager.removeExtension(id)
        _statusBanner.value = "Removed extension"
    }

    fun exportVaultToDownloads() {
        val accounts = savedAccounts.value
        if (accounts.isEmpty()) {
            _statusBanner.value = "Vault is empty — nothing to export"
            return
        }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                val bytes = XlsxExporter.buildAccountsXlsxBytes(accounts)
                XlsxExporter.saveToDownloads(getApplication(), bytes, "meta_vault.xlsx")
            }
            res.onSuccess { location ->
                _statusBanner.value = "Saved ${accounts.size} accounts to $location"
            }.onFailure { err ->
                _statusBanner.value = "Export failed: ${err.message}"
            }
        }
    }

    fun exportVaultToUri(uri: Uri) {
        val accounts = savedAccounts.value
        if (accounts.isEmpty()) {
            _statusBanner.value = "Vault is empty — nothing to export"
            return
        }
        viewModelScope.launch {
            val res = withContext(Dispatchers.IO) {
                val bytes = XlsxExporter.buildAccountsXlsxBytes(accounts)
                XlsxExporter.saveToUri(getApplication(), uri, bytes)
            }
            res.onSuccess {
                _statusBanner.value = "Exported ${accounts.size} accounts to XLSX"
            }.onFailure { err ->
                _statusBanner.value = "Export failed: ${err.message}"
            }
        }
    }

    fun deleteAccount(account: SavedAccount) {
        storage.deleteAccount(account)
    }

    fun deleteAllAccounts() {
        storage.deleteAllAccounts()
        _statusBanner.value = "Cleared all Vault credentials"
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun saveCopiedNotice(message: String) {
        _statusBanner.value = message
    }

    fun dismissBanner() {
        _statusBanner.value = null
    }

    private fun appendLog(entry: LogEntry) {
        val current = _logs.value
        val updated = if (current.size >= 160) {
            current.drop(current.size - 159) + entry
        } else {
            current + entry
        }
        _logs.value = updated
    }

    override fun onCleared() {
        super.onCleared()
        controllers.values.forEach { it.destroy() }
        proxyExecutor.shutdownNow()
    }
}
