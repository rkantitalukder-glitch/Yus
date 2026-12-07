package com.example.model

import androidx.compose.ui.graphics.Color
import com.example.ui.theme.Tab1Accent
import com.example.ui.theme.Tab2Accent
import com.example.ui.theme.Tab3Accent
import com.example.ui.theme.Tab4Accent

enum class TabSlotId(val index: Int, val label: String, val accentColor: Color) {
    T1(0, "T1", Tab1Accent),
    T2(1, "T2", Tab2Accent),
    T3(2, "T3", Tab3Accent),
    T4(3, "T4", Tab4Accent)
}

enum class CountryOption(
    val code: String,
    val displayName: String,
    val shortLabel: String,
    val flagEmoji: String,
    val dialCode: String
) {
    US("US", "United States", "US +1", "\uD83C\uDDFA\uD83C\uDDF8", "+1"),
    BD("BD", "Bangladesh", "BD +880", "\uD83C\uDDE7\uD83C\uDDE9", "+880"),
    CA("CA", "Canada", "CA +1", "\uD83C\uDDE8\uD83C\uDDE6", "+1"),
    JP("JP", "Japan", "JP +81", "\uD83C\uDDEF\uD83C\uDDF5", "+81");

    companion object {
        fun fromCode(code: String?): CountryOption {
            val upper = code?.trim()?.uppercase()
            return entries.firstOrNull { it.code == upper } ?: US
        }
    }
}

enum class BottomNavTab {
    RUNNER,
    EXTENSIONS,
    VAULT
}

data class LogEntry(
    val id: Long,
    val tabLabel: String,
    val timestamp: String,
    val step: String,
    val message: String
)

data class TabRunState(
    val slot: TabSlotId,
    val isRunning: Boolean = false,
    val currentStep: String = "Idle",
    val taskCount: Int = 0,
    val currentUrl: String = "about:blank",
    val isLoading: Boolean = false,
    val lastError: String? = null
)

data class SavedAccount(
    val phone: String,
    val password: String,
    val twoFaKey: String,
    val initialGmail: String = "",
    val email: String = "",
    val username: String = "",
    val country: String = "US",
    val createdAt: String = ""
) {
    val dedupKey: String get() = "$phone|$twoFaKey"
}

data class ContentScriptRule(
    val matches: List<String>,
    val excludeMatches: List<String>,
    val jsFiles: List<String>,
    val cssFiles: List<String>,
    val runAt: String,
    val allFrames: Boolean
)

data class InstalledExtension(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val enabled: Boolean,
    val manifestVersion: Int,
    val iconRelativePath: String?,
    val popupPage: String?,
    val optionsPage: String?,
    val backgroundScripts: List<String>,
    val backgroundIsModule: Boolean = false,
    val manifestJson: String = "{}",
    val contentScripts: List<ContentScriptRule>,
    val fileCount: Int,
    val totalBytes: Long,
    val installDirPath: String
) {
    val backgroundScript: String? get() = backgroundScripts.firstOrNull()
}

data class ProxyConfig(
    val enabled: Boolean = false,
    val host: String = "",
    val port: Int = 8080,
    val username: String = "",
    val password: String = ""
) {
    val isValid: Boolean get() = enabled && host.isNotBlank() && port in 1..65535
}
