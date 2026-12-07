package com.example.engine

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.extensions.ExtensionManager
import com.example.model.CountryOption
import com.example.model.LogEntry
import com.example.model.ProxyConfig
import com.example.model.TabRunState
import com.example.model.TabSlotId
import com.example.storage.AppVaultStorage
import com.example.util.XlsxExporter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class TabAutomationController(
    private val context: Context,
    val slot: TabSlotId,
    private val storage: AppVaultStorage,
    private val extensionManager: ExtensionManager,
    private val onLog: (LogEntry) -> Unit
) {
    companion object {
        private const val ENGINE_HOST = "app-engine.local"
        private const val ENGINE_URL = "https://$ENGINE_HOST/engine.html"
        private const val DEFAULT_CHROME_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private val BLOCKED_MEDIA_EXTENSIONS = listOf(
            ".mp4", ".webm", ".m3u8", ".mp3", ".wav", ".ogg", ".flac", ".avi", ".mov"
        )
        private val logIdGen = AtomicLong(1000L)

        fun ensureWebViewCacheDirs(context: Context) {
            synchronized(this) {
                runCatching {
                    val base = File(context.cacheDir, "WebView")
                    val profiles = listOf(
                        "Default",
                        "tab_profile_1",
                        "tab_profile_2",
                        "tab_profile_3",
                        "tab_profile_4"
                    )
                    for (prof in profiles) {
                        File(base, "$prof/HTTP Cache/Code Cache/js").mkdirs()
                        File(base, "$prof/HTTP Cache/Code Cache/wasm").mkdirs()
                        File(base, "$prof/HTTP Cache/Cache_Data").mkdirs()
                    }
                }
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool()

    private val _state = MutableStateFlow(TabRunState(slot = slot))
    val state: StateFlow<TabRunState> = _state.asStateFlow()

    @Volatile
    private var currentProxy: ProxyConfig = storage.proxyConfig.value

    @Volatile
    private var blockMediaDnr: Boolean = false

    @Volatile
    private var pageUrl: String = "about:blank"

    @Volatile
    private var expectedNavUrl: String = "about:blank"

    @Volatile
    private var lastClearBrowsingMs: Long = 0L

    @Volatile
    private var pageTitle: String = ""

    @Volatile
    private var pageLoadingStatus: String = "complete"

    @Volatile
    private var engineReady: Boolean = false

    @Volatile
    private var destroyed: Boolean = false

    private val virtualTabCounter = AtomicInteger(1)

    @Volatile
    private var virtualTabId: Int = (slot.index + 1) * 1000 + 1

    private var webProfile: Profile? = null

    @Volatile
    var pageWebView: WebView
        private set

    @Volatile
    private var engineWebView: WebView

    private val pendingScriptExecutions = ConcurrentHashMap<String, String>() // execId -> bridgeCallId
    private val pendingRuntimeCallbacks = ConcurrentHashMap<String, (String) -> Unit>()
    private val pendingEngineCommands = mutableListOf<String>()

    init {
        ensureWebViewCacheDirs(context)
        pageWebView = createPageWebView()
        engineWebView = createEngineWebView()
        extensionManager.registerPageWebView(slot.index, pageWebView)
        loadEngine(delayMs = slot.index * 90L)
    }

    fun updateProxyConfig(config: ProxyConfig) {
        currentProxy = config
    }

    private fun resolveProfileIfSupported(): Profile? {
        if (webProfile != null) return webProfile
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            runCatching {
                val store = ProfileStore.getInstance()
                val profileName = "tab_profile_${slot.index + 1}"
                webProfile = store.getOrCreateProfile(profileName)
            }
        }
        return webProfile
    }

    private fun tabCookieManager(): CookieManager {
        val prof = resolveProfileIfSupported()
        if (prof != null) {
            return runCatching { prof.cookieManager }.getOrElse { CookieManager.getInstance() }
        }
        return CookieManager.getInstance()
    }

    private fun tabWebStorage(): WebStorage {
        val prof = resolveProfileIfSupported()
        if (prof != null) {
            return runCatching { prof.webStorage }.getOrElse { WebStorage.getInstance() }
        }
        return WebStorage.getInstance()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createPageWebView(): WebView {
        ensureWebViewCacheDirs(context)
        val wv = WebView(context)
        resolveProfileIfSupported()?.let { profile ->
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                runCatching { WebViewCompat.setProfile(wv, profile.name) }
            }
        }

        wv.setBackgroundColor(android.graphics.Color.parseColor("#0A0E17"))
        wv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(false)
            // Strict requirement: disable zoom inside WebViews
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = true
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = DEFAULT_CHROME_UA
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.OFF_SCREEN_PRERASTER)) {
            runCatching { WebSettingsCompat.setOffscreenPreRaster(wv.settings, false) }
        }

        val cm = tabCookieManager()
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(wv, true)

        wv.addJavascriptInterface(extensionManager.PageExtensionJsBridge { pageWebView }, "__AndroidExtBridge")
        wv.addJavascriptInterface(PageExecBridge(), "__MetaExecBridge")

        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                extensionManager.shouldInterceptExtensionRequest(request)?.let { return it }

                if (blockMediaDnr) {
                    val u = request?.url?.toString()?.lowercase(Locale.ROOT) ?: ""
                    val pathOnly = u.substringBefore('?')
                    if (BLOCKED_MEDIA_EXTENSIONS.any { pathOnly.endsWith(it) }) {
                        return WebResourceResponse(
                            "text/plain",
                            "utf-8",
                            204,
                            "No Content",
                            emptyMap(),
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                }

                extensionManager.maybeInterceptIframeContentScripts(request, tabIndex = slot.index) { targetUrl ->
                    tabCookieManager().getCookie(targetUrl)
                }?.let { return it }

                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                val targetUrl = url ?: "about:blank"
                if (targetUrl == "about:blank" && expectedNavUrl.startsWith("http")) {
                    return
                }
                pageUrl = targetUrl
                pageLoadingStatus = "loading"
                extensionManager.updatePageUrl(slot.index, targetUrl)
                _state.value = _state.value.copy(
                    currentUrl = targetUrl,
                    isLoading = true
                )
                if (view != null) {
                    extensionManager.injectMatchingContentScripts(view, targetUrl, "document_start", tabIndex = slot.index)
                }
                notifyEngineTabUpdated(
                    changeInfo = JSONObject().apply {
                        put("status", "loading")
                        put("url", targetUrl)
                    }
                )
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val targetUrl = url ?: pageUrl
                if (targetUrl == "about:blank" && expectedNavUrl.startsWith("http")) {
                    return
                }
                pageUrl = targetUrl
                pageLoadingStatus = "complete"
                pageTitle = view?.title ?: ""
                extensionManager.updatePageUrl(slot.index, targetUrl)
                _state.value = _state.value.copy(
                    currentUrl = targetUrl,
                    isLoading = false
                )
                if (view != null) {
                    extensionManager.injectMatchingContentScripts(view, targetUrl, "document_idle", tabIndex = slot.index)
                }
                notifyEngineTabUpdated(
                    changeInfo = JSONObject().apply {
                        put("status", "complete")
                        put("url", targetUrl)
                    }
                )
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                if (!url.isNullOrBlank() && url != pageUrl) {
                    if (url == "about:blank" && expectedNavUrl.startsWith("http")) {
                        return
                    }
                    pageUrl = url
                    extensionManager.updatePageUrl(slot.index, url)
                    _state.value = _state.value.copy(currentUrl = url)
                    notifyEngineTabUpdated(
                        changeInfo = JSONObject().apply {
                            put("url", url)
                        }
                    )
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    val desc = error?.description?.toString() ?: "Page load error"
                    _state.value = _state.value.copy(isLoading = false, lastError = desc)
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                if (destroyed) return true
                emitLog("Recovery", "WebView renderer restarted; recovering tab ${slot.label}...")
                mainHandler.post {
                    runCatching {
                        val parent = pageWebView.parent as? ViewGroup
                        val index = parent?.indexOfChild(pageWebView) ?: -1
                        parent?.removeView(pageWebView)
                        pageWebView.destroy()
                        pageWebView = createPageWebView()
                        extensionManager.registerPageWebView(slot.index, pageWebView)
                        if (parent != null && index >= 0) {
                            parent.addView(pageWebView, index)
                        }
                        if (pageUrl.startsWith("http")) {
                            pageWebView.loadUrl(pageUrl)
                        }
                    }
                }
                return true
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                super.onReceivedTitle(view, title)
                pageTitle = title ?: ""
            }

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                super.onProgressChanged(view, newProgress)
                if (newProgress >= 100 && pageLoadingStatus != "complete") {
                    pageLoadingStatus = "complete"
                    _state.value = _state.value.copy(isLoading = false)
                }
            }
        }

        return wv
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createEngineWebView(): WebView {
        ensureWebViewCacheDirs(context)
        val wv = WebView(context.applicationContext)
        resolveProfileIfSupported()?.let { profile ->
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                runCatching { WebViewCompat.setProfile(wv, profile.name) }
            }
        }
        wv.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            allowFileAccess = false
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setSupportZoom(false)
        }
        wv.addJavascriptInterface(AndroidEngineBridge(), "AndroidEngineBridge")
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                if (!uri.host.equals(ENGINE_HOST, ignoreCase = true)) {
                    return null
                }
                val rel = uri.path?.trimStart('/') ?: "engine.html"
                val assetPath = "extension/$rel"
                return runCatching {
                    val stream = context.assets.open(assetPath)
                    val mime = guessEngineAssetMime(rel)
                    val encoding = if (mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json")) {
                        "utf-8"
                    } else {
                        null
                    }
                    val headers = mapOf(
                        "Access-Control-Allow-Origin" to "*",
                        "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
                        "Access-Control-Allow-Headers" to "*"
                    )
                    WebResourceResponse(mime, encoding, 200, "OK", headers, stream)
                }.getOrElse {
                    WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (url == ENGINE_URL) {
                    engineReady = true
                    flushPendingEngineCommands()
                    syncStateFromEngine()
                }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?
            ): Boolean {
                if (destroyed) return true
                mainHandler.post {
                    runCatching {
                        engineWebView.destroy()
                        engineReady = false
                        engineWebView = createEngineWebView()
                        loadEngine()
                    }
                }
                return true
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                return true
            }
        }
        return wv
    }

    private fun loadEngine(delayMs: Long = 0L) {
        val loadRunnable = Runnable {
            if (!destroyed) {
                engineWebView.loadUrl(ENGINE_URL)
            }
        }
        if (delayMs > 0L) {
            mainHandler.postDelayed(loadRunnable, delayMs)
        } else {
            mainHandler.post(loadRunnable)
        }
    }

    private fun flushPendingEngineCommands() {
        val commands: List<String>
        synchronized(pendingEngineCommands) {
            commands = pendingEngineCommands.toList()
            pendingEngineCommands.clear()
        }
        for (js in commands) {
            engineWebView.evaluateJavascript(js, null)
        }
    }

    private fun evalInEngine(js: String) {
        mainHandler.post {
            if (destroyed) return@post
            if (engineReady) {
                engineWebView.evaluateJavascript(js, null)
            } else {
                synchronized(pendingEngineCommands) {
                    pendingEngineCommands.add(js)
                }
            }
        }
    }

    private fun resolveBridgeCall(callId: String, ok: Boolean, payloadJson: String) {
        val b64 = Base64.encodeToString(payloadJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val okLiteral = if (ok) "true" else "false"
        val js = "if (window.__resolveBridgeCall) window.__resolveBridgeCall('$callId', $okLiteral, atob('$b64'));"
        evalInEngine(js)
    }

    private fun sendEngineRuntimeMessage(message: JSONObject, onResult: ((String) -> Unit)? = null) {
        val cbId = if (onResult != null) "rt_" + UUID.randomUUID().toString().take(8) else ""
        if (onResult != null) {
            pendingRuntimeCallbacks[cbId] = onResult
        }
        val b64 = Base64.encodeToString(message.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val js = "if (window.__triggerRuntimeMessage) window.__triggerRuntimeMessage(atob('$b64'), '$cbId');"
        evalInEngine(js)
    }

    fun start(password: String, country: CountryOption) {
        if (password.length < 6) {
            _state.value = _state.value.copy(lastError = "Password must be at least 6 characters")
            emitLog("Config", "Cannot start ${slot.label}: password must be at least 6 chars")
            return
        }
        storage.setPassword(password)
        storage.setCountry(country)
        _state.value = _state.value.copy(
            isRunning = true,
            currentStep = "Starting",
            lastError = null
        )
        emitLog("Start", "Starting automation on ${slot.label} (${country.shortLabel})")

        val msg = JSONObject().apply {
            put("action", "start")
            put("password", password)
            put("country", country.code)
        }
        sendEngineRuntimeMessage(msg) { respJson ->
            runCatching {
                val obj = JSONObject(respJson)
                if (!obj.optBoolean("ok", true)) {
                    val err = obj.optString("error", "Start failed")
                    _state.value = _state.value.copy(isRunning = false, lastError = err, currentStep = "Idle")
                    emitLog("Error", err)
                }
            }
        }
    }

    fun stop() {
        _state.value = _state.value.copy(
            isRunning = false,
            currentStep = "Idle"
        )
        val msg = JSONObject().apply { put("action", "stop") }
        sendEngineRuntimeMessage(msg)
        emitLog("Stop", "Stopped ${slot.label}")
    }

    fun setCountry(country: CountryOption) {
        val msg = JSONObject().apply {
            put("action", "setCountry")
            put("country", country.code)
        }
        sendEngineRuntimeMessage(msg)
    }

    fun wipe() {
        if (_state.value.isRunning) {
            stop()
        }
        _state.value = _state.value.copy(
            isRunning = false,
            currentStep = "Idle",
            currentUrl = "about:blank",
            isLoading = false,
            lastError = null
        )
        mainHandler.post {
            if (destroyed) return@post
            runCatching {
                pageWebView.stopLoading()
                val hasIsolatedProfile = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) && webProfile != null
                pageWebView.clearCache(hasIsolatedProfile)
                ensureWebViewCacheDirs(context)
                pageWebView.clearHistory()
                pageWebView.clearFormData()
                if (hasIsolatedProfile) {
                    tabCookieManager().removeAllCookies {
                        runCatching { tabCookieManager().flush() }
                    }
                    tabWebStorage().deleteAllData()
                } else {
                    clearCookiesForDomains(listOf("meta.com", "facebook.com", "instagram.com", "muse.ai", "tempmail.plus"))
                    pageWebView.evaluateJavascript(
                        "try{localStorage.clear();sessionStorage.clear();}catch(e){}",
                        null
                    )
                }
                virtualTabId = (slot.index + 1) * 1000 + virtualTabCounter.incrementAndGet()
                expectedNavUrl = "about:blank"
                pageUrl = "about:blank"
                pageTitle = ""
                pageLoadingStatus = "complete"
                extensionManager.updatePageUrl(slot.index, "about:blank")
                pageWebView.loadUrl("about:blank")
            }
        }
        emitLog("Wipe", "Cleared session & cookies on ${slot.label}")
    }

    private fun syncStateFromEngine() {
        sendEngineRuntimeMessage(JSONObject().apply { put("action", "getState") }) { respJson ->
            runCatching {
                val obj = JSONObject(respJson)
                val st = obj.optJSONObject("state") ?: return@runCatching
                val step = formatStepLabel(st.optString("currentStep", "idle"))
                val running = st.optBoolean("isRunning", false)
                val count = st.optInt("taskCount", _state.value.taskCount)
                _state.value = _state.value.copy(
                    isRunning = running,
                    currentStep = if (running) step else "Idle",
                    taskCount = count
                )
            }
        }
    }

    private fun notifyEngineTabUpdated(changeInfo: JSONObject) {
        val tabJson = buildTabJson(virtualTabId)
        val cB64 = Base64.encodeToString(changeInfo.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val tB64 = Base64.encodeToString(tabJson.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        evalInEngine("if (window.__onTabUpdated) window.__onTabUpdated($virtualTabId, atob('$cB64'), atob('$tB64'));")
    }

    private fun buildTabJson(tabId: Int): JSONObject {
        return JSONObject().apply {
            put("id", tabId)
            put("windowId", slot.index + 1)
            put("index", 0)
            put("active", true)
            put("highlighted", true)
            put("url", pageUrl)
            put("title", pageTitle)
            put("status", pageLoadingStatus)
        }
    }

    private fun emitLog(step: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        onLog(
            LogEntry(
                id = logIdGen.incrementAndGet(),
                tabLabel = slot.label,
                timestamp = ts,
                step = step,
                message = message
            )
        )
    }

    private fun formatStepLabel(raw: String): String {
        val clean = raw.trim()
        if (clean.isBlank() || clean.equals("idle", ignoreCase = true)) return "Idle"
        return clean.replace('_', ' ')
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { w ->
                w.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
            }
            .take(36)
    }

    private fun clearCookiesForDomains(domains: List<String>) {
        val cm = tabCookieManager()
        val urls = domains.flatMap { listOf("https://$it", "https://www.$it", "https://m.$it") }
        for (u in urls) {
            val raw = cm.getCookie(u) ?: continue
            val pairs = raw.split(";")
            for (pair in pairs) {
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val name = pair.substring(0, eq).trim()
                    if (name.isNotBlank()) {
                        cm.setCookie(u, "$name=; Max-Age=0; Path=/")
                        val host = android.net.Uri.parse(u).host ?: ""
                        if (host.isNotBlank()) {
                            cm.setCookie(u, "$name=; Domain=$host; Max-Age=0; Path=/")
                        }
                    }
                }
            }
        }
        cm.flush()
    }

    private fun performHttpFetch(url: String, method: String, headersJson: String, body: String): String {
        return runCatching {
            val builder = OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .followRedirects(true)

            val proxy = currentProxy
            if (proxy.isValid) {
                builder.proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(proxy.host, proxy.port)))
                if (proxy.username.isNotBlank()) {
                    builder.proxyAuthenticator { _, response ->
                        val cred = Credentials.basic(proxy.username, proxy.password)
                        response.request.newBuilder().header("Proxy-Authorization", cred).build()
                    }
                }
            }

            val client = builder.build()
            val reqBuilder = Request.Builder().url(url)
            val hObj = runCatching { JSONObject(headersJson) }.getOrNull()
            var contentTypeStr = "application/json"
            if (hObj != null) {
                val keys = hObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = hObj.optString(k, "")
                    reqBuilder.header(k, v)
                    if (k.equals("Content-Type", ignoreCase = true)) {
                        contentTypeStr = v
                    }
                }
            }
            if (method == "POST" || method == "PUT" || method == "PATCH") {
                reqBuilder.method(method, body.toRequestBody(contentTypeStr.toMediaTypeOrNull()))
            } else if (method == "DELETE") {
                if (body.isNotEmpty()) {
                    reqBuilder.delete(body.toRequestBody(contentTypeStr.toMediaTypeOrNull()))
                } else {
                    reqBuilder.delete()
                }
            } else {
                reqBuilder.method(method, null)
            }

            client.newCall(reqBuilder.build()).execute().use { resp ->
                val respHeaders = JSONObject()
                for (name in resp.headers.names()) {
                    respHeaders.put(name, resp.headers[name] ?: "")
                }
                val respBody = resp.body?.string() ?: ""
                JSONObject().apply {
                    put("status", resp.code)
                    put("statusText", resp.message)
                    put("headers", respHeaders)
                    put("bodyText", respBody)
                }.toString()
            }
        }.getOrElse { err ->
            JSONObject().apply {
                put("status", 500)
                put("statusText", err.message ?: "Network error")
                put("headers", JSONObject())
                put("bodyText", "")
            }.toString()
        }
    }

    private fun guessEngineAssetMime(relPath: String): String {
        val lower = relPath.lowercase(Locale.ROOT)
        return when {
            lower.endsWith(".html") -> "text/html"
            lower.endsWith(".js") -> "application/javascript"
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            else -> "application/octet-stream"
        }
    }

    fun destroy() {
        destroyed = true
        extensionManager.unregisterPageWebView(slot.index)
        mainHandler.post {
            runCatching { engineWebView.destroy() }
            runCatching { pageWebView.destroy() }
        }
    }

    inner class PageExecBridge {
        @JavascriptInterface
        fun onResult(execId: String, payloadJson: String) {
            val callId = pendingScriptExecutions.remove(execId) ?: return
            resolveBridgeCall(callId, true, payloadJson)
        }
    }

    inner class AndroidEngineBridge {
        @JavascriptInterface
        fun onRuntimeEvent(payloadJson: String) {
            runCatching {
                val obj = JSONObject(payloadJson)
                when (obj.optString("type")) {
                    "log" -> {
                        val msg = obj.optString("message", obj.optString("msg", ""))
                        val st = obj.optJSONObject("state")
                        val step = st?.optString("currentStep", _state.value.currentStep)
                            ?: _state.value.currentStep
                        if (msg.isNotBlank()) {
                            emitLog(formatStepLabel(step), msg)
                        }
                    }
                    "step" -> {
                        val name = formatStepLabel(obj.optString("name", "idle"))
                        _state.value = _state.value.copy(
                            currentStep = if (_state.value.isRunning) name else "Idle"
                        )
                    }
                    "count" -> {
                        val count = obj.optInt("val", _state.value.taskCount)
                        _state.value = _state.value.copy(taskCount = count)
                    }
                    "stateUpdate" -> {
                        val st = obj.optJSONObject("state") ?: return@runCatching
                        val running = st.optBoolean("isRunning", _state.value.isRunning)
                        val count = st.optInt("taskCount", _state.value.taskCount)
                        val step = formatStepLabel(st.optString("currentStep", "idle"))
                        _state.value = _state.value.copy(
                            isRunning = running,
                            taskCount = count,
                            currentStep = if (running) step else "Idle"
                        )
                    }
                }
            }
        }

        @JavascriptInterface
        fun onRuntimeMessageResponse(cbId: String, respJson: String) {
            pendingRuntimeCallbacks.remove(cbId)?.invoke(respJson)
        }

        @JavascriptInterface
        fun httpFetch(callId: String, url: String, method: String, headersJson: String, body: String) {
            ioExecutor.execute {
                val payload = performHttpFetch(url, method, headersJson, body)
                resolveBridgeCall(callId, true, payload)
            }
        }

        @JavascriptInterface
        fun storageGet(keysJson: String): String {
            return storage.chromeStorageGet(slot, keysJson)
        }

        @JavascriptInterface
        fun storageSet(itemsJson: String) {
            storage.chromeStorageSet(slot, itemsJson)
        }

        @JavascriptInterface
        fun storageRemove(keysJson: String) {
            storage.chromeStorageRemove(slot, keysJson)
        }

        @JavascriptInterface
        fun tabsGet(tabId: Int): String {
            return if (tabId == virtualTabId || tabId <= 0) {
                buildTabJson(virtualTabId).toString()
            } else {
                // Keep automation anchored to this slot's WebView if stale id queried
                buildTabJson(virtualTabId).toString()
            }
        }

        @JavascriptInterface
        fun tabsQuery(queryInfoJson: String): String {
            val arr = JSONArray()
            arr.put(buildTabJson(virtualTabId))
            return arr.toString()
        }

        @JavascriptInterface
        fun tabsUpdate(callId: String, tabId: Int, updatePropsJson: String) {
            val props = runCatching { JSONObject(updatePropsJson) }.getOrDefault(JSONObject())
            val newUrl = props.optString("url", "")
            mainHandler.post {
                if (destroyed) {
                    resolveBridgeCall(callId, true, buildTabJson(virtualTabId).toString())
                    return@post
                }
                if (newUrl.isNotBlank()) {
                    expectedNavUrl = newUrl
                    pageUrl = newUrl
                    pageLoadingStatus = "loading"
                    extensionManager.updatePageUrl(slot.index, newUrl)
                    _state.value = _state.value.copy(currentUrl = newUrl, isLoading = true)
                    pageWebView.stopLoading()
                    pageWebView.loadUrl(newUrl)
                }
                resolveBridgeCall(callId, true, buildTabJson(virtualTabId).toString())
            }
        }

        @JavascriptInterface
        fun tabsCreate(callId: String, createPropsJson: String) {
            val props = runCatching { JSONObject(createPropsJson) }.getOrDefault(JSONObject())
            val newUrl = props.optString("url", "about:blank").ifBlank { "about:blank" }
            val newId = (slot.index + 1) * 1000 + virtualTabCounter.incrementAndGet()
            virtualTabId = newId
            mainHandler.post {
                if (!destroyed) {
                    expectedNavUrl = newUrl
                    pageUrl = newUrl
                    pageTitle = ""
                    pageLoadingStatus = if (newUrl == "about:blank") "complete" else "loading"
                    extensionManager.updatePageUrl(slot.index, newUrl)
                    _state.value = _state.value.copy(
                        currentUrl = newUrl,
                        isLoading = newUrl != "about:blank"
                    )
                    pageWebView.stopLoading()
                    pageWebView.loadUrl(newUrl)
                }
                resolveBridgeCall(callId, true, buildTabJson(newId).toString())
            }
        }

        @JavascriptInterface
        fun tabsRemove(tabId: Int) {
            // Virtual tab cleanup handled smoothly; physical pageWebView stays mounted in 2x2 grid
        }

        @JavascriptInterface
        fun tabsReload(callId: String, tabId: Int) {
            mainHandler.post {
                if (!destroyed) {
                    pageLoadingStatus = "loading"
                    _state.value = _state.value.copy(isLoading = true)
                    pageWebView.reload()
                }
                resolveBridgeCall(callId, true, buildTabJson(virtualTabId).toString())
            }
        }

        @JavascriptInterface
        fun executeScript(
            callId: String,
            tabId: Int,
            allFrames: Boolean,
            frameIdsJson: String,
            funcStr: String,
            argsJson: String
        ) {
            val execId = "ex_" + UUID.randomUUID().toString().replace("-", "").take(10)
            pendingScriptExecutions[execId] = callId

            // Timeout protection if page navigates mid-execution
            mainHandler.postDelayed({
                val timedOutCallId = pendingScriptExecutions.remove(execId)
                if (timedOutCallId != null) {
                    resolveBridgeCall(timedOutCallId, true, "[{\"frameId\":0,\"result\":null}]")
                }
            }, 8500L)

            val allFramesLiteral = if (allFrames) "true" else "false"
            val wrapperJs = """
                (function() {
                  var __execId = '$execId';
                  var __args = $argsJson;
                  var __fn = ($funcStr);
                  (async function() {
                    var results = [];
                    try {
                      var res = await __fn.apply(null, __args);
                      results.push({ frameId: 0, result: res === undefined ? null : res });
                    } catch (e) {
                      results.push({ frameId: 0, result: null, error: String(e && e.message ? e.message : e) });
                    }
                    if ($allFramesLiteral) {
                      try {
                        var iframes = document.querySelectorAll('iframe');
                        for (var i = 0; i < iframes.length; i++) {
                          try {
                            var cw = iframes[i].contentWindow;
                            if (!cw || !cw.document) continue;
                            var subRes = await cw.Function('fn', 'args', 'return fn.apply(null, args);')(__fn, __args);
                            results.push({ frameId: i + 1, result: subRes === undefined ? null : subRes });
                          } catch (_) {}
                        }
                      } catch (_) {}
                    }
                    if (window.__MetaExecBridge) {
                      window.__MetaExecBridge.onResult(__execId, JSON.stringify(results));
                    }
                  })();
                })();
            """.trimIndent()

            mainHandler.post {
                if (destroyed) {
                    pendingScriptExecutions.remove(execId)
                    resolveBridgeCall(callId, true, "[{\"frameId\":0,\"result\":null}]")
                    return@post
                }
                pageWebView.evaluateJavascript(wrapperJs, null)
            }
        }

        @JavascriptInterface
        fun cookiesGetAll(callId: String, detailsJson: String) {
            mainHandler.post {
                val out = JSONArray()
                val details = runCatching { JSONObject(detailsJson) }.getOrDefault(JSONObject())
                val domainFilter = details.optString("domain", "").trimStart('.').lowercase(Locale.ROOT)
                val urlFilter = details.optString("url", "")
                val targetUrls = if (urlFilter.isNotBlank()) {
                    listOf(urlFilter)
                } else if (domainFilter.isNotBlank()) {
                    listOf("https://$domainFilter", "https://www.$domainFilter", "https://m.$domainFilter", "https://accountscenter.$domainFilter")
                } else {
                    listOf(pageUrl).filter { it.startsWith("http") }
                }
                val cm = tabCookieManager()
                val seen = HashSet<String>()
                for (u in targetUrls) {
                    val raw = cm.getCookie(u) ?: continue
                    val host = runCatching { android.net.Uri.parse(u).host ?: domainFilter }.getOrDefault(domainFilter)
                    for (pair in raw.split(";")) {
                        val eq = pair.indexOf('=')
                        if (eq > 0) {
                            val name = pair.substring(0, eq).trim()
                            val value = pair.substring(eq + 1).trim()
                            if (name.isNotBlank() && seen.add("$host|$name")) {
                                out.put(JSONObject().apply {
                                    put("name", name)
                                    put("value", value)
                                    put("domain", host)
                                    put("path", "/")
                                    put("secure", true)
                                })
                            }
                        }
                    }
                }
                resolveBridgeCall(callId, true, out.toString())
            }
        }

        @JavascriptInterface
        fun cookiesRemove(callId: String, detailsJson: String) {
            mainHandler.post {
                val details = runCatching { JSONObject(detailsJson) }.getOrDefault(JSONObject())
                val url = details.optString("url", "")
                val name = details.optString("name", "")
                if (url.isNotBlank() && name.isNotBlank()) {
                    val cm = tabCookieManager()
                    cm.setCookie(url, "$name=; Max-Age=0; Path=/")
                    val host = runCatching { android.net.Uri.parse(url).host ?: "" }.getOrDefault("")
                    if (host.isNotBlank()) {
                        cm.setCookie(url, "$name=; Domain=$host; Max-Age=0; Path=/")
                    }
                    cm.flush()
                }
                resolveBridgeCall(callId, true, "{}")
            }
        }

        @JavascriptInterface
        fun clearBrowsingData(callId: String, optionsJson: String, dataToRemoveJson: String) {
            mainHandler.post {
                if (destroyed) {
                    resolveBridgeCall(callId, true, "{}")
                    return@post
                }
                val now = System.currentTimeMillis()
                val alreadyClearedRecently = (now - lastClearBrowsingMs) < 600L
                lastClearBrowsingMs = now

                val resolved = AtomicBoolean(false)
                fun finishClear() {
                    if (resolved.compareAndSet(false, true)) {
                        resolveBridgeCall(callId, true, "{}")
                    }
                }

                if (alreadyClearedRecently) {
                    finishClear()
                    return@post
                }

                mainHandler.postDelayed({ finishClear() }, 900L)

                runCatching {
                    val hasIsolatedProfile = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) && webProfile != null
                    pageWebView.clearCache(hasIsolatedProfile)
                    ensureWebViewCacheDirs(context)
                    pageWebView.evaluateJavascript(
                        "try{localStorage.clear();sessionStorage.clear();}catch(e){}",
                        null
                    )
                    if (hasIsolatedProfile) {
                        tabWebStorage().deleteAllData()
                        tabCookieManager().removeAllCookies {
                            runCatching { tabCookieManager().flush() }
                            finishClear()
                        }
                    } else {
                        val opts = runCatching { JSONObject(optionsJson) }.getOrDefault(JSONObject())
                        val originsArr = opts.optJSONArray("origins")
                        val domains = mutableListOf<String>()
                        if (originsArr != null) {
                            for (i in 0 until originsArr.length()) {
                                val host = runCatching { android.net.Uri.parse(originsArr.getString(i)).host }.getOrNull()
                                if (!host.isNullOrBlank()) domains.add(host)
                            }
                        }
                        if (domains.isEmpty()) {
                            domains.addAll(listOf("meta.com", "facebook.com", "instagram.com", "muse.ai", "tempmail.plus"))
                        }
                        clearCookiesForDomains(domains)
                        finishClear()
                    }
                }.onFailure {
                    finishClear()
                }
            }
        }

        @JavascriptInterface
        fun downloadFile(callId: String, optionsJson: String) {
            ioExecutor.execute {
                val opts = runCatching { JSONObject(optionsJson) }.getOrDefault(JSONObject())
                val dataUrl = opts.optString("url", "")
                val fileName = opts.optString("filename", "meta_vault.xlsx").ifBlank { "meta_vault.xlsx" }
                val decoded = XlsxExporter.decodeDataUrlBytes(dataUrl)
                    ?: XlsxExporter.buildAccountsXlsxBytes(storage.savedAccounts.value)
                val saved = XlsxExporter.saveToDownloads(context, decoded, fileName)
                if (saved.isSuccess) {
                    emitLog("Export", "Saved ${saved.getOrNull()}")
                    resolveBridgeCall(callId, true, "1")
                } else {
                    resolveBridgeCall(
                        callId,
                        false,
                        JSONObject().apply {
                            put("error", saved.exceptionOrNull()?.message ?: "Download failed")
                        }.toString()
                    )
                }
            }
        }

        @JavascriptInterface
        fun updateDnrRules(optionsJson: String) {
            val obj = runCatching { JSONObject(optionsJson) }.getOrDefault(JSONObject())
            val addRules = obj.optJSONArray("addRules")
            val removeRuleIds = obj.optJSONArray("removeRuleIds")
            if (addRules != null && addRules.length() > 0) {
                blockMediaDnr = true
            } else if (removeRuleIds != null && removeRuleIds.length() > 0) {
                blockMediaDnr = false
            }
        }
    }
}
