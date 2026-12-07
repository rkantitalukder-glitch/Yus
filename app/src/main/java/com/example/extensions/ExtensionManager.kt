package com.example.extensions

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.model.ContentScriptRule
import com.example.model.InstalledExtension
import com.example.model.ProxyConfig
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
import java.io.FileInputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

class ExtensionManager(private val context: Context) {

    companion object {
        const val EXT_HOST = "app-ext.local"
        const val EXT_ORIGIN = "https://$EXT_HOST"
    }

    private val extensionsRootDir = File(context.filesDir, "user_extensions").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("meta_auto_extensions", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool()

    private val _extensions = MutableStateFlow<List<InstalledExtension>>(emptyList())
    val extensions: StateFlow<List<InstalledExtension>> = _extensions.asStateFlow()

    private val bgWebViews = ConcurrentHashMap<String, WebView>()
    private val activePageWebViews = ConcurrentHashMap<Int, WebView>()
    @Volatile
    private var currentProxy: ProxyConfig = ProxyConfig()

    init {
        reloadInstalledExtensions()
    }

    fun updateProxyConfig(config: ProxyConfig) {
        currentProxy = config
    }

    fun registerPageWebView(tabIndex: Int, webView: WebView) {
        activePageWebViews[tabIndex] = webView
    }

    fun unregisterPageWebView(tabIndex: Int) {
        activePageWebViews.remove(tabIndex)
    }

    fun reloadInstalledExtensions() {
        val dirs = extensionsRootDir.listFiles()?.filter { it.isDirectory } ?: emptyList()
        val parsed = dirs.mapNotNull { dir -> parseInstalledExtension(dir) }
            .sortedBy { it.name.lowercase() }
        _extensions.value = parsed
        syncBackgroundHosts(parsed)
    }

    fun importExtensionFromUri(uri: Uri): Result<InstalledExtension> {
        return runCatching {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Unable to read selected file")
            importExtensionFromBytes(rawBytes).getOrThrow()
        }
    }

    fun importExtensionFromBytes(rawBytes: ByteArray): Result<InstalledExtension> {
        return runCatching {
            val zipBytes = extractZipPayload(rawBytes)
            val tempDir = File(extensionsRootDir, "tmp_${UUID.randomUUID()}").apply { mkdirs() }
            try {
                unzipSafely(zipBytes, tempDir)
                val manifestFile = findManifestRoot(tempDir)
                    ?: error("Invalid extension: manifest.json not found in archive")
                val sourceRoot = manifestFile.parentFile ?: tempDir
                val id = "ext_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                val finalDir = File(extensionsRootDir, id)
                if (finalDir.exists()) finalDir.deleteRecursively()
                if (!sourceRoot.renameTo(finalDir)) {
                    sourceRoot.copyRecursively(finalDir, overwrite = true)
                }
                prefs.edit().putBoolean("enabled_$id", true).apply()
                val installed = parseInstalledExtension(finalDir)
                    ?: error("Failed to parse manifest.json")
                reloadInstalledExtensions()
                installed
            } finally {
                if (tempDir.exists()) tempDir.deleteRecursively()
            }
        }
    }

    fun toggleExtension(id: String, enabled: Boolean) {
        prefs.edit().putBoolean("enabled_$id", enabled).apply()
        reloadInstalledExtensions()
    }

    fun removeExtension(id: String) {
        bgWebViews.remove(id)?.let { wv ->
            mainHandler.post { runCatching { wv.destroy() } }
        }
        prefs.edit().remove("enabled_$id").apply()
        val dir = File(extensionsRootDir, id)
        if (dir.exists()) dir.deleteRecursively()
        reloadInstalledExtensions()
    }

    fun listExtensionFiles(ext: InstalledExtension): List<Pair<String, Long>> {
        val root = File(ext.installDirPath)
        if (!root.exists()) return emptyList()
        return root.walkTopDown()
            .filter { it.isFile }
            .map { file ->
                val rel = file.relativeTo(root).path.replace(File.separatorChar, '/')
                rel to file.length()
            }
            .sortedBy { it.first }
            .toList()
    }

    fun readExtensionFileText(ext: InstalledExtension, relativePath: String): String {
        val root = File(ext.installDirPath).canonicalFile
        val target = File(root, relativePath).canonicalFile
        if (!target.path.startsWith(root.path) || !target.exists() || !target.isFile) {
            return ""
        }
        return runCatching {
            val bytes = target.readBytes()
            if (bytes.size > 256 * 1024) {
                String(bytes, 0, 256 * 1024, Charsets.UTF_8) + "\n\n... [truncated]"
            } else {
                String(bytes, Charsets.UTF_8)
            }
        }.getOrDefault("")
    }

    fun shouldInterceptExtensionRequest(request: WebResourceRequest?): WebResourceResponse? {
        val uri = request?.url ?: return null
        if (!uri.host.equals(EXT_HOST, ignoreCase = true)) return null
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
            "Access-Control-Allow-Headers" to "*"
        )
        if (request.method.equals("OPTIONS", ignoreCase = true)) {
            return WebResourceResponse("text/plain", "utf-8", 200, "OK", headers, ByteArrayInputStream(ByteArray(0)))
        }
        val path = uri.path?.trimStart('/') ?: return null
        val slash = path.indexOf('/')
        if (slash <= 0) return null
        val extId = path.substring(0, slash)
        val relPath = path.substring(slash + 1)

        val extDir = File(extensionsRootDir, extId).canonicalFile
        if (!extDir.exists()) return null
        val target = File(extDir, relPath).canonicalFile
        if (!target.path.startsWith(extDir.path) || !target.isFile) {
            return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", headers, ByteArrayInputStream(ByteArray(0)))
        }
        val mime = guessMimeType(target.name)
        return WebResourceResponse(mime, if (mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json")) "utf-8" else null, 200, "OK", headers, FileInputStream(target))
    }

    fun maybeInterceptIframeContentScripts(
        request: WebResourceRequest?,
        cookieProvider: (String) -> String? = { url -> android.webkit.CookieManager.getInstance().getCookie(url) }
    ): WebResourceResponse? {
        val req = request ?: return null
        if (!req.method.equals("GET", ignoreCase = true)) return null
        val dest = req.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Sec-Fetch-Dest", ignoreCase = true) }
            ?.value
            ?.lowercase()
        if (dest != "iframe" && dest != "frame") return null

        val url = req.url?.toString() ?: return null
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null

        val enabledExts = _extensions.value.filter { it.enabled }
        if (enabledExts.isEmpty()) return null

        val matchingExts = enabledExts.mapNotNull { ext ->
            val rules = ext.contentScripts.filter { rule ->
                rule.allFrames &&
                    rule.matches.any { patternMatchesUrl(it, url) } &&
                    !rule.excludeMatches.any { patternMatchesUrl(it, url) }
            }
            if (rules.isEmpty()) null else ext to rules
        }
        if (matchingExts.isEmpty()) return null

        return runCatching {
            val builder = OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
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
            val reqBuilder = Request.Builder().url(url)
            req.requestHeaders?.forEach { (k, v) ->
                if (!k.equals("Host", ignoreCase = true) && !k.equals("Accept-Encoding", ignoreCase = true)) {
                    reqBuilder.header(k, v)
                }
            }
            val cookie = cookieProvider(url)
            if (!cookie.isNullOrBlank()) {
                reqBuilder.header("Cookie", cookie)
            }
            builder.build().newCall(reqBuilder.build()).execute().use { resp ->
                val ct = resp.header("Content-Type") ?: ""
                if (!ct.contains("text/html", ignoreCase = true)) {
                    return null
                }
                val html = resp.body?.string() ?: return null
                val injectionBuilder = StringBuilder()
                for ((ext, rules) in matchingExts) {
                    injectionBuilder.append("<script>")
                        .append(buildContentScriptBridgeJs(ext.id).replace("</script>", "<\\/script>"))
                        .append("</script>\n")
                    for (rule in rules) {
                        for (cssRel in rule.cssFiles) {
                            val css = readExtensionFileText(ext, cssRel)
                            if (css.isNotBlank()) {
                                injectionBuilder.append("<style data-ext-id=\"${ext.id}\">")
                                    .append(css.replace("</style>", "<\\/style>"))
                                    .append("</style>\n")
                            }
                        }
                        for (jsRel in rule.jsFiles) {
                            val js = readExtensionFileText(ext, jsRel)
                            if (js.isNotBlank()) {
                                injectionBuilder.append("<script>(function(){try{\n")
                                    .append(js.replace("</script>", "<\\/script>"))
                                    .append("\n}catch(e){console.warn('[Ext:${ext.name}] iframe error:', e);}})();</script>\n")
                            }
                        }
                    }
                }
                val payload = injectionBuilder.toString()
                val patchedHtml = when {
                    html.contains("</body>", ignoreCase = true) -> {
                        val idx = html.lastIndexOf("</body>", ignoreCase = true)
                        html.substring(0, idx) + payload + html.substring(idx)
                    }
                    html.contains("</html>", ignoreCase = true) -> {
                        val idx = html.lastIndexOf("</html>", ignoreCase = true)
                        html.substring(0, idx) + payload + html.substring(idx)
                    }
                    else -> html + payload
                }
                val respHeaders = mutableMapOf<String, String>()
                for (name in resp.headers.names()) {
                    if (!name.equals("Content-Security-Policy", ignoreCase = true) &&
                        !name.equals("Content-Length", ignoreCase = true)
                    ) {
                        respHeaders[name] = resp.headers[name] ?: ""
                    }
                }
                WebResourceResponse(
                    "text/html",
                    "utf-8",
                    resp.code,
                    resp.message.ifBlank { "OK" },
                    respHeaders,
                    ByteArrayInputStream(patchedHtml.toByteArray(Charsets.UTF_8))
                )
            }
        }.getOrNull()
    }

    fun injectMatchingContentScripts(webView: WebView, url: String?, runAtPhase: String) {
        if (url.isNullOrBlank() || (!url.startsWith("http://") && !url.startsWith("https://"))) {
            return
        }
        val enabledExts = _extensions.value.filter { it.enabled }
        if (enabledExts.isEmpty()) return

        for (ext in enabledExts) {
            val matchingRules = ext.contentScripts.filter { rule ->
                val matchesUrl = rule.matches.any { patternMatchesUrl(it, url) }
                val excluded = rule.excludeMatches.any { patternMatchesUrl(it, url) }
                val phaseOk = when (runAtPhase) {
                    "document_start" -> rule.runAt == "document_start"
                    else -> rule.runAt != "document_start"
                }
                matchesUrl && !excluded && phaseOk
            }
            if (matchingRules.isEmpty()) continue

            val shim = buildContentScriptBridgeJs(ext.id)
            webView.evaluateJavascript(shim, null)

            for (rule in matchingRules) {
                for (cssRel in rule.cssFiles) {
                    val cssText = readExtensionFileText(ext, cssRel)
                    if (cssText.isNotBlank()) {
                        val b64 = Base64.encodeToString(cssText.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                        val injectCss = """
                            (function(){
                              try {
                                var s = document.createElement('style');
                                s.setAttribute('data-ext-id', '${ext.id}');
                                s.textContent = atob('$b64');
                                (document.head || document.documentElement).appendChild(s);
                              } catch(e){}
                            })();
                        """.trimIndent()
                        webView.evaluateJavascript(injectCss, null)
                    }
                }

                for (jsRel in rule.jsFiles) {
                    val jsCode = readExtensionFileText(ext, jsRel)
                    if (jsCode.isNotBlank()) {
                        val wrapped = """
                            (function(){
                              try {
                                $jsCode
                              } catch(e) {
                                console.warn('[Ext:${ext.name}] content script error:', e);
                              }
                            })();
                        """.trimIndent()
                        webView.evaluateJavascript(wrapped, null)
                    }
                }
            }
        }
    }

    fun buildContentScriptBridgeJs(extId: String): String {
        val extStorageJson = prefs.getString("ext_storage_$extId", "{}") ?: "{}"
        val encodedStorage = Base64.encodeToString(extStorageJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return """
            (function(){
              if (window.__lemurExtShimmed && window.__lemurExtId === '$extId') return;
              window.__lemurExtShimmed = true;
              window.__lemurExtId = '$extId';
              var extBase = '$EXT_ORIGIN/$extId/';
              var localCache = {};
              try { localCache = JSON.parse(atob('$encodedStorage')); } catch(e) { localCache = {}; }
              var msgListeners = [];
              var pending = {};
              var seq = 1;

              window.__extResolveCallback = function(cid, ok, payloadJson) {
                var cb = pending[cid];
                if (!cb) return;
                delete pending[cid];
                try {
                  var val = payloadJson ? JSON.parse(payloadJson) : null;
                  if (ok) cb.resolve(val); else cb.reject(new Error((val && val.error) || 'Bridge error'));
                } catch(e) {
                  if (ok) cb.resolve(payloadJson); else cb.reject(e);
                }
              };

              window.__extDispatchMessage = function(targetExtId, msgJson, cbId) {
                if (targetExtId !== '$extId') return;
                var msg = null;
                try { msg = JSON.parse(msgJson); } catch(e) { msg = msgJson; }
                var replied = false;
                var sendResp = function(r) {
                  if (replied) return;
                  replied = true;
                  if (cbId && window.__AndroidExtBridge) {
                    window.__AndroidExtBridge.onMessageResponse(cbId, JSON.stringify(r === undefined ? null : r));
                  }
                };
                var asyncWait = false;
                for (var i = 0; i < msgListeners.length; i++) {
                  try {
                    if (msgListeners[i](msg, { id: '$extId' }, sendResp) === true) asyncWait = true;
                  } catch(e){}
                }
                if (!asyncWait && !replied) sendResp(null);
              };

              if (!window.__lemurOrigFetch) {
                window.__lemurOrigFetch = window.fetch.bind(window);
              }

              function makeStorageArea() {
                return {
                  get: function(keys, cb) {
                    var out = {};
                    if (!keys) { Object.assign(out, localCache); }
                    else if (typeof keys === 'string') { if (localCache[keys] !== undefined) out[keys] = localCache[keys]; }
                    else if (Array.isArray(keys)) { keys.forEach(function(k){ if (localCache[k] !== undefined) out[k] = localCache[k]; }); }
                    else if (typeof keys === 'object') {
                      Object.keys(keys).forEach(function(k){ out[k] = localCache[k] !== undefined ? localCache[k] : keys[k]; });
                    }
                    if (typeof cb === 'function') { setTimeout(function(){ cb(out); }, 0); return; }
                    return Promise.resolve(out);
                  },
                  set: function(items, cb) {
                    if (items && typeof items === 'object') {
                      Object.assign(localCache, items);
                      try {
                        if (window.__AndroidExtBridge) {
                          window.__AndroidExtBridge.saveExtStorage('$extId', JSON.stringify(localCache));
                        }
                      } catch(e){}
                    }
                    if (typeof cb === 'function') { setTimeout(cb, 0); return; }
                    return Promise.resolve();
                  },
                  remove: function(keys, cb) {
                    var arr = Array.isArray(keys) ? keys : [keys];
                    arr.forEach(function(k){ delete localCache[k]; });
                    try {
                      if (window.__AndroidExtBridge) {
                        window.__AndroidExtBridge.saveExtStorage('$extId', JSON.stringify(localCache));
                      }
                    } catch(e){}
                    if (typeof cb === 'function') { setTimeout(cb, 0); return; }
                    return Promise.resolve();
                  }
                };
              }

              window.chrome = window.chrome || {};
              window.chrome.runtime = {
                id: '$extId',
                lastError: null,
                getURL: function(p) { return extBase + String(p || '').replace(/^\/+/, ''); },
                getManifest: function() { return { manifest_version: 3, version: '1.0.0' }; },
                onInstalled: { addListener: function(fn){ try { setTimeout(function(){ fn({ reason: 'install' }); }, 10); } catch(e){} } },
                onStartup: { addListener: function(){} },
                onConnect: { addListener: function(){} },
                sendMessage: function(msg, cb) {
                  var cid = 'm_' + (seq++);
                  var p = new Promise(function(resolve, reject) {
                    pending[cid] = { resolve: resolve, reject: reject };
                    setTimeout(function() {
                      if (pending[cid]) { delete pending[cid]; resolve(null); }
                    }, 15000);
                  });
                  try {
                    if (window.__AndroidExtBridge) {
                      window.__AndroidExtBridge.routeMessage('$extId', cid, JSON.stringify(msg || {}));
                    } else {
                      window.__extResolveCallback(cid, true, 'null');
                    }
                  } catch(e) {
                    window.__extResolveCallback(cid, true, 'null');
                  }
                  if (typeof cb === 'function') {
                    p.then(function(r){ cb(r); }, function(){ cb(null); });
                    return;
                  }
                  return p;
                },
                onMessage: {
                  addListener: function(fn) { if (typeof fn === 'function') msgListeners.push(fn); },
                  removeListener: function(fn) { var i = msgListeners.indexOf(fn); if (i >= 0) msgListeners.splice(i, 1); }
                }
              };
              window.chrome.storage = {
                local: makeStorageArea(),
                sync: makeStorageArea(),
                session: makeStorageArea(),
                onChanged: { addListener: function(){} }
              };
              window.chrome.tabs = window.chrome.tabs || {
                query: function(q, cb){ if(cb) cb([]); return Promise.resolve([]); },
                get: function(id, cb){ if(cb) cb({ id: id, url: location.href }); return Promise.resolve({ id: id, url: location.href }); },
                sendMessage: function(id, m, cb){ return window.chrome.runtime.sendMessage(m, cb); },
                onUpdated: { addListener: function(){} },
                onRemoved: { addListener: function(){} }
              };
              window.chrome.alarms = window.chrome.alarms || {
                create: function(){},
                clear: function(n, cb){ if(cb) cb(true); return Promise.resolve(true); },
                onAlarm: { addListener: function(){} }
              };
              window.chrome.action = window.chrome.action || {
                setBadgeText: function(){},
                setBadgeBackgroundColor: function(){},
                setIcon: function(){}
              };
              window.chrome.browserAction = window.chrome.action;
              window.chrome.i18n = {
                getMessage: function(k) { return k || ''; },
                getUILanguage: function() { return 'en'; }
              };
              window.browser = window.chrome;
            })();
        """.trimIndent()
    }

    inner class PageExtensionJsBridge(private val webViewProvider: () -> WebView?) {
        @JavascriptInterface
        fun saveExtStorage(extId: String, json: String) {
            prefs.edit().putString("ext_storage_$extId", json).apply()
        }

        @JavascriptInterface
        fun routeMessage(extId: String, callId: String, msgJson: String) {
            val bgWv = bgWebViews[extId]
            if (bgWv == null) {
                mainHandler.post {
                    webViewProvider()?.evaluateJavascript(
                        "window.__extResolveCallback('$callId', true, 'null');",
                        null
                    )
                }
                return
            }
            val cbId = "bg_" + UUID.randomUUID().toString().take(8)
            pendingBgCallbacks[cbId] = { respJson ->
                val safe = Base64.encodeToString(respJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                mainHandler.post {
                    webViewProvider()?.evaluateJavascript(
                        "window.__extResolveCallback('$callId', true, atob('$safe'));",
                        null
                    )
                }
            }
            val msgB64 = Base64.encodeToString(msgJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            mainHandler.post {
                bgWv.evaluateJavascript(
                    "window.__extDispatchMessage('$extId', atob('$msgB64'), '$cbId');",
                    null
                )
            }
        }

        @JavascriptInterface
        fun onMessageResponse(cbId: String, respJson: String) {
            pendingBgCallbacks.remove(cbId)?.invoke(respJson)
        }

        @JavascriptInterface
        fun extFetch(callId: String, url: String, method: String, headersJson: String, body: String) {
            ioExecutor.execute {
                val respPayload = performHttpFetch(url, method, headersJson, body)
                val b64 = Base64.encodeToString(respPayload.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                mainHandler.post {
                    webViewProvider()?.evaluateJavascript(
                        "window.__extResolveCallback('$callId', true, atob('$b64'));",
                        null
                    )
                }
            }
        }
    }

    private val pendingBgCallbacks = ConcurrentHashMap<String, (String) -> Unit>()

    private fun syncBackgroundHosts(installed: List<InstalledExtension>) {
        val enabledWithBg = installed.filter { it.enabled && !it.backgroundScript.isNullOrBlank() }
        val activeIds = enabledWithBg.map { it.id }.toSet()

        // Destroy removed/disabled hosts
        for (id in bgWebViews.keys.toList()) {
            if (!activeIds.contains(id)) {
                bgWebViews.remove(id)?.let { wv ->
                    mainHandler.post { runCatching { wv.destroy() } }
                }
            }
        }

        // Start hosts for enabled extensions with background scripts
        for (ext in enabledWithBg) {
            if (!bgWebViews.containsKey(ext.id)) {
                mainHandler.post { createBackgroundHostWebView(ext) }
            }
        }
    }

    private fun createBackgroundHostWebView(ext: InstalledExtension) {
        if (bgWebViews.containsKey(ext.id)) return
        val bgPath = ext.backgroundScript ?: return
        com.example.engine.TabAutomationController.ensureWebViewCacheDirs(context.applicationContext)
        val wv = WebView(context.applicationContext)
        wv.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_NO_CACHE
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            setSupportZoom(false)
        }
        wv.addJavascriptInterface(PageExtensionJsBridge { wv }, "__AndroidExtBridge")
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val u = request?.url?.toString() ?: return null
                if (u == "$EXT_ORIGIN/${ext.id}/__bg_host.html") {
                    val shim = buildContentScriptBridgeJs(ext.id)
                    val html = """
                        <!DOCTYPE html>
                        <html><head><meta charset="utf-8">
                        <script>
                          $shim
                          (function(){
                            var origFetch = window.fetch.bind(window);
                            window.fetch = function(input, init) {
                              var url = typeof input === 'string' ? input : (input && input.url) || '';
                              if (!url || url.startsWith('$EXT_ORIGIN') || url.startsWith('data:') || url.startsWith('blob:')) {
                                return origFetch(input, init);
                              }
                              var opts = init || {};
                              var m = (opts.method || 'GET').toUpperCase();
                              var h = opts.headers || {};
                              var b = typeof opts.body === 'string' ? opts.body : '';
                              var cid = 'f_' + Math.random().toString(36).slice(2);
                              return new Promise(function(resolve, reject) {
                                window.__extResolveCallback_map = window.__extResolveCallback_map || {};
                                var prev = window.__extResolveCallback;
                                window.__extResolveCallback = function(id, ok, json) {
                                  if (id === cid) {
                                    var r = typeof json === 'string' ? JSON.parse(json) : json;
                                    resolve({
                                      ok: r.status >= 200 && r.status < 300,
                                      status: r.status,
                                      statusText: r.statusText || '',
                                      text: function(){ return Promise.resolve(r.bodyText || ''); },
                                      json: function(){ return Promise.resolve(JSON.parse(r.bodyText || '{}')); }
                                    });
                                    return;
                                  }
                                  prev(id, ok, json);
                                };
                                window.__AndroidExtBridge.extFetch(cid, url, m, JSON.stringify(h), b);
                              });
                            };
                          })();
                        </script>
                        <script src="$EXT_ORIGIN/${ext.id}/$bgPath"></script>
                        </head><body></body></html>
                    """.trimIndent()
                    return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))
                }
                return shouldInterceptExtensionRequest(request)
            }
        }
        bgWebViews[ext.id] = wv
        wv.loadUrl("$EXT_ORIGIN/${ext.id}/__bg_host.html")
    }

    private fun performHttpFetch(url: String, method: String, headersJson: String, body: String): String {
        return runCatching {
            val builder = OkHttpClient.Builder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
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
            if (hObj != null) {
                val keys = hObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    reqBuilder.header(k, hObj.optString(k, ""))
                }
            }
            if (method == "POST" || method == "PUT" || method == "PATCH") {
                val mediaType = (hObj?.optString("Content-Type", "application/json")
                    ?: "application/json").toMediaTypeOrNull()
                reqBuilder.method(method, body.toRequestBody(mediaType))
            } else {
                reqBuilder.method(method, null)
            }
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val respBody = resp.body?.string() ?: ""
                JSONObject().apply {
                    put("status", resp.code)
                    put("statusText", resp.message)
                    put("bodyText", respBody)
                }.toString()
            }
        }.getOrElse { err ->
            JSONObject().apply {
                put("status", 500)
                put("statusText", err.message ?: "Error")
                put("bodyText", "")
            }.toString()
        }
    }

