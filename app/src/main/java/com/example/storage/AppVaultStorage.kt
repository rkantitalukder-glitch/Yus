package com.example.storage

import android.content.Context
import com.example.model.CountryOption
import com.example.model.ProxyConfig
import com.example.model.SavedAccount
import com.example.model.TabSlotId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class AppVaultStorage(context: Context) {
    private val prefs = context.getSharedPreferences("meta_auto_pro_vault", Context.MODE_PRIVATE)
    private val lock = Any()
    private val storageFile = File(context.filesDir, "vault_accounts.json")

    // Per-tab ephemeral chrome.storage.local keys
    private val perTabKeys = setOf(
        "state",
        "workerState",
        "workerStartTime",
        "currentTabId",
        "recentLogs",
        "tempMailSession"
    )
    private val tabMemoryStores = Array(4) { JSONObject() }

    private val _savedAccounts = MutableStateFlow<List<SavedAccount>>(emptyList())
    val savedAccounts: StateFlow<List<SavedAccount>> = _savedAccounts.asStateFlow()

    private val _password = MutableStateFlow("")
    val password: StateFlow<String> = _password.asStateFlow()

    private val _country = MutableStateFlow(CountryOption.US)
    val country: StateFlow<CountryOption> = _country.asStateFlow()

    private val _proxyConfig = MutableStateFlow(ProxyConfig())
    val proxyConfig: StateFlow<ProxyConfig> = _proxyConfig.asStateFlow()

    init {
        synchronized(lock) {
            _password.value = prefs.getString("accountPassword", "") ?: ""
            _country.value = CountryOption.fromCode(prefs.getString("selectedCountry", "US"))
            _proxyConfig.value = ProxyConfig(
                enabled = prefs.getBoolean("proxy_enabled", false),
                host = prefs.getString("proxy_host", "") ?: "",
                port = prefs.getInt("proxy_port", 8080),
                username = prefs.getString("proxy_user", "") ?: "",
                password = prefs.getString("proxy_pass", "") ?: ""
            )
            _savedAccounts.value = loadAccountsFromDisk()
        }
    }

    fun setPassword(newPassword: String) {
        synchronized(lock) {
            prefs.edit().putString("accountPassword", newPassword).apply()
            _password.value = newPassword
        }
    }

    fun setCountry(option: CountryOption) {
        synchronized(lock) {
            prefs.edit().putString("selectedCountry", option.code).apply()
            _country.value = option
        }
    }

    fun setProxyConfig(config: ProxyConfig) {
        synchronized(lock) {
            prefs.edit()
                .putBoolean("proxy_enabled", config.enabled)
                .putString("proxy_host", config.host.trim())
                .putInt("proxy_port", config.port)
                .putString("proxy_user", config.username)
                .putString("proxy_pass", config.password)
                .apply()
            _proxyConfig.value = config
        }
    }

    fun deleteAccount(account: SavedAccount) {
        synchronized(lock) {
            val updated = _savedAccounts.value.filterNot { it.dedupKey == account.dedupKey }
            saveAccountsToDisk(updated)
            _savedAccounts.value = updated
        }
    }

    fun deleteAllAccounts() {
        synchronized(lock) {
            saveAccountsToDisk(emptyList())
            prefs.edit().remove("latestCredentials").apply()
            _savedAccounts.value = emptyList()
        }
    }

    // --- Chrome Storage Local Bridge (thread-safe shared + per-tab isolation) ---

    fun chromeStorageGet(slot: TabSlotId, keysJson: String): String {
        synchronized(lock) {
            val result = JSONObject()
            val requestedKeys: List<String>? = if (keysJson.isBlank()) {
                null
            } else {
                runCatching {
                    val arr = JSONArray(keysJson)
                    (0 until arr.length()).map { arr.getString(it) }
                }.getOrNull()
            }

            fun putIfRequested(key: String, valueProvider: () -> Any?) {
                if (requestedKeys == null || requestedKeys.contains(key)) {
                    val v = valueProvider()
                    if (v != null) result.put(key, v)
                }
            }

            putIfRequested("accountPassword") { _password.value }
            putIfRequested("selectedCountry") { _country.value.code }
            putIfRequested("savedAccounts") { accountsToJsonArray(_savedAccounts.value) }
            putIfRequested("savedCredentials") { accountsToJsonArray(_savedAccounts.value) }
            putIfRequested("latestCredentials") {
                val raw = prefs.getString("latestCredentials", null)
                if (raw != null) runCatching { JSONObject(raw) }.getOrNull() else null
            }
            putIfRequested("recentGeneratedEmails") {
                val raw = prefs.getString("recentGeneratedEmails", null)
                if (raw != null) runCatching { JSONArray(raw) }.getOrNull() else JSONArray()
            }

            val tabStore = tabMemoryStores[slot.index]
            val tabKeys = tabStore.keys()
            while (tabKeys.hasNext()) {
                val k = tabKeys.next()
                if (requestedKeys == null || requestedKeys.contains(k)) {
                    result.put(k, tabStore.get(k))
                }
            }
            return result.toString()
        }
    }

    fun chromeStorageSet(slot: TabSlotId, itemsJson: String) {
        synchronized(lock) {
            val obj = runCatching { JSONObject(itemsJson) }.getOrNull() ?: return
            val keys = obj.keys()
            val tabStore = tabMemoryStores[slot.index]
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.get(k)
                when (k) {
                    "accountPassword" -> {
                        val pw = v.toString()
                        if (pw.isNotBlank()) {
                            prefs.edit().putString("accountPassword", pw).apply()
                            _password.value = pw
                        }
                    }
                    "selectedCountry" -> {
                        val opt = CountryOption.fromCode(v.toString())
                        prefs.edit().putString("selectedCountry", opt.code).apply()
                        _country.value = opt
                    }
                    "savedAccounts", "savedCredentials" -> {
                        if (v is JSONArray) {
                            val incoming = jsonArrayToAccounts(v)
                            val merged = mergeAccounts(_savedAccounts.value, incoming)
                            saveAccountsToDisk(merged)
                            _savedAccounts.value = merged
                        }
                    }
                    "latestCredentials" -> {
                        prefs.edit().putString("latestCredentials", v.toString()).apply()
                    }
                    "recentGeneratedEmails" -> {
                        prefs.edit().putString("recentGeneratedEmails", v.toString()).apply()
                    }
                    in perTabKeys -> {
                        tabStore.put(k, v)
                    }
                    else -> {
                        tabStore.put(k, v)
                    }
                }
            }
        }
    }

    fun chromeStorageRemove(slot: TabSlotId, keysJson: String) {
        synchronized(lock) {
            val arr = runCatching { JSONArray(keysJson) }.getOrNull() ?: return
            val tabStore = tabMemoryStores[slot.index]
            var deletedVault = false
            for (i in 0 until arr.length()) {
                val k = arr.getString(i)
                when (k) {
                    "savedAccounts", "savedCredentials" -> deletedVault = true
                    "latestCredentials" -> prefs.edit().remove("latestCredentials").apply()
                    "recentGeneratedEmails" -> prefs.edit().remove("recentGeneratedEmails").apply()
                    else -> tabStore.remove(k)
                }
            }
            if (deletedVault) {
                saveAccountsToDisk(emptyList())
                _savedAccounts.value = emptyList()
            }
        }
    }

    private fun mergeAccounts(existing: List<SavedAccount>, incoming: List<SavedAccount>): List<SavedAccount> {
        val map = LinkedHashMap<String, SavedAccount>()
        for (item in existing) map[item.dedupKey] = item
        for (item in incoming) {
            if (item.phone.isNotBlank() && item.twoFaKey.isNotBlank()) {
                map[item.dedupKey] = item
            }
        }
        return map.values.toList()
    }

    private fun loadAccountsFromDisk(): List<SavedAccount> {
        if (!storageFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(storageFile.readText(Charsets.UTF_8))
            jsonArrayToAccounts(arr)
        }.getOrDefault(emptyList())
    }

    private fun saveAccountsToDisk(list: List<SavedAccount>) {
        runCatching {
            val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
            tmp.writeText(accountsToJsonArray(list).toString(), Charsets.UTF_8)
            tmp.renameTo(storageFile)
        }
    }

    private fun accountsToJsonArray(list: List<SavedAccount>): JSONArray {
        val arr = JSONArray()
        for (acc in list) {
            arr.put(JSONObject().apply {
                put("phone", acc.phone)
                put("password", acc.password)
                put("twoFaKey", acc.twoFaKey)
                put("initialGmail", acc.initialGmail)
                put("email", acc.email)
                put("username", acc.username)
                put("country", acc.country)
                put("createdAt", acc.createdAt)
            })
        }
        return arr
    }

    private fun jsonArrayToAccounts(arr: JSONArray): List<SavedAccount> {
        val out = ArrayList<SavedAccount>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val phone = o.optString("phone", "")
            val twoFaKey = o.optString("twoFaKey", o.optString("secret2fa", ""))
            if (phone.isBlank() || twoFaKey.isBlank()) continue
            out.add(
                SavedAccount(
                    phone = phone,
                    password = o.optString("password", ""),
                    twoFaKey = twoFaKey,
                    initialGmail = o.optString("initialGmail", o.optString("gmail", "")),
                    email = o.optString("email", o.optString("tempMail", "")),
                    username = o.optString("username", ""),
                    country = o.optString("country", "US"),
                    createdAt = o.optString("createdAt", "")
                )
            )
        }
        return out
    }
}
