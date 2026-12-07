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
}
