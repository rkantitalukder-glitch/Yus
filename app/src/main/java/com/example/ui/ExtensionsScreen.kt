package com.example.ui

import android.annotation.SuppressLint
import android.graphics.BitmapFactory
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.extensions.ExtensionManager
import com.example.model.InstalledExtension
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DangerRed
import com.example.ui.theme.DeepBlue
import com.example.ui.theme.EmeraldAccent
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.SpaceBg
import com.example.ui.theme.SpaceCardBorder
import com.example.ui.theme.SpaceSurface
import com.example.ui.theme.SpaceSurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.io.File
import java.util.Locale

@Composable
fun ExtensionsScreen(
    extensions: List<InstalledExtension>,
    extensionManager: ExtensionManager,
    onAddExtensionClick: () -> Unit,
    onToggleExtension: (String, Boolean) -> Unit,
    onRemoveExtension: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var settingsTarget by remember { mutableStateOf<InstalledExtension?>(null) }
    var filesTarget by remember { mutableStateOf<InstalledExtension?>(null) }

    val enabledCount = extensions.count { it.enabled }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(SpaceBg)
            .padding(horizontal = 14.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))

        // Header matching Screenshot 2
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Browser Extensions",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Lemur-style MV3/MV2 runtime active across all 4 WebView tabs",
                    style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                shape = RoundedCornerShape(50),
                color = EmeraldAccent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.55f))
            ) {
                Text(
                    text = "$enabledCount Active • 4 Tabs",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = EmeraldAccent,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Full-width Emerald CTA Button
        Surface(
            onClick = onAddExtensionClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("add_extension_button"),
            shape = RoundedCornerShape(14.dp),
            color = EmeraldAccent
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.AddCircleOutline,
                    contentDescription = "Add Extension",
                    tint = Color(0xFF042117),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Add Extension (.zip / .crx)",
                    style = MaterialTheme.typography.titleSmall.copy(
                        color = Color(0xFF042117),
                        fontWeight = FontWeight.Bold
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (extensions.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                color = SpaceSurface,
                border = BorderStroke(1.dp, SpaceCardBorder)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Extension,
                        contentDescription = null,
                        tint = NeonPurple,
                        modifier = Modifier.size(38.dp)
                    )
                    Text(
                        text = "No Extensions Installed",
                        style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary)
                    )
                    Text(
                        text = "Tap Add Extension (.zip / .crx) to install a Captcha Solver or automation helper. Enabled extensions auto-inject across T1, T2, T3, and T4.",
                        style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 86.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(extensions, key = { it.id }) { ext ->
                    ExtensionCard(
                        ext = ext,
                        onToggle = { enabled -> onToggleExtension(ext.id, enabled) },
                        onOpenSettings = { settingsTarget = ext },
                        onOpenFiles = { filesTarget = ext },
                        onDelete = { onRemoveExtension(ext.id) }
                    )
                }
            }
        }
    }

    settingsTarget?.let { target ->
        ExtensionSettingsDialog(
            ext = target,
            extensionManager = extensionManager,
            onDismiss = { settingsTarget = null }
        )
    }

    filesTarget?.let { target ->
        ExtensionFilesDialog(
            ext = target,
            extensionManager = extensionManager,
            onDismiss = { filesTarget = null }
        )
    }
}

