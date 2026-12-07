package com.example.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Key
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.SavedAccount
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.DangerRed
import com.example.ui.theme.EmeraldAccent
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.NeonOrange
import com.example.ui.theme.NeonPurple
import com.example.ui.theme.SpaceBg
import com.example.ui.theme.SpaceCardBorder
import com.example.ui.theme.SpaceSurface
import com.example.ui.theme.SpaceSurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.TotpGenerator
import kotlinx.coroutines.delay

@Composable
fun VaultScreen(
    accounts: List<SavedAccount>,
    onDownloadXlsx: () -> Unit,
    onExportAsUri: () -> Unit,
    onDeleteAccount: (SavedAccount) -> Unit,
    onDeleteAll: () -> Unit,
    onShowCopiedFeedback: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showClearConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            nowMs = System.currentTimeMillis()
            delay(1000L)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(SpaceBg)
            .padding(horizontal = 14.dp)
    ) {
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Credential Vault",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Saved Meta accounts & 2FA TOTP keys",
                    style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                )
            }

            Surface(
                shape = RoundedCornerShape(50),
                color = NeonPurple.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, NeonPurple.copy(alpha = 0.55f))
            ) {
                Text(
                    text = "${accounts.size} Saved",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Export & Clear Action Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onDownloadXlsx,
                modifier = Modifier
                    .weight(1f)
                    .height(46.dp)
                    .testTag("vault_download_xlsx"),
                shape = RoundedCornerShape(14.dp),
                color = Color.Transparent
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.horizontalGradient(listOf(NeonPurple, NeonOrange))),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Download XLSX",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Download XLSX",
                        style = MaterialTheme.typography.labelLarge.copy(
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }

            Surface(
                onClick = onExportAsUri,
                modifier = Modifier
                    .height(46.dp)
                    .testTag("vault_export_as"),
                shape = RoundedCornerShape(14.dp),
                color = SpaceSurface,
                border = BorderStroke(1.dp, SpaceCardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FileOpen,
                        contentDescription = "Export As",
                        tint = CyanAccent,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = "Save As",
                        style = MaterialTheme.typography.labelLarge.copy(
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                }
            }

            Surface(
                onClick = { if (accounts.isNotEmpty()) showClearConfirm = true },
                modifier = Modifier
                    .size(46.dp)
                    .testTag("vault_clear_all"),
                shape = RoundedCornerShape(14.dp),
                color = SpaceSurface,
                border = BorderStroke(1.dp, DangerRed.copy(alpha = 0.4f))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "Clear all accounts",
                        tint = DangerRed,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        if (accounts.isEmpty()) {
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
                        imageVector = Icons.Default.Inventory2,
                        contentDescription = null,
                        tint = CyanAccent,
                        modifier = Modifier.size(38.dp)
                    )
                    Text(
                        text = "Vault is Empty",
                        style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary)
                    )
                    Text(
                        text = "Completed Meta accounts with phone, password, and 2FA keys from T1–T4 will automatically appear here for live TOTP codes and XLSX export.",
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
                itemsIndexed(accounts.reversed(), key = { idx, item -> "${idx}_${item.dedupKey}" }) { index, acc ->
                    VaultAccountCard(
                        displayIndex = accounts.size - index,
                        account = acc,
                        nowMs = nowMs,
                        onCopy = { label, value ->
                            clipboard.setText(AnnotatedString(value))
                            onShowCopiedFeedback("Copied $label")
                        },
                        onDelete = { onDeleteAccount(acc) }
                    )
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            containerColor = SpaceSurface,
            title = {
                Text(
                    text = "Clear All Saved Accounts?",
                    style = MaterialTheme.typography.titleMedium.copy(color = TextPrimary)
                )
            },
            text = {
                Text(
                    text = "This removes all ${accounts.size} saved accounts and 2FA keys from the Vault.",
                    style = MaterialTheme.typography.bodySmall.copy(color = TextSecondary)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirm = false
                        onDeleteAll()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = DangerRed)
                ) {
                    Text("Delete All", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text("Cancel", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun VaultAccountCard(
    displayIndex: Int,
    account: SavedAccount,
    nowMs: Long,
    onCopy: (String, String) -> Unit,
    onDelete: () -> Unit
) {
    val totpCode = remember(account.twoFaKey, nowMs / 30000L) {
        runCatching { TotpGenerator.generateCode(account.twoFaKey, nowMs) }.getOrDefault("------")
    }
    val remaining = TotpGenerator.remainingSeconds(nowMs)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = SpaceSurface,
        border = BorderStroke(1.dp, SpaceCardBorder)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = NeonPurple.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, NeonPurple.copy(alpha = 0.5f))
                    ) {
                        Text(
                            text = "#$displayIndex • ${account.country.ifBlank { "US" }}",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = TextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                    if (account.username.isNotBlank()) {
                        Text(
                            text = "@${account.username}",
                            style = MaterialTheme.typography.labelMedium.copy(color = CyanAccent),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Delete account",
                        tint = DangerRed,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Live 2FA TOTP Banner
            Surface(
                onClick = { if (totpCode != "------") onCopy("2FA Code", totpCode) },
                shape = RoundedCornerShape(12.dp),
                color = SpaceBg,
                border = BorderStroke(1.dp, EmeraldAccent.copy(alpha = 0.45f))
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Key,
                                contentDescription = "2FA TOTP",
                                tint = EmeraldAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "LIVE 2FA CODE",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = EmeraldAccent,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                        Text(
                            text = "${remaining}s",
                            style = TextStyle(
                                color = if (remaining <= 5) NeonOrange else TextSecondary,
                                fontFamily = JetBrainsMonoFont,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (totpCode.length == 6) {
                                "${totpCode.substring(0, 3)} ${totpCode.substring(3)}"
                            } else {
                                totpCode
                            },
                            style = TextStyle(
                                color = TextPrimary,
                                fontFamily = JetBrainsMonoFont,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 2.sp
                            )
                        )
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = "Copy 2FA code",
                            tint = EmeraldAccent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { remaining / 30f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp)),
                        color = if (remaining <= 5) NeonOrange else EmeraldAccent,
                        trackColor = SpaceSurfaceElevated
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            CredentialRow(
                label = "Phone",
                value = account.phone,
                onCopy = { onCopy("Phone", account.phone) }
            )
            CredentialRow(
                label = "Password",
                value = account.password,
                onCopy = { onCopy("Password", account.password) }
            )
            CredentialRow(
                label = "2FA Secret",
                value = account.twoFaKey,
                onCopy = { onCopy("2FA Key", account.twoFaKey) }
            )
            if (account.email.isNotBlank()) {
                CredentialRow(
                    label = "Temp Mail",
                    value = account.email,
                    onCopy = { onCopy("Temp Mail", account.email) }
                )
            }
            if (account.initialGmail.isNotBlank()) {
                CredentialRow(
                    label = "Initial Gmail",
                    value = account.initialGmail,
                    onCopy = { onCopy("Initial Gmail", account.initialGmail) }
                )
            }
        }
    }
}

@Composable
private fun CredentialRow(
    label: String,
    value: String,
    onCopy: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(color = TextMuted),
            modifier = Modifier.width(86.dp)
        )
        Text(
            text = value,
            style = TextStyle(
                color = TextPrimary,
                fontFamily = JetBrainsMonoFont,
                fontSize = 12.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = onCopy,
            modifier = Modifier.size(32.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ContentCopy,
                contentDescription = "Copy $label",
                tint = TextSecondary,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}
