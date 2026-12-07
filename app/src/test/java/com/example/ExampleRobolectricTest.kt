package com.example

import android.content.Context
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.example.extensions.ExtensionManager
import com.example.model.CountryOption
import com.example.model.ProxyConfig
import com.example.model.SavedAccount
import com.example.model.TabSlotId
import com.example.storage.AppVaultStorage
import com.example.util.TotpGenerator
import com.example.util.XlsxExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class ExampleRobolectricTest {

    @Test
    fun `app metadata and bundled extension assets are intact`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Meta Auto", context.getString(R.string.app_name))

        val requiredAssets = listOf(
            "extension/background.js",
            "extension/helpers.js",
            "extension/mail.js",
            "extension/totp.js",
            "extension/xlsx.js",
            "extension/manifest.json",
            "extension/chrome_bridge.js",
            "extension/engine.html",
            "extension/assets/selfie.jpg"
        )
        for (asset in requiredAssets) {
            context.assets.open(asset).use { stream ->
                val bytes = stream.readBytes()
                assertTrue("Missing or empty asset: $asset", bytes.isNotEmpty())
            }
        }
    }

    @Test
    fun `run 20x stress test across vault storage, extension manager, totp, xlsx, and 4-tab isolation`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = AppVaultStorage(context)
        val extManager = ExtensionManager(context)

        for (run in 1..20) {
            // 1. Per-tab chrome.storage.local isolation for T1..T4
            for (slot in TabSlotId.entries) {
                storage.chromeStorageSet(
                    slot,
                    """{"currentTabId":${1000 * (slot.index + 1) + run},"workerState":{"isRunning":true,"taskCount":$run}}"""
                )
            }
            for (slot in TabSlotId.entries) {
                val readBack = storage.chromeStorageGet(slot, """["currentTabId"]""")
                assertTrue(readBack.contains("${1000 * (slot.index + 1) + run}"))
            }

            // 2. Shared Vault saving + deduplication
            val phone = "+1202555${run.toString().padStart(4, '0')}"
            val twoFa = "JBSWY3DPEHPK3PXP"
            storage.chromeStorageSet(
                TabSlotId.entries[run % 4],
                """
                {
                  "savedAccounts": [
                    {
                      "phone": "$phone",
                      "password": "Pass#$run",
                      "twoFaKey": "$twoFa",
                      "initialGmail": "init$run@gmail.com",
                      "email": "temp$run@tempmail.plus",
                      "username": "user_$run",
                      "country": "US",
                      "createdAt": "2026-12-07"
                    }
                  ]
                }
                """.trimIndent()
            )
            assertEquals(run, storage.savedAccounts.value.size)

            // 3. TOTP RFC 6238 verification (secret "12345678901234567890" at T=59s -> 287082)
            val rfcTotp = TotpGenerator.generateCode("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", timestampMs = 59_000L)
            assertEquals("287082", rfcTotp)
            val sampleTotp = TotpGenerator.generateCode(twoFa, timestampMs = 59_000L)
            assertEquals(6, sampleTotp.length)
            assertTrue(sampleTotp.all { it.isDigit() })

            // 4. XLSX OOXML generation verification
            val xlsxBytes = XlsxExporter.buildAccountsXlsxBytes(storage.savedAccounts.value)
            assertTrue(xlsxBytes.size > 400)
            val entries = mutableListOf<String>()
            ZipInputStream(ByteArrayInputStream(xlsxBytes)).use { zis ->
                var e = zis.nextEntry
                while (e != null) {
                    entries.add(e.name)
                    e = zis.nextEntry
                }
            }
            assertTrue(entries.contains("xl/worksheets/sheet1.xml"))
            assertTrue(entries.contains("xl/workbook.xml"))

            // 5. Country & Proxy state updates
            val country = CountryOption.entries[run % CountryOption.entries.size]
            storage.setCountry(country)
            assertEquals(country, storage.country.value)
            storage.setProxyConfig(ProxyConfig(enabled = run % 2 == 0, host = "127.0.0.1", port = 8080 + run))
            assertEquals(8080 + run, storage.proxyConfig.value.port)

            // 6. Extension .zip and CRX3 import + toggle + remove
            val archiveBytes = if (run % 2 == 0) {
                buildFakeCrx3ExtensionZip("Solver Run $run")
            } else {
                buildFakeExtensionZip("Solver Run $run")
            }
            val imported = extManager.importExtensionFromBytes(archiveBytes).getOrThrow()
            assertEquals("Solver Run $run", imported.name)
            assertEquals(1, imported.contentScripts.size)
            assertTrue(imported.contentScripts.first().allFrames)

            extManager.toggleExtension(imported.id, false)
            assertFalse(extManager.extensions.value.first { it.id == imported.id }.enabled)

            extManager.toggleExtension(imported.id, true)
            assertTrue(extManager.extensions.value.first { it.id == imported.id }.enabled)

            val files = extManager.listExtensionFiles(imported)
            assertTrue(files.any { it.first == "manifest.json" })
            assertTrue(files.any { it.first == "content.js" })

            extManager.removeExtension(imported.id)
            assertTrue(extManager.extensions.value.none { it.id == imported.id })
        }

        storage.deleteAllAccounts()
        assertTrue(storage.savedAccounts.value.isEmpty())
    }

    @Test
    fun `webview zoom support is disabled and cache directories are prepared`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.example.engine.TabAutomationController.ensureWebViewCacheDirs(context)
        val defaultJsCache = java.io.File(context.cacheDir, "WebView/Default/HTTP Cache/Code Cache/js")
        assertTrue(defaultJsCache.exists() && defaultJsCache.isDirectory)
        for (i in 1..4) {
            val profileJsCache = java.io.File(context.cacheDir, "WebView/tab_profile_$i/HTTP Cache/Code Cache/js")
            assertTrue(profileJsCache.exists() && profileJsCache.isDirectory)
        }
        val wv = WebView(context)
        wv.settings.setSupportZoom(false)
        wv.settings.builtInZoomControls = false
        wv.settings.displayZoomControls = false
        assertFalse(wv.settings.supportZoom())
        assertFalse(wv.settings.builtInZoomControls)
        assertNotNull(wv.settings.userAgentString)
    }

    private fun buildFakeExtensionZip(name: String): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            val manifest = """
                {
                  "manifest_version": 3,
                  "name": "__MSG_extName__",
                  "version": "1.0.0",
                  "description": "Auto recaptcha solver",
                  "default_locale": "en",
                  "content_scripts": [
                    {
                      "matches": ["<all_urls>"],
                      "js": ["content.js"],
                      "all_frames": true,
                      "run_at": "document_idle"
                    }
                  ]
                }
            """.trimIndent()
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifest.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("_locales/en/messages.json"))
            zos.write("""{"extName":{"message":"$name"}}""".toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("content.js"))
            zos.write("console.log('solver ready');".toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
        return baos.toByteArray()
    }

    private fun buildFakeCrx3ExtensionZip(name: String): ByteArray {
        val zip = buildFakeExtensionZip(name)
        val dummyProtoHeader = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val hdr = ByteBuffer.allocate(12 + dummyProtoHeader.size).order(ByteOrder.LITTLE_ENDIAN)
        hdr.put('C'.code.toByte())
        hdr.put('r'.code.toByte())
        hdr.put('2'.code.toByte())
        hdr.put('4'.code.toByte())
        hdr.putInt(3)
        hdr.putInt(dummyProtoHeader.size)
        hdr.put(dummyProtoHeader)
        return hdr.array() + zip
    }

    @Test
    fun `chrome match patterns, full script reads, and iframe injection work without Sec-Fetch-Dest`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val extManager = ExtensionManager(context)

        // 1. Chrome URL pattern matching including bare & subdomain hosts
        assertTrue(extManager.patternMatchesUrl("*://*.google.com/recaptcha/*", "https://www.google.com/recaptcha/api2/bframe?hl=en"))
        assertTrue(extManager.patternMatchesUrl("*://*.google.com/recaptcha/*", "https://google.com/recaptcha/api2/anchor"))
        assertTrue(extManager.patternMatchesUrl("*://*.recaptcha.net/recaptcha/*", "https://www.recaptcha.net/recaptcha/api2/bframe"))
        assertFalse(extManager.patternMatchesUrl("*://*.google.com/recaptcha/*", "https://www.meta.ai/"))

        // 2. Large (> 256 KB) JS extension bundle is NOT truncated when reading full text
        val bigPayload = "// header\n" + "var x=1;\n".repeat(40_000) + "\n// tail_marker"
        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                val manifest = """
                    {
                      "manifest_version": 3,
                      "name": "Captcha GoG Test",
                      "version": "1.0.0",
                      "content_scripts": [
                        {
                          "matches": ["*://127.0.0.1/*", "*://*.google.com/recaptcha/*"],
                          "js": ["solver.js"],
                          "all_frames": true,
                          "run_at": "document_idle"
                        }
                      ]
                    }
                """.trimIndent()
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(manifest.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("solver.js"))
                zos.write(bigPayload.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            baos.toByteArray()
        }
        val ext = extManager.importExtensionFromBytes(zipBytes).getOrThrow()
        val fullRead = extManager.readExtensionFileFullText(ext, "solver.js")
        assertTrue(fullRead.endsWith("// tail_marker"))
        assertFalse(fullRead.contains("[truncated]"))

        // 3. Local HTTP server simulating a reCAPTCHA iframe with CSP header (no Sec-Fetch-Dest in Android WebView!)
        val server = java.net.ServerSocket(0)
        val port = server.localPort
        val serverThread = Thread {
            runCatching {
                server.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val html = "<html><head><title>reCAPTCHA</title></head><body><div id='rc-imageselect'></div></body></html>"
                    val resp = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: text/html; charset=utf-8\r\n" +
                        "Content-Security-Policy: script-src 'self'\r\n" +
                        "Content-Length: ${html.toByteArray().size}\r\n" +
                        "Connection: close\r\n\r\n$html"
                    sock.getOutputStream().write(resp.toByteArray(Charsets.UTF_8))
                    sock.getOutputStream().flush()
                }
            }
        }
        serverThread.start()

        val fakeRequest = object : android.webkit.WebResourceRequest {
            override fun getUrl() = android.net.Uri.parse("http://127.0.0.1:$port/recaptcha/api2/bframe?hl=en")
            override fun isForMainFrame() = false
            override fun isRedirect() = false
            override fun hasGesture() = false
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = mapOf("Accept" to "text/html,application/xhtml+xml")
        }

        val intercepted = extManager.maybeInterceptIframeContentScripts(fakeRequest, tabIndex = 2) { null }
        server.close()
        serverThread.join(2000)

        assertNotNull("Expected iframe HTML interception even without Sec-Fetch-Dest", intercepted)
        val bodyHtml = intercepted!!.data.bufferedReader().readText()
        assertTrue(bodyHtml.contains("__lemurExtShimmed"))
        assertTrue(bodyHtml.contains("https://app-ext.local/${ext.id}/solver.js"))
        assertFalse(intercepted.responseHeaders.keys.any { it.equals("Content-Security-Policy", ignoreCase = true) })

        extManager.removeExtension(ext.id)
    }

    @Test
    fun `tab cycle reset keeps new meta url and avoids reverting to stale about blank`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val storage = AppVaultStorage(context)
        val extManager = ExtensionManager(context)
        val controller = com.example.engine.TabAutomationController(
            context = context,
            slot = TabSlotId.T3,
            storage = storage,
            extensionManager = extManager,
            onLog = {}
        )
        try {
            val bridge = controller.AndroidEngineBridge()
            bridge.tabsCreate("c1", """{"url":"about:blank","active":true}""")
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("about:blank", controller.state.value.currentUrl)

            bridge.clearBrowsingData("c2", """{"origins":["https://www.meta.ai"]}""", """{"cookies":true}""")
            bridge.tabsUpdate("c3", 3002, """{"url":"https://www.meta.ai/","active":true}""")
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

            assertEquals("https://www.meta.ai/", controller.state.value.currentUrl)
            // Simulate stale about:blank onPageFinished callback arriving after tabsUpdate("https://www.meta.ai/")
            controller.pageWebView.webViewClient.onPageFinished(controller.pageWebView, "about:blank")
            assertEquals("https://www.meta.ai/", controller.state.value.currentUrl)
        } finally {
            controller.destroy()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }
}
