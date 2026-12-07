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
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

class ExtensionManager(private val context: Context) {

    companion object {
        const val EXT_HOST = "app-ext.local"
        const val EXT_ORIGIN = "https://$EXT_HOST"
        const val TAB_ID_BASE = 100

        private val NON_HTML_EXTENSIONS = listOf(
            ".js", ".mjs", ".css", ".png", ".jpg", ".jpeg", ".gif", ".webp",
            ".svg", ".ico", ".woff", ".woff2", ".ttf", ".otf", ".eot",
            ".wasm", ".onnx", ".json", ".xml", ".mp3", ".mp4", ".webm",
            ".wav", ".ogg", ".flac", ".map", ".bin", ".pb", ".tflite", ".ort"
        )

        private val NON_HTML_PATH_SUBSTRINGS = listOf(
            "/recaptcha/api2/payload",
            "/recaptcha/api2/reload",
            "/recaptcha/api2/userverify",
            "/recaptcha/api2/clr",
            "/recaptcha/api2/replaceimage",
            "/recaptcha/enterprise/payload",
            "/recaptcha/enterprise/reload",
            "/recaptcha/enterprise/userverify",
            "/recaptcha/enterprise/clr",
            "/recaptcha/enterprise/replaceimage"
        )
    }

    private val extensionsRootDir = File(context.filesDir, "user_extensions").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("meta_auto_extensions", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool()

    private val _extensions = MutableStateFlow<List<InstalledExtension>>(emptyList())
    val extensions: StateFlow<List<InstalledExtension>> = _extensions.asStateFlow()

    private val bgWebViews = ConcurrentHashMap<String, WebView>()
    private val activePageWebViews = ConcurrentHashMap<Int, WebView>()
    private val activePageUrls = ConcurrentHashMap<Int, String>()
    private val pendingCallbacks = ConcurrentHashMap<String, (String) -> Unit>()

    @Volatile
    private var currentProxy: ProxyConfig = ProxyConfig()

    private val baseHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    init {
        reloadInstalledExtensions()
    }

    fun updateProxyConfig(config: ProxyConfig) {
        currentProxy = config
    }

    fun registerPageWebView(tabIndex: Int, webView: WebView) {
        activePageWebViews[tabIndex] = webView
        activePageUrls.putIfAbsent(tabIndex, "about:blank")
    }

    fun updatePageUrl(tabIndex: Int, url: String) {
        activePageUrls[tabIndex] = url
    }

    fun unregisterPageWebView(tabIndex: Int) {
        activePageWebViews.remove(tabIndex)
        activePageUrls.remove(tabIndex)
    }

    private fun buildHttpClient(): OkHttpClient {
        val proxy = currentProxy
        if (!proxy.isValid) return baseHttpClient
        val builder = baseHttpClient.newBuilder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress(proxy.host, proxy.port)))
        if (proxy.username.isNotBlank()) {
            builder.proxyAuthenticator { _, response ->
                val cred = Credentials.basic(proxy.username, proxy.password)
                response.request.newBuilder().header("Proxy-Authorization", cred).build()
            }
        }
        return builder.build()
    }

    fun reloadInstalledExtensions() {
        val dirs = extensionsRootDir.listFiles()?.filter { it.isDirectory } ?: emptyList()
        val parsed = dirs.mapNotNull { dir -> parseInstalledExtension(dir) }
            .sortedBy { it.name.lowercase(Locale.ROOT) }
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
        prefs.edit().remove("enabled_$id").remove("ext_storage_$id").apply()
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

    fun readExtensionFileFullText(ext: InstalledExtension, relativePath: String): String {
        val root = File(ext.installDirPath).canonicalFile
        val cleanRel = relativePath.trimStart('/')
        val target = File(root, cleanRel).canonicalFile
        if (!target.path.startsWith(root.path) || !target.exists() || !target.isFile) {
            return ""
        }
        return runCatching { target.readText(Charsets.UTF_8) }.getOrDefault("")
    }

    fun shouldInterceptExtensionRequest(
        request: WebResourceRequest?,
        injectBridgeInHtml: Boolean = false
    ): WebResourceResponse? {
        val uri = request?.url ?: return null
        if (!uri.host.equals(EXT_HOST, ignoreCase = true)) return null
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Methods" to "GET, POST, OPTIONS",
            "Access-Control-Allow-Headers" to "*",
            "Cross-Origin-Resource-Policy" to "cross-origin",
            "Cache-Control" to "no-cache"
        )
        if (request.method.equals("OPTIONS", ignoreCase = true)) {
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                200,
                "OK",
                headers,
                ByteArrayInputStream(ByteArray(0))
            )
        }
        val rawPath = uri.path?.trimStart('/') ?: return null
        val decodedPath = Uri.decode(rawPath)
        val slash = decodedPath.indexOf('/')
        if (slash <= 0) return null
        val extId = decodedPath.substring(0, slash)
        val relPath = decodedPath.substring(slash + 1)

        val extDir = File(extensionsRootDir, extId).canonicalFile
        if (!extDir.exists()) return null
        val target = File(extDir, relPath).canonicalFile
        if (!target.path.startsWith(extDir.path) || !target.isFile) {
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                404,
                "Not Found",
                headers,
                ByteArrayInputStream(ByteArray(0))
            )
        }
        val mime = guessMimeType(target.name)
        if (injectBridgeInHtml && mime == "text/html") {
            val html = runCatching { target.readText(Charsets.UTF_8) }.getOrDefault("")
            if (html.isNotEmpty()) {
                val bridgeScript = "<script>${buildContentScriptBridgeJs(extId, tabIndex = -1, isBackgroundOrPopup = true)}</script>\n"
                val patched = insertIntoHeadOrTop(html, bridgeScript)
                return WebResourceResponse(
                    "text/html",
                    "utf-8",
                    200,
                    "OK",
                    headers,
                    ByteArrayInputStream(patched.toByteArray(Charsets.UTF_8))
                )
            }
        }
        val encoding = if (mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json")) {
            "utf-8"
        } else {
            null
        }
        return WebResourceResponse(mime, encoding, 200, "OK", headers, FileInputStream(target))
    }

    fun maybeInterceptIframeContentScripts(
        request: WebResourceRequest?,
        tabIndex: Int = 0,
        cookieProvider: (String) -> String? = { url -> android.webkit.CookieManager.getInstance().getCookie(url) }
    ): WebResourceResponse? {
        val req = request ?: return null
        if (!req.method.equals("GET", ignoreCase = true)) return null
        // Main frame documents are handled via WebViewClient.onPageStarted / onPageFinished;
        // subframes/iframes have isForMainFrame == false (note WebView omits Sec-Fetch-Dest).
        if (req.isForMainFrame) return null

        val url = req.url?.toString() ?: return null
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null

        val lowerNoQuery = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        if (NON_HTML_EXTENSIONS.any { lowerNoQuery.endsWith(it) }) return null
        if (NON_HTML_PATH_SUBSTRINGS.any { lowerNoQuery.contains(it) }) return null

        val acceptHeader = req.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }
            ?.value
            ?.lowercase(Locale.ROOT)
        if (!acceptHeader.isNullOrBlank() &&
            !acceptHeader.contains("text/html") &&
            !acceptHeader.contains("application/xhtml") &&
            !acceptHeader.contains("*/*")
        ) {
            return null
        }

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
            buildHttpClient().newCall(reqBuilder.build()).execute().use { resp ->
                val ct = resp.header("Content-Type") ?: ""
                if (!ct.contains("text/html", ignoreCase = true)) {
                    return null
                }
                val rawHtml = resp.body?.string() ?: return null
                // Strip any inline meta CSP so extension bridge & local assets/WASM can execute
                val html = rawHtml.replace(
                    Regex("""<meta\b[^>]*http-equiv\s*=\s*["']?Content-Security-Policy["']?[^>]*>""", RegexOption.IGNORE_CASE),
                    ""
                )

                val headPayload = StringBuilder()
                val bodyEndPayload = StringBuilder()

                for ((ext, rules) in matchingExts) {
                    headPayload.append("<script>")
                        .append(
                            buildContentScriptBridgeJs(ext.id, tabIndex = tabIndex, isBackgroundOrPopup = false)
                                .replace("</script>", "<\\/script>")
                        )
                        .append("</script>\n")

                    for (rule in rules) {
                        val isDocStart = rule.runAt == "document_start"
                        val targetBuilder = if (isDocStart) headPayload else bodyEndPayload

                        for (cssRel in rule.cssFiles) {
                            val css = readExtensionFileFullText(ext, cssRel)
                            if (css.isNotBlank()) {
                                targetBuilder.append("<style data-ext-id=\"${ext.id}\">")
                                    .append(css.replace("</style>", "<\\/style>"))
                                    .append("</style>\n")
                            }
                        }
                        for (jsRel in rule.jsFiles) {
                            val cleanJsRel = jsRel.trimStart('/')
                            val srcUrl = "$EXT_ORIGIN/${ext.id}/$cleanJsRel"
                            targetBuilder.append("<script src=\"$srcUrl\"></script>\n")
                        }
                    }
                }

                var patchedHtml = if (headPayload.isNotEmpty()) {
                    insertIntoHeadOrTop(html, headPayload.toString())
                } else {
                    html
                }

                if (bodyEndPayload.isNotEmpty()) {
                    val endStr = bodyEndPayload.toString()
                    patchedHtml = when {
                        patchedHtml.contains("</body>", ignoreCase = true) -> {
                            val idx = patchedHtml.lastIndexOf("</body>", ignoreCase = true)
                            patchedHtml.substring(0, idx) + endStr + patchedHtml.substring(idx)
                        }
                        patchedHtml.contains("</html>", ignoreCase = true) -> {
                            val idx = patchedHtml.lastIndexOf("</html>", ignoreCase = true)
                            patchedHtml.substring(0, idx) + endStr + patchedHtml.substring(idx)
                        }
                        else -> patchedHtml + endStr
                    }
                }

                val respHeaders = mutableMapOf<String, String>()
                for (name in resp.headers.names()) {
                    if (!name.equals("Content-Security-Policy", ignoreCase = true) &&
                        !name.equals("Content-Security-Policy-Report-Only", ignoreCase = true) &&
                        !name.equals("Content-Length", ignoreCase = true) &&
                        !name.equals("Content-Encoding", ignoreCase = true)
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

    private fun insertIntoHeadOrTop(html: String, payload: String): String {
        val headMatch = Regex("<head\\b[^>]*>", RegexOption.IGNORE_CASE).find(html)
        if (headMatch != null) {
            val insertAt = headMatch.range.last + 1
            return html.substring(0, insertAt) + "\n" + payload + html.substring(insertAt)
        }
        val htmlMatch = Regex("<html\\b[^>]*>", RegexOption.IGNORE_CASE).find(html)
        if (htmlMatch != null) {
            val insertAt = htmlMatch.range.last + 1
            return html.substring(0, insertAt) + "\n" + payload + html.substring(insertAt)
        }
        return payload + html
    }

    fun injectMatchingContentScripts(
        webView: WebView,
        url: String?,
        runAtPhase: String,
        tabIndex: Int = 0
    ) {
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

            val shim = buildContentScriptBridgeJs(ext.id, tabIndex = tabIndex, isBackgroundOrPopup = false)
            webView.evaluateJavascript(shim, null)

            for (rule in matchingRules) {
                for (cssRel in rule.cssFiles) {
                    val cssText = readExtensionFileFullText(ext, cssRel)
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
                    val jsCode = readExtensionFileFullText(ext, jsRel)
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

    fun buildContentScriptBridgeJs(
        extId: String,
        tabIndex: Int = 0,
        isBackgroundOrPopup: Boolean = false
    ): String {
        val ext = _extensions.value.firstOrNull { it.id == extId }
        val extStorageJson = prefs.getString("ext_storage_$extId", "{}") ?: "{}"
        val encodedStorage = Base64.encodeToString(extStorageJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val manifestB64 = Base64.encodeToString(
            (ext?.manifestJson ?: "{\"manifest_version\":3,\"version\":\"1.0.0\"}").toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP
        )
        val physicalTabId = if (tabIndex >= 0) TAB_ID_BASE + tabIndex else TAB_ID_BASE
        val isBgFlag = if (isBackgroundOrPopup) "true" else "false"

        return """
            (function(){
              if (window.__lemurExtShimmed && window.__lemurExtId === '$extId') return;
              window.__lemurExtShimmed = true;
              window.__lemurExtId = '$extId';
              var extBase = '$EXT_ORIGIN/$extId/';
              var __fallbackCache = {};
              try { __fallbackCache = JSON.parse(atob('$encodedStorage')); } catch(e) { __fallbackCache = {}; }
              var __manifestObj = { manifest_version: 3, version: '1.0.0' };
              try { __manifestObj = JSON.parse(atob('$manifestB64')); } catch(e) {}
              var msgListeners = [];
              var storageChangedListeners = [];
              var connectListeners = [];
              var pending = {};
              var seq = 1;

              function readLiveStorage() {
                try {
                  if (window.__AndroidExtBridge && typeof window.__AndroidExtBridge.getExtStorage === 'function') {
                    var raw = window.__AndroidExtBridge.getExtStorage('$extId');
                    if (raw) {
                      __fallbackCache = JSON.parse(raw);
                    }
                  }
                } catch(e){}
                return __fallbackCache || {};
              }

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

              window.__extNotifyStorageChanged = function(targetExtId, changesJson, area) {
                if (targetExtId !== '$extId') return;
                var changes = {};
                try { changes = JSON.parse(changesJson || '{}'); } catch(e){}
                for (var i = 0; i < storageChangedListeners.length; i++) {
                  try { storageChangedListeners[i](changes, area || 'local'); } catch(e){}
                }
              };

              window.__extDispatchMessage = function(targetExtId, msgJson, cbId, senderJson) {
                if (targetExtId !== '$extId') return;
                var msg = null;
                try { msg = JSON.parse(msgJson); } catch(e) { msg = msgJson; }
                var sender = { id: '$extId', frameId: 0, tab: { id: $physicalTabId, windowId: 1, active: true, url: location.href } };
                try {
                  if (senderJson) {
                    var parsedSender = JSON.parse(senderJson);
                    if (parsedSender && typeof parsedSender === 'object') sender = parsedSender;
                  }
                } catch(e){}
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
                    if (msgListeners[i](msg, sender, sendResp) === true) asyncWait = true;
                  } catch(e){ console.warn('[Ext] listener error:', e); }
                }
                if (!asyncWait && !replied) sendResp(null);
              };

              if (!window.__lemurOrigFetch) {
                window.__lemurOrigFetch = window.fetch.bind(window);
              }

              function b64ToUint8(b64) {
                var bin = atob(b64 || '');
                var len = bin.length;
                var bytes = new Uint8Array(len);
                for (var i = 0; i < len; i++) bytes[i] = bin.charCodeAt(i);
                return bytes;
              }

              window.__extNativeHttpFetch = function(url, init) {
                var opts = init || {};
                var m = (opts.method || 'GET').toUpperCase();
                var h = {};
                if (opts.headers) {
                  if (typeof opts.headers.forEach === 'function') {
                    opts.headers.forEach(function(v, k){ h[k] = v; });
                  } else {
                    Object.assign(h, opts.headers);
                  }
                }
                var b = typeof opts.body === 'string' ? opts.body : '';
                var cid = 'f_' + (seq++) + '_' + Math.random().toString(36).slice(2, 6);
                return new Promise(function(resolve, reject) {
                  pending[cid] = {
                    resolve: function(r) {
                      var status = Number(r && r.status) || 200;
                      var headersObj = (r && r.headers) || {};
                      var bodyB64 = (r && r.bodyBase64) || '';
                      var contentType = (r && r.contentType) || 'application/octet-stream';
                      resolve({
                        ok: status >= 200 && status < 300,
                        status: status,
                        statusText: (r && r.statusText) || '',
                        url: url,
                        headers: {
                          get: function(name) {
                            if (!name) return null;
                            var lower = String(name).toLowerCase();
                            for (var k in headersObj) {
                              if (Object.prototype.hasOwnProperty.call(headersObj, k) && k.toLowerCase() === lower) {
                                return headersObj[k];
                              }
                            }
                            return null;
                          }
                        },
                        arrayBuffer: function() {
                          return Promise.resolve(b64ToUint8(bodyB64).buffer);
                        },
                        blob: function() {
                          return Promise.resolve(new Blob([b64ToUint8(bodyB64)], { type: contentType }));
                        },
                        text: function() {
                          try {
                            return Promise.resolve(new TextDecoder('utf-8').decode(b64ToUint8(bodyB64)));
                          } catch(e) {
                            return Promise.resolve((r && r.bodyText) || '');
                          }
                        },
                        json: function() {
                          try {
                            var txt = new TextDecoder('utf-8').decode(b64ToUint8(bodyB64));
                            return Promise.resolve(JSON.parse(txt));
                          } catch(e) {
                            return Promise.reject(e);
                          }
                        }
                      });
                    },
                    reject: reject
                  };
                  setTimeout(function(){
                    if (pending[cid]) { delete pending[cid]; reject(new Error('Fetch timeout')); }
                  }, 25000);
                  try {
                    window.__AndroidExtBridge.extFetch(cid, url, m, JSON.stringify(h), b);
                  } catch(e) {
                    delete pending[cid];
                    reject(e);
                  }
                });
              };

              function makeStorageArea(areaName) {
                return {
                  get: function(keys, cb) {
                    var store = readLiveStorage();
                    var out = {};
                    if (keys === null || keys === undefined) {
                      Object.assign(out, store);
                    } else if (typeof keys === 'string') {
                      if (store[keys] !== undefined) out[keys] = store[keys];
                    } else if (Array.isArray(keys)) {
                      keys.forEach(function(k){ if (store[k] !== undefined) out[k] = store[k]; });
                    } else if (typeof keys === 'object') {
                      Object.keys(keys).forEach(function(k){ out[k] = store[k] !== undefined ? store[k] : keys[k]; });
                    }
                    if (typeof cb === 'function') { setTimeout(function(){ cb(out); }, 0); return; }
                    return Promise.resolve(out);
                  },
                  set: function(items, cb) {
                    var store = readLiveStorage();
                    var changes = {};
                    if (items && typeof items === 'object') {
                      Object.keys(items).forEach(function(k){
                        changes[k] = { oldValue: store[k], newValue: items[k] };
                        store[k] = items[k];
                      });
                      __fallbackCache = store;
                      try {
                        if (window.__AndroidExtBridge) {
                          window.__AndroidExtBridge.saveExtStorage('$extId', JSON.stringify(store), JSON.stringify(changes), areaName);
                        }
                      } catch(e){}
                    }
                    if (typeof cb === 'function') { setTimeout(cb, 0); return; }
                    return Promise.resolve();
                  },
                  remove: function(keys, cb) {
                    var store = readLiveStorage();
                    var arr = Array.isArray(keys) ? keys : [keys];
                    var changes = {};
                    arr.forEach(function(k){
                      if (store[k] !== undefined) {
                        changes[k] = { oldValue: store[k], newValue: undefined };
                        delete store[k];
                      }
                    });
                    __fallbackCache = store;
                    try {
                      if (window.__AndroidExtBridge) {
                        window.__AndroidExtBridge.saveExtStorage('$extId', JSON.stringify(store), JSON.stringify(changes), areaName);
                      }
                    } catch(e){}
                    if (typeof cb === 'function') { setTimeout(cb, 0); return; }
                    return Promise.resolve();
                  },
                  clear: function(cb) {
                    __fallbackCache = {};
                    try {
                      if (window.__AndroidExtBridge) {
                        window.__AndroidExtBridge.saveExtStorage('$extId', '{}', '{}', areaName);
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
                getManifest: function() { return __manifestObj; },
                onInstalled: { addListener: function(fn){ if ($isBgFlag) { try { setTimeout(function(){ fn({ reason: 'install' }); }, 15); } catch(e){} } } },
                onStartup: { addListener: function(fn){ if ($isBgFlag) { try { setTimeout(function(){ fn(); }, 15); } catch(e){} } } },
                onConnect: { addListener: function(fn){ if (typeof fn === 'function') connectListeners.push(fn); } },
                connect: function(connectInfo) {
                  var name = (connectInfo && connectInfo.name) || '';
                  var portListeners = [];
                  var discListeners = [];
                  return {
                    name: name,
                    postMessage: function(msg) {
                      window.chrome.runtime.sendMessage(msg).then(function(resp){
                        if (resp !== null && resp !== undefined) {
                          portListeners.forEach(function(fn){ try { fn(resp); } catch(e){} });
                        }
                      });
                    },
                    disconnect: function(){ discListeners.forEach(function(fn){ try { fn(); } catch(e){} }); },
                    onMessage: { addListener: function(fn){ if (typeof fn === 'function') portListeners.push(fn); } },
                    onDisconnect: { addListener: function(fn){ if (typeof fn === 'function') discListeners.push(fn); } }
                  };
                },
                sendMessage: function(msg, cb) {
                  var cid = 'm_' + (seq++);
                  var p = new Promise(function(resolve, reject) {
                    pending[cid] = { resolve: resolve, reject: reject };
                    setTimeout(function() {
                      if (pending[cid]) { delete pending[cid]; resolve(null); }
                    }, 20000);
                  });
                  try {
                    if (window.__AndroidExtBridge) {
                      var senderMeta = JSON.stringify({
                        id: '$extId',
                        url: location.href,
                        frameId: 0,
                        tab: { id: $physicalTabId, windowId: 1, index: ${tabIndex.coerceAtLeast(0)}, active: true, url: location.href }
                      });
                      window.__AndroidExtBridge.routeMessage('$extId', cid, JSON.stringify(msg === undefined ? {} : msg), senderMeta);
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
                  removeListener: function(fn) { var i = msgListeners.indexOf(fn); if (i >= 0) msgListeners.splice(i, 1); },
                  hasListener: function(fn) { return msgListeners.indexOf(fn) >= 0; }
                }
              };
              window.chrome.storage = {
                local: makeStorageArea('local'),
                sync: makeStorageArea('sync'),
                session: makeStorageArea('session'),
                onChanged: {
                  addListener: function(fn){ if (typeof fn === 'function') storageChangedListeners.push(fn); },
                  removeListener: function(fn){ var i = storageChangedListeners.indexOf(fn); if (i >= 0) storageChangedListeners.splice(i, 1); }
                }
              };
              window.chrome.tabs = {
                query: function(q, cb){
                  var res = [];
                  try {
                    if (window.__AndroidExtBridge && typeof window.__AndroidExtBridge.queryTabs === 'function') {
                      res = JSON.parse(window.__AndroidExtBridge.queryTabs() || '[]');
                    }
                  } catch(e){}
                  if (typeof cb === 'function') { setTimeout(function(){ cb(res); }, 0); return; }
                  return Promise.resolve(res);
                },
                get: function(id, cb){
                  var tabObj = { id: Number(id) || $physicalTabId, windowId: 1, active: true, url: location.href };
                  if (typeof cb === 'function') { setTimeout(function(){ cb(tabObj); }, 0); return; }
                  return Promise.resolve(tabObj);
                },
                sendMessage: function(tabId, msg, optsOrCb, maybeCb){
                  var cb = typeof optsOrCb === 'function' ? optsOrCb : maybeCb;
                  if ($isBgFlag) {
                    var cid = 'tm_' + (seq++);
                    var p = new Promise(function(resolve, reject) {
                      pending[cid] = { resolve: resolve, reject: reject };
                      setTimeout(function(){ if (pending[cid]) { delete pending[cid]; resolve(null); } }, 15000);
                    });
                    try {
                      if (window.__AndroidExtBridge && typeof window.__AndroidExtBridge.sendTabMessage === 'function') {
                        window.__AndroidExtBridge.sendTabMessage('$extId', cid, Number(tabId) || 0, JSON.stringify(msg === undefined ? {} : msg));
                      } else {
                        window.__extResolveCallback(cid, true, 'null');
                      }
                    } catch(e) {
                      window.__extResolveCallback(cid, true, 'null');
                    }
                    if (typeof cb === 'function') { p.then(function(r){ cb(r); }, function(){ cb(null); }); return; }
                    return p;
                  }
                  return window.chrome.runtime.sendMessage(msg, cb);
                },
                onUpdated: { addListener: function(){}, removeListener: function(){} },
                onRemoved: { addListener: function(){}, removeListener: function(){} },
                onActivated: { addListener: function(){}, removeListener: function(){} }
              };
              window.chrome.scripting = window.chrome.scripting || {
                executeScript: function(){ return Promise.resolve([]); },
                insertCSS: function(){ return Promise.resolve(); },
                removeCSS: function(){ return Promise.resolve(); },
                registerContentScripts: function(){ return Promise.resolve(); }
              };
              window.chrome.webRequest = window.chrome.webRequest || {
                onBeforeRequest: { addListener: function(){}, removeListener: function(){} },
                onBeforeSendHeaders: { addListener: function(){}, removeListener: function(){} },
                onHeadersReceived: { addListener: function(){}, removeListener: function(){} },
                onCompleted: { addListener: function(){}, removeListener: function(){} }
              };
              window.chrome.declarativeNetRequest = window.chrome.declarativeNetRequest || {
                updateDynamicRules: function(){ return Promise.resolve(); },
                updateSessionRules: function(){ return Promise.resolve(); },
                getDynamicRules: function(){ return Promise.resolve([]); }
              };
              window.chrome.offscreen = window.chrome.offscreen || {
                createDocument: function(){ return Promise.resolve(); },
                closeDocument: function(){ return Promise.resolve(); },
                hasDocument: function(){ return Promise.resolve(false); }
              };
              window.chrome.alarms = window.chrome.alarms || {
                create: function(){},
                clear: function(n, cb){ if(cb) cb(true); return Promise.resolve(true); },
                onAlarm: { addListener: function(){} }
              };
              window.chrome.action = window.chrome.action || {
                setBadgeText: function(){},
                setBadgeBackgroundColor: function(){},
                setIcon: function(){},
                onClicked: { addListener: function(){} }
              };
              window.chrome.browserAction = window.chrome.action;
              window.chrome.contextMenus = window.chrome.contextMenus || {
                create: function(){},
                removeAll: function(cb){ if (cb) cb(); },
                onClicked: { addListener: function(){} }
              };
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
        fun getExtStorage(extId: String): String {
            return prefs.getString("ext_storage_$extId", "{}") ?: "{}"
        }

        @JavascriptInterface
        fun saveExtStorage(extId: String, json: String, changesJson: String, areaName: String) {
            prefs.edit().putString("ext_storage_$extId", json).apply()
            val changesB64 = Base64.encodeToString(changesJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val notifyJs = "if (window.__extNotifyStorageChanged) window.__extNotifyStorageChanged('$extId', atob('$changesB64'), '$areaName');"
            mainHandler.post {
                bgWebViews[extId]?.evaluateJavascript(notifyJs, null)
                for (wv in activePageWebViews.values) {
                    wv.evaluateJavascript(notifyJs, null)
                }
            }
        }

        @JavascriptInterface
        fun queryTabs(): String {
            val arr = JSONArray()
            for ((idx, _) in activePageWebViews) {
                arr.put(JSONObject().apply {
                    put("id", TAB_ID_BASE + idx)
                    put("windowId", 1)
                    put("index", idx)
                    put("active", true)
                    put("url", activePageUrls[idx] ?: "about:blank")
                })
            }
            return arr.toString()
        }

        @JavascriptInterface
        fun routeMessage(extId: String, callId: String, msgJson: String, senderJson: String) {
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
            pendingCallbacks[cbId] = { respJson ->
                val safe = Base64.encodeToString(respJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                mainHandler.post {
                    webViewProvider()?.evaluateJavascript(
                        "window.__extResolveCallback('$callId', true, atob('$safe'));",
                        null
                    )
                }
            }
            val msgB64 = Base64.encodeToString(msgJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            val senderB64 = Base64.encodeToString(senderJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            mainHandler.post {
                bgWv.evaluateJavascript(
                    "if (window.__extDispatchMessage) window.__extDispatchMessage('$extId', atob('$msgB64'), '$cbId', atob('$senderB64'));",
                    null
                )
            }
        }

        @JavascriptInterface
        fun sendTabMessage(extId: String, callId: String, tabId: Int, msgJson: String) {
            val targetWv = if (tabId >= TAB_ID_BASE) {
                activePageWebViews[tabId - TAB_ID_BASE]
            } else {
                activePageWebViews.values.firstOrNull()
            }
            if (targetWv == null) {
                mainHandler.post {
                    webViewProvider()?.evaluateJavascript(
                        "window.__extResolveCallback('$callId', true, 'null');",
                        null
                    )
                }
                return
            }
            val cbId = "tab_" + UUID.randomUUID().toString().take(8)
            pendingCallbacks[cbId] = { respJson ->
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
                targetWv.evaluateJavascript(
                    "if (window.__extDispatchMessage) window.__extDispatchMessage('$extId', atob('$msgB64'), '$cbId');",
                    null
                )
            }
        }

        @JavascriptInterface
        fun onMessageResponse(cbId: String, respJson: String) {
            pendingCallbacks.remove(cbId)?.invoke(respJson)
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

    private fun syncBackgroundHosts(installed: List<InstalledExtension>) {
        val enabledWithBg = installed.filter { it.enabled && it.backgroundScripts.isNotEmpty() }
        val activeIds = enabledWithBg.map { it.id }.toSet()

        for (id in bgWebViews.keys.toList()) {
            if (!activeIds.contains(id)) {
                bgWebViews.remove(id)?.let { wv ->
                    mainHandler.post { runCatching { wv.destroy() } }
                }
            }
        }

        for (ext in enabledWithBg) {
            if (!bgWebViews.containsKey(ext.id)) {
                mainHandler.post { createBackgroundHostWebView(ext) }
            }
        }
    }

    private fun createBackgroundHostWebView(ext: InstalledExtension) {
        if (bgWebViews.containsKey(ext.id) || ext.backgroundScripts.isEmpty()) return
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
                    val shim = buildContentScriptBridgeJs(ext.id, tabIndex = -1, isBackgroundOrPopup = true)
                    val scriptTags = ext.backgroundScripts.joinToString("\n") { rel ->
                        val clean = rel.trimStart('/')
                        if (ext.backgroundIsModule) {
                            "<script type=\"module\" src=\"$EXT_ORIGIN/${ext.id}/$clean\"></script>"
                        } else {
                            "<script src=\"$EXT_ORIGIN/${ext.id}/$clean\"></script>"
                        }
                    }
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
                              return window.__extNativeHttpFetch(url, init);
                            };
                          })();
                        </script>
                        $scriptTags
                        </head><body></body></html>
                    """.trimIndent()
                    return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(html.toByteArray(Charsets.UTF_8)))
                }
                return shouldInterceptExtensionRequest(request, injectBridgeInHtml = true)
            }
        }
        bgWebViews[ext.id] = wv
        wv.loadUrl("$EXT_ORIGIN/${ext.id}/__bg_host.html")
    }

    private fun performHttpFetch(url: String, method: String, headersJson: String, body: String): String {
        return runCatching {
            val client = buildHttpClient()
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
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                val ct = resp.header("Content-Type") ?: "application/octet-stream"
                JSONObject().apply {
                    put("status", resp.code)
                    put("statusText", resp.message)
                    put("headers", respHeaders)
                    put("contentType", ct)
                    put("bodyBase64", b64)
                }.toString()
            }
        }.getOrElse { err ->
            JSONObject().apply {
                put("status", 500)
                put("statusText", err.message ?: "Error")
                put("headers", JSONObject())
                put("contentType", "text/plain")
                put("bodyBase64", "")
            }.toString()
        }
    }

    private fun parseInstalledExtension(dir: File): InstalledExtension? {
        val manifestFile = File(dir, "manifest.json")
        if (!manifestFile.exists()) return null
        val rawManifest = runCatching { manifestFile.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        val json = runCatching { JSONObject(rawManifest) }.getOrNull() ?: return null

        val messages = loadLocaleMessages(dir, json.optString("default_locale", "en"))
        fun resolveMsg(raw: String): String {
            if (!raw.contains("__MSG_")) return raw
            return Regex("__MSG_([A-Za-z0-9_@]+)__").replace(raw) { m ->
                val key = m.groupValues[1]
                messages[key] ?: messages[key.lowercase(Locale.ROOT)] ?: m.value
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
        val bgScripts = mutableListOf<String>()
        var bgModule = false
        if (bgObj != null) {
            bgModule = bgObj.optString("type", "").equals("module", ignoreCase = true)
            val sw = bgObj.optString("service_worker", "")
            if (sw.isNotBlank()) {
                bgScripts.add(sw)
            } else {
                bgScripts.addAll(jsonArrayToStrings(bgObj.optJSONArray("scripts")))
            }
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
            backgroundScripts = bgScripts,
            backgroundIsModule = bgModule,
            manifestJson = rawManifest,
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
                    map[k.lowercase(Locale.ROOT)] = msg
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

    internal fun patternMatchesUrl(pattern: String, url: String): Boolean {
        val p = pattern.trim()
        if (p == "<all_urls>" || p == "*://*/*" || p == "https://*/*" || p == "http://*/*") {
            return url.startsWith("http://") || url.startsWith("https://")
        }
        val schemeSep = p.indexOf("://")
        if (schemeSep <= 0) {
            return wildcardRegex(p).matches(url)
        }
        val schemePat = p.substring(0, schemeSep).lowercase(Locale.ROOT)
        val rest = p.substring(schemeSep + 3)
        val pathSep = rest.indexOf('/')
        val hostPat = if (pathSep >= 0) rest.substring(0, pathSep) else rest
        val pathPat = if (pathSep >= 0) rest.substring(pathSep) else "/*"

        val schemeRegex = when (schemePat) {
            "*" -> "(?:http|https)"
            else -> Regex.escape(schemePat)
        }
        val hostRegex = when {
            hostPat == "*" -> "[^/:?#]+"
            hostPat.startsWith("*.") -> {
                val base = Regex.escape(hostPat.substring(2))
                "(?:[^/:?#]+\\.)?$base"
            }
            else -> Regex.escape(hostPat)
        }
        val pathRegex = wildcardToRegexBody(pathPat)
        val fullRegex = "^$schemeRegex://$hostRegex(?::\\d+)?$pathRegex$"
        return runCatching { Regex(fullRegex, RegexOption.IGNORE_CASE).matches(url) }.getOrDefault(false)
    }

    private fun wildcardToRegexBody(text: String): String {
        return buildString {
            for (ch in text) {
                when (ch) {
                    '*' -> append(".*")
                    '.', '?', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|', '\\' -> {
                        append('\\').append(ch)
                    }
                    else -> append(ch)
                }
            }
        }
    }

    private fun wildcardRegex(text: String): Regex {
        return Regex("^${wildcardToRegexBody(text)}$", RegexOption.IGNORE_CASE)
    }

    private fun guessMimeType(name: String): String {
        val lower = name.lowercase(Locale.ROOT)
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