    private fun parseInstalledExtension(dir: File): InstalledExtension? {
        val manifestFile = File(dir, "manifest.json")
        if (!manifestFile.exists()) return null
        val json = runCatching { JSONObject(manifestFile.readText(Charsets.UTF_8)) }.getOrNull()
            ?: return null

        val messages = loadLocaleMessages(dir, json.optString("default_locale", "en"))
        fun resolveMsg(raw: String): String {
            if (!raw.contains("__MSG_")) return raw
            return Regex("__MSG_([A-Za-z0-9_@]+)__").replace(raw) { m ->
                val key = m.groupValues[1]
                messages[key] ?: messages[key.lowercase()] ?: m.value
            }
        }

        val name = resolveMsg(json.optString("name", dir.name)).ifBlank { dir.name }
        val version = json.optString("version", "1.0.0")
        val description = resolveMsg(json.optString("description", "Browser extension"))
        val mv = json.optInt("manifest_version", 3)

        val iconsObj = json.optJSONObject("icons")
        val iconPath = iconsObj?.let { obj ->
            listOf("128", "96", "64", "48", "32", "16")
                .firstNotNullOfOrNull { k -> obj.optString(k, "").takeIf { it.isNotBlank() } }
                ?: obj.keys().asSequence().firstOrNull()?.let { obj.optString(it) }
        }

        val actionObj = json.optJSONObject("action") ?: json.optJSONObject("browser_action")
        val popupPage = actionObj?.optString("default_popup", "")?.takeIf { it.isNotBlank() }
        val optionsUiObj = json.optJSONObject("options_ui")
        val optionsPage = (optionsUiObj?.optString("page", "") ?: json.optString("options_page", ""))
            .takeIf { it.isNotBlank() }

        val bgObj = json.optJSONObject("background")
        val bgScript = bgObj?.let {
            val sw = it.optString("service_worker", "")
            if (sw.isNotBlank()) sw else it.optJSONArray("scripts")?.optString(0)?.takeIf { s -> s.isNotBlank() }
        }

        val csArr = json.optJSONArray("content_scripts")
        val rules = mutableListOf<ContentScriptRule>()
        if (csArr != null) {
            for (i in 0 until csArr.length()) {
                val item = csArr.optJSONObject(i) ?: continue
                rules.add(
                    ContentScriptRule(
                        matches = jsonArrayToStrings(item.optJSONArray("matches")),
                        excludeMatches = jsonArrayToStrings(item.optJSONArray("exclude_matches")),
                        jsFiles = jsonArrayToStrings(item.optJSONArray("js")),
                        cssFiles = jsonArrayToStrings(item.optJSONArray("css")),
                        runAt = item.optString("run_at", "document_idle"),
                        allFrames = item.optBoolean("all_frames", false)
                    )
                )
            }
        }

        var fileCount = 0
        var totalBytes = 0L
        dir.walkTopDown().filter { it.isFile }.forEach {
            fileCount += 1
            totalBytes += it.length()
        }

        val enabled = prefs.getBoolean("enabled_${dir.name}", true)
        return InstalledExtension(
            id = dir.name,
            name = name,
            version = version,
            description = description,
            enabled = enabled,
            manifestVersion = mv,
            iconRelativePath = iconPath,
            popupPage = popupPage,
            optionsPage = optionsPage,
            backgroundScript = bgScript,
            contentScripts = rules,
            fileCount = fileCount,
            totalBytes = totalBytes,
            installDirPath = dir.absolutePath
        )
    }