@Composable
private fun ExtensionCard(
    ext: InstalledExtension,
    onToggle: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFiles: () -> Unit,
    onDelete: () -> Unit
) {
    val iconBitmap = remember(ext.id, ext.iconRelativePath) {
        ext.iconRelativePath?.let { rel ->
            val f = File(ext.installDirPath, rel)
            if (f.exists()) runCatching { BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() }.getOrNull()
            else null
        }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("extension_card_${ext.id}"),
        shape = RoundedCornerShape(18.dp),
        color = SpaceSurface,
        border = BorderStroke(
            1.dp,
            if (ext.enabled) EmeraldAccent.copy(alpha = 0.45f) else SpaceCardBorder
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (iconBitmap != null) {
                    Image(
                        bitmap = iconBitmap,
                        contentDescription = ext.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(NeonPurple.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Extension,
                            contentDescription = ext.name,
                            tint = NeonPurple,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = ext.name,
                            style = MaterialTheme.typography.titleMedium.copy(
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = CyanAccent.copy(alpha = 0.16f),
                            border = BorderStroke(1.dp, CyanAccent.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = "v${ext.version}",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = CyanAccent,
                                    fontFamily = JetBrainsMonoFont
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = ext.description,
                        style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Switch(
                    checked = ext.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("extension_toggle_${ext.id}"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color(0xFF071B15),
                        checkedTrackColor = EmeraldAccent,
                        uncheckedThumbColor = TextSecondary,
                        uncheckedTrackColor = SpaceBg
                    )
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Info chips row: 4 Tabs Active | Script Rule(s) | Files & Size
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (ext.enabled) EmeraldAccent.copy(alpha = 0.15f) else SpaceBg,
                    border = BorderStroke(
                        1.dp,
                        if (ext.enabled) EmeraldAccent.copy(alpha = 0.5f) else SpaceCardBorder
                    )
                ) {
                    Text(
                        text = if (ext.enabled) "4 Tabs Active" else "Paused",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        style = TextStyle(
                            color = if (ext.enabled) EmeraldAccent else TextMuted,
                            fontFamily = JetBrainsMonoFont,
                            fontSize = 11.sp
                        )
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = SpaceBg,
                    border = BorderStroke(1.dp, SpaceCardBorder)
                ) {
                    Text(
                        text = "${ext.contentScripts.size} Script Rule(s)",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        style = TextStyle(
                            color = TextSecondary,
                            fontFamily = JetBrainsMonoFont,
                            fontSize = 11.sp
                        )
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = SpaceBg,
                    border = BorderStroke(1.dp, SpaceCardBorder)
                ) {
                    Text(
                        text = "${ext.fileCount} Files • ${formatBytes(ext.totalBytes)}",
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        style = TextStyle(
                            color = TextSecondary,
                            fontFamily = JetBrainsMonoFont,
                            fontSize = 11.sp
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Settings | Files | Delete row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("extension_settings_${ext.id}"),
                    shape = RoundedCornerShape(12.dp),
                    color = DeepBlue.copy(alpha = 0.24f),
                    border = BorderStroke(1.dp, DeepBlue.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = "Settings",
                            tint = Color(0xFF7DD3FC),
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Settings",
                            style = MaterialTheme.typography.labelLarge.copy(
                                color = Color(0xFFBAE6FD),
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                    }
                }

                Surface(
                    onClick = onOpenFiles,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .testTag("extension_files_${ext.id}"),
                    shape = RoundedCornerShape(12.dp),
                    color = SpaceBg,
                    border = BorderStroke(1.dp, SpaceCardBorder)
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = "Files",
                            tint = NeonPurple,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Files",
                            style = MaterialTheme.typography.labelLarge.copy(
                                color = TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        )
                    }
                }

                Surface(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("extension_delete_${ext.id}"),
                    shape = RoundedCornerShape(12.dp),
                    color = SpaceBg,
                    border = BorderStroke(1.dp, DangerRed.copy(alpha = 0.35f))
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.DeleteOutline,
                            contentDescription = "Delete extension",
                            tint = DangerRed,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ExtensionSettingsDialog(
    ext: InstalledExtension,
    extensionManager: ExtensionManager,
    onDismiss: () -> Unit
) {
    val pageRel = ext.popupPage ?: ext.optionsPage
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .height(520.dp),
            shape = RoundedCornerShape(18.dp),
            color = SpaceSurface,
            border = BorderStroke(1.dp, SpaceCardBorder)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${ext.name} Settings",
                            style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = pageRel ?: "Manifest v${ext.manifestVersion}",
                            style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = TextSecondary
                        )
                    }
                }
                HorizontalDivider(color = SpaceCardBorder)

                if (pageRel != null) {
                    AndroidView(
                        factory = { ctx ->
                            com.example.engine.TabAutomationController.ensureWebViewCacheDirs(ctx)
                            WebView(ctx).apply {
                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    setSupportZoom(false)
                                    mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                }
                                addJavascriptInterface(
                                    extensionManager.PageExtensionJsBridge { this },
                                    "__AndroidExtBridge"
                                )
                                webViewClient = object : WebViewClient() {
                                    override fun shouldInterceptRequest(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): WebResourceResponse? {
                                        return extensionManager.shouldInterceptExtensionRequest(
                                            request,
                                            injectBridgeInHtml = true
                                        ) ?: super.shouldInterceptRequest(view, request)
                                    }

                                    override fun onPageStarted(
                                        view: WebView?,
                                        url: String?,
                                        favicon: android.graphics.Bitmap?
                                    ) {
                                        super.onPageStarted(view, url, favicon)
                                        evaluateJavascript(
                                            extensionManager.buildContentScriptBridgeJs(
                                                ext.id,
                                                tabIndex = -1,
                                                isBackgroundOrPopup = true
                                            ),
                                            null
                                        )
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        evaluateJavascript(
                                            extensionManager.buildContentScriptBridgeJs(
                                                ext.id,
                                                tabIndex = -1,
                                                isBackgroundOrPopup = true
                                            ),
                                            null
                                        )
                                    }
                                }
                                val cleanRel = pageRel.trimStart('/')
                                loadUrl("${ExtensionManager.EXT_ORIGIN}/${ext.id}/$cleanRel")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "This extension does not declare a popup or options HTML page. Its content scripts and background worker run automatically across T1–T4.",
                            style = MaterialTheme.typography.bodyMedium.copy(color = TextSecondary)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ExtensionFilesDialog(
    ext: InstalledExtension,
    extensionManager: ExtensionManager,
    onDismiss: () -> Unit
) {
    val files = remember(ext.id) { extensionManager.listExtensionFiles(ext) }
    var selectedPath by remember { mutableStateOf<String?>(null) }
    var previewText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SpaceSurface,
        title = {
            Text(
                text = if (selectedPath == null) "${ext.name} (${files.size} Files)" else selectedPath!!,
                style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            if (selectedPath == null) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(files) { (rel, size) ->
                        Surface(
                            onClick = {
                                selectedPath = rel
                                previewText = extensionManager.readExtensionFileText(ext, rel)
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = SpaceBg,
                            border = BorderStroke(1.dp, SpaceCardBorder)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = rel,
                                    style = TextStyle(
                                        color = TextPrimary,
                                        fontFamily = JetBrainsMonoFont,
                                        fontSize = 11.sp
                                    ),
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = formatBytes(size),
                                    style = TextStyle(
                                        color = TextMuted,
                                        fontFamily = JetBrainsMonoFont,
                                        fontSize = 10.sp
                                    )
                                )
                            }
                        }
                    }
                }
            } else {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = SpaceBg,
                    border = BorderStroke(1.dp, SpaceCardBorder)
                ) {
                    Text(
                        text = previewText.ifBlank { "[Binary or empty file]" },
                        modifier = Modifier
                            .padding(10.dp)
                            .verticalScroll(rememberScrollState()),
                        style = TextStyle(
                            color = TextSecondary,
                            fontFamily = JetBrainsMonoFont,
                            fontSize = 11.sp
                        )
                    )
                }
            }
        },
        confirmButton = {
            if (selectedPath != null) {
                TextButton(onClick = { selectedPath = null }) {
                    Text("Back to Files", color = CyanAccent)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = TextSecondary)
            }
        }
    )
}

private fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