    private fun loadLocaleMessages(dir: File, defaultLocale: String): Map<String, String> {
        val localesDir = File(dir, "_locales")
        if (!localesDir.exists()) return emptyMap()
        val candidate = listOf(defaultLocale, "en", "en_US")
            .map { File(localesDir, "$it/messages.json") }
            .firstOrNull { it.exists() }
            ?: localesDir.listFiles()?.firstOrNull { File(it, "messages.json").exists() }
                ?.let { File(it, "messages.json") }
            ?: return emptyMap()

        val map = mutableMapOf<String, String>()
        runCatching {
            val obj = JSONObject(candidate.readText(Charsets.UTF_8))
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val msg = obj.optJSONObject(k)?.optString("message", "") ?: ""
                if (msg.isNotBlank()) {
                    map[k] = msg
                    map[k.lowercase()] = msg
                }
            }
        }
        return map
    }

    private fun jsonArrayToStrings(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).mapNotNull { arr.optString(it, "").takeIf { s -> s.isNotBlank() } }
    }

    private fun extractZipPayload(rawBytes: ByteArray): ByteArray {
        // Handle CRX2 / CRX3 header ("Cr24")
        if (rawBytes.size >= 16 &&
            rawBytes[0] == 'C'.code.toByte() &&
            rawBytes[1] == 'r'.code.toByte() &&
            rawBytes[2] == '2'.code.toByte() &&
            rawBytes[3] == '4'.code.toByte()
        ) {
            val buf = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
            val version = buf.getInt(4)
            val startIdx = when (version) {
                2 -> {
                    val pubLen = buf.getInt(8)
                    val sigLen = buf.getInt(12)
                    16 + pubLen + sigLen
                }
                3 -> {
                    val hdrLen = buf.getInt(8)
                    12 + hdrLen
                }
                else -> -1
            }
            if (startIdx in 16 until rawBytes.size - 4 &&
                rawBytes[startIdx] == 0x50.toByte() &&
                rawBytes[startIdx + 1] == 0x4B.toByte()
            ) {
                return rawBytes.copyOfRange(startIdx, rawBytes.size)
            }
            // Fallback scan for ZIP local file header PK\x03\x04
            for (i in 12 until rawBytes.size - 4) {
                if (rawBytes[i] == 0x50.toByte() &&
                    rawBytes[i + 1] == 0x4B.toByte() &&
                    rawBytes[i + 2] == 0x03.toByte() &&
                    rawBytes[i + 3] == 0x04.toByte()
                ) {
                    return rawBytes.copyOfRange(i, rawBytes.size)
                }
            }
            error("Unsupported CRX archive format")
        }
        return rawBytes
    }

    private fun unzipSafely(zipBytes: ByteArray, destDir: File) {
        val canonicalDest = destDir.canonicalFile
        ZipInputStream(ByteArrayInputStream(zipBytes)).use { zis ->
            var entry = zis.nextEntry
            var count = 0
            while (entry != null) {
                val outFile = File(canonicalDest, entry.name).canonicalFile
                if (!outFile.path.startsWith(canonicalDest.path)) {
                    error("Unsafe zip path: ${entry.name}")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { fos ->
                        zis.copyTo(fos)
                    }
                    count += 1
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
            if (count == 0) error("Archive is empty or not a valid .zip / .crx file")
        }
    }

    private fun findManifestRoot(dir: File): File? {
        val direct = File(dir, "manifest.json")
        if (direct.exists()) return direct
        return dir.walkTopDown().maxDepth(3).firstOrNull { it.isFile && it.name == "manifest.json" }
    }

    private fun patternMatchesUrl(pattern: String, url: String): Boolean {
        val p = pattern.trim()
        if (p == "<all_urls>" || p == "*://*/*" || p == "https://*/*" || p == "http://*/*") {
            return url.startsWith("http://") || url.startsWith("https://")
        }
        val regexStr = buildString {
            append("^")
            for (ch in p) {
                when (ch) {
                    '*' -> append(".*")
                    '.', '?', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' -> {
                        append('\\').append(ch)
                    }
                    else -> append(ch)
                }
            }
            append("$")
        }
        return runCatching { Regex(regexStr, RegexOption.IGNORE_CASE).matches(url) }.getOrDefault(false)
    }

    private fun guessMimeType(name: String): String {
        val lower = name.lowercase()
        return when {
            lower.endsWith(".js") || lower.endsWith(".mjs") -> "application/javascript"
            lower.endsWith(".json") -> "application/json"
            lower.endsWith(".html") || lower.endsWith(".htm") -> "text/html"
            lower.endsWith(".css") -> "text/css"
            lower.endsWith(".wasm") -> "application/wasm"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".svg") -> "image/svg+xml"
            lower.endsWith(".webp") -> "image/webp"
            else -> "application/octet-stream"
        }
    }
}
