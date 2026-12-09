package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ScanConfig
import com.example.model.ScanPreset
import com.example.ui.components.EngineBadge
import com.example.ui.components.GlassPanel
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.GoldBorder
import com.example.ui.theme.GoldBright
import com.example.ui.theme.GoldTint
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StatusBad
import com.example.ui.theme.StatusBadBg
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.SurfaceInput
import com.example.ui.theme.TextDim
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary

@Composable
fun SettingsScreen(
    config: ScanConfig,
    autoRunHybrid: Boolean,
    xrayReady: Boolean,
    xrayVersion: String,
    xrayMajorVersion: Int,
    onUpdateConfig: (ScanConfig) -> Unit,
    onToggleAutoRunHybrid: (Boolean) -> Unit,
    onResetDefaults: () -> Unit,
    onFullReset: () -> Unit,
    scrollState: ScrollState,
    modifier: Modifier = Modifier
) {
    val activePreset = remember(config) { config.detectPreset() }
    var pendingResetType by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Card 1: Mode Selector (HYBRID vs STRICT) + Automation
        GlassPanel(
            title = "Scan Profile & Automation",
            headerAction = {
                EngineBadge(xrayReady = xrayReady, version = xrayVersion)
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "SELECT SCAN MODE",
                        style = MaterialTheme.typography.labelMedium,
                        color = TextMuted
                    )
                    if (activePreset == ScanPreset.CUSTOM) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(99.dp))
                                .background(StatusInfoBg)
                                .padding(horizontal = 10.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "CUSTOM TUNING",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp,
                                color = StatusInfo
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    PresetSelectorCard(
                        title = "HYBRID",
                        badge = "≤ 5000ms",
                        description = "Fast broad scan · 160 threads · 32KB DL / 16KB UL",
                        selected = activePreset == ScanPreset.HYBRID,
                        onClick = {
                            val p = ScanConfig.hybridPreset()
                            onUpdateConfig(
                                config.copy(
                                    maxConcurrency = p.maxConcurrency,
                                    tcpTimeoutSec = p.tcpTimeoutSec,
                                    httpTimeoutSec = p.httpTimeoutSec,
                                    latencyLimitMs = p.latencyLimitMs,
                                    jitterLimitMs = p.jitterLimitMs,
                                    latencySamples = p.latencySamples,
                                    downloadBytes = p.downloadBytes,
                                    uploadBytes = p.uploadBytes,
                                    minDownloadBytes = p.minDownloadBytes,
                                    minUploadBytes = p.minUploadBytes,
                                    minThroughputKbps = p.minThroughputKbps,
                                    xrayStartTimeoutSec = p.xrayStartTimeoutSec
                                )
                            )
                        },
                        modifier = Modifier.weight(1f).testTag("preset_hybrid_button")
                    )

                    PresetSelectorCard(
                        title = "STRICT",
                        badge = "≤ 600ms",
                        description = "High quality · 3 ping samples · 64KB DL / 32KB UL",
                        selected = activePreset == ScanPreset.STRICT,
                        onClick = {
                            val p = ScanConfig.strictPreset()
                            onUpdateConfig(
                                config.copy(
                                    maxConcurrency = p.maxConcurrency,
                                    tcpTimeoutSec = p.tcpTimeoutSec,
                                    httpTimeoutSec = p.httpTimeoutSec,
                                    latencyLimitMs = p.latencyLimitMs,
                                    jitterLimitMs = p.jitterLimitMs,
                                    latencySamples = p.latencySamples,
                                    downloadBytes = p.downloadBytes,
                                    uploadBytes = p.uploadBytes,
                                    minDownloadBytes = p.minDownloadBytes,
                                    minUploadBytes = p.minUploadBytes,
                                    minThroughputKbps = p.minThroughputKbps,
                                    xrayStartTimeoutSec = p.xrayStartTimeoutSec
                                )
                            )
                        },
                        modifier = Modifier.weight(1f).testTag("preset_strict_button")
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SurfaceInput)
                        .border(1.dp, SubtleBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "Auto-Run Hybrid Verification",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        Text(
                            text = "Automatically run TCP → Xray Ping → Payload → Browser test right after extraction finishes",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    }
                    Switch(
                        checked = autoRunHybrid,
                        onCheckedChange = onToggleAutoRunHybrid,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBg,
                            checkedTrackColor = GoldAccent,
                            uncheckedThumbColor = TextMuted,
                            uncheckedTrackColor = SurfaceInput
                        )
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SurfaceInput)
                        .border(1.dp, SubtleBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "Auto-Calibrate From Network",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        Text(
                            text = "Pre-flight chooses timeouts, data caps, and concurrency from Wi-Fi / cellular / DPI health",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    }
                    Switch(
                        checked = config.autoCalibrate,
                        onCheckedChange = { onUpdateConfig(config.copy(autoCalibrate = it)) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBg,
                            checkedTrackColor = GoldAccent,
                            uncheckedThumbColor = TextMuted,
                            uncheckedTrackColor = SurfaceInput
                        )
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SurfaceInput)
                        .border(1.dp, SubtleBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "Metered / Data-Saver Caps",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        Text(
                            text = "Use 16KB DL / 8KB UL even on Wi-Fi to reduce mobile data usage",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    }
                    Switch(
                        checked = config.dataSaver,
                        onCheckedChange = { onUpdateConfig(config.copy(dataSaver = it)) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBg,
                            checkedTrackColor = GoldAccent,
                            uncheckedThumbColor = TextMuted,
                            uncheckedTrackColor = SurfaceInput
                        )
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(SurfaceInput)
                        .border(1.dp, SubtleBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "Browser Content Check",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = TextPrimary
                        )
                        Text(
                            text = "Fetch a real HTML page through each node to reject DPI/spoofed block pages",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    }
                    Switch(
                        checked = config.browserCheckEnabled,
                        onCheckedChange = { onUpdateConfig(config.copy(browserCheckEnabled = it)) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBg,
                            checkedTrackColor = GoldAccent,
                            uncheckedThumbColor = TextMuted,
                            uncheckedTrackColor = SurfaceInput
                        )
                    )
                }
            }
        }

        // Card 2: Speed & Timeouts
        GlassPanel(title = "Speed & Timeouts") {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TuningNumberField(
                        label = "PARALLEL WORKERS",
                        helper = "Concurrent sockets (10–256)",
                        value = config.maxConcurrency.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { onUpdateConfig(config.copy(maxConcurrency = it.coerceIn(10, 256))) }
                        },
                        modifier = Modifier.weight(1f).testTag("setting_concurrency")
                    )
                    TuningNumberField(
                        label = "TCP TIMEOUT (SEC)",
                        helper = "Wait for open port (0.5–15s)",
                        value = config.tcpTimeoutSec.toString(),
                        isDecimal = true,
                        onValueChange = { v ->
                            v.toDoubleOrNull()?.let { onUpdateConfig(config.copy(tcpTimeoutSec = it.coerceIn(0.5, 15.0))) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TuningNumberField(
                        label = "HTTP TIMEOUT (SEC)",
                        helper = "Max wait for payload test",
                        value = config.httpTimeoutSec.toString(),
                        isDecimal = true,
                        onValueChange = { v ->
                            v.toDoubleOrNull()?.let { onUpdateConfig(config.copy(httpTimeoutSec = it.coerceIn(2.0, 20.0))) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TuningNumberField(
                        label = "PING SAMPLES",
                        helper = "Requests per node (1–5)",
                        value = config.latencySamples.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { onUpdateConfig(config.copy(latencySamples = it.coerceIn(1, 5))) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Card 3: Quality Thresholds (Ping + Real Traffic in KB)
        GlassPanel(title = "Quality Thresholds") {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TuningNumberField(
                        label = "MAX PING (MS)",
                        helper = "Drop slower proxies",
                        value = config.latencyLimitMs.toInt().toString(),
                        onValueChange = { v ->
                            v.toDoubleOrNull()?.let { onUpdateConfig(config.copy(latencyLimitMs = it.coerceIn(100.0, 15000.0))) }
                        },
                        modifier = Modifier.weight(1f).testTag("setting_latency")
                    )
                    TuningNumberField(
                        label = "MAX JITTER (MS)",
                        helper = "Ping variance tolerance",
                        value = config.jitterLimitMs.toInt().toString(),
                        onValueChange = { v ->
                            v.toDoubleOrNull()?.let { onUpdateConfig(config.copy(jitterLimitMs = it.coerceIn(20.0, 3000.0))) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TuningNumberField(
                        label = "DOWNLOAD TEST (KB)",
                        helper = "Test payload size to fetch",
                        value = (config.downloadBytes / 1024).coerceAtLeast(1).toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { kb ->
                                val bytes = (kb.coerceIn(4, 1024)) * 1024
                                onUpdateConfig(config.copy(downloadBytes = bytes))
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TuningNumberField(
                        label = "UPLOAD TEST (KB)",
                        helper = "Test payload size to send",
                        value = (config.uploadBytes / 1024).coerceAtLeast(1).toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { kb ->
                                val bytes = (kb.coerceIn(2, 512)) * 1024
                                onUpdateConfig(config.copy(uploadBytes = bytes))
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TuningNumberField(
                        label = "MIN PASS DL (KB)",
                        helper = "Required download bytes",
                        value = (config.minDownloadBytes / 1024).coerceAtLeast(1).toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { kb ->
                                val bytes = (kb.coerceIn(1, 1024)) * 1024
                                onUpdateConfig(config.copy(minDownloadBytes = bytes))
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TuningNumberField(
                        label = "MIN PASS UL (KB)",
                        helper = "Required upload bytes",
                        value = (config.minUploadBytes / 1024).coerceAtLeast(1).toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { kb ->
                                val bytes = (kb.coerceIn(1, 512)) * 1024
                                onUpdateConfig(config.copy(minUploadBytes = bytes))
                            }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                TuningNumberField(
                    label = "MIN DOWNLOAD SPEED (KB/S)",
                    helper = "Nodes slower than this KB/s are marked failed",
                    value = config.minThroughputKbps.toString(),
                    isDecimal = true,
                    onValueChange = { v ->
                        v.toDoubleOrNull()?.let { onUpdateConfig(config.copy(minThroughputKbps = it.coerceIn(0.5, 5000.0))) }
                    },
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text("TLS Allow Insecure", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        Text(
                            text = if (xrayMajorVersion >= 26) {
                                "Xray v$xrayMajorVersion enforces valid TLS certs automatically (legacy flag ignored by core)"
                            } else {
                                "Permits self-signed TLS certs on older Xray cores"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    }
                    Switch(
                        checked = config.tlsInsecure,
                        onCheckedChange = { onUpdateConfig(config.copy(tlsInsecure = it)) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBg,
                            checkedTrackColor = GoldAccent,
                            uncheckedThumbColor = TextMuted,
                            uncheckedTrackColor = SurfaceInput
                        )
                    )
                }
            }
        }

        // Card 4: Probe Endpoints & Reset
        GlassPanel(title = "Probe Endpoints") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TuningTextField(
                    label = "PING PROBE URL",
                    helper = "Must return a non-empty HTTP response body through the proxy",
                    value = config.testUrls.firstOrNull() ?: "http://www.cloudflare.com/robots.txt",
                    onValueChange = { url ->
                        val rest = config.testUrls.drop(1)
                        onUpdateConfig(config.copy(testUrls = listOf(url) + rest))
                    }
                )
                TuningTextField(
                    label = "DOWNLOAD PROBE ENDPOINT",
                    helper = "Receives ?bytes=N for Stage 3 download check",
                    value = config.downloadUrl,
                    onValueChange = { onUpdateConfig(config.copy(downloadUrl = it)) }
                )
                TuningTextField(
                    label = "UPLOAD PROBE ENDPOINT",
                    helper = "Receives POST payload for Stage 3 upload check",
                    value = config.uploadUrl,
                    onValueChange = { onUpdateConfig(config.copy(uploadUrl = it)) }
                )
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(
                    onClick = { pendingResetType = "tuning" },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, SubtleBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SurfaceInput,
                        contentColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("reset_defaults_button")
                ) {
                    Text(
                        text = "RESET TUNING TO DEFAULTS",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
                OutlinedButton(
                    onClick = { pendingResetType = "full" },
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, StatusBad.copy(alpha = 0.45f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = StatusBadBg,
                        contentColor = StatusBad
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("full_factory_reset_button")
                ) {
                    Text(
                        text = "FULL RESET (SESSION + SETTINGS)",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }

    if (pendingResetType != null) {
        val isFull = pendingResetType == "full"
        AlertDialog(
            onDismissRequest = { pendingResetType = null },
            containerColor = SurfaceInput,
            titleContentColor = TextPrimary,
            textContentColor = TextMuted,
            title = {
                Text(
                    text = if (isFull) "Full Factory Reset?" else "Reset Tuning Defaults?",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            },
            text = {
                Text(
                    text = if (isFull) {
                        "This clears all scanned nodes, logs, saved checkpoints, and restores default settings."
                    } else {
                        "Restores timeouts, thresholds, and concurrency to Hybrid defaults while keeping your scanned nodes."
                    },
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (isFull) onFullReset() else onResetDefaults()
                    pendingResetType = null
                }) {
                    Text("CONFIRM", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, color = if (isFull) StatusBad else GoldAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingResetType = null }) {
                    Text("CANCEL", fontFamily = JetBrainsMonoFamily, color = TextMuted)
                }
            }
        )
    }
}

@Composable
private fun PresetSelectorCard(
    title: String,
    badge: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) GoldTint else SurfaceInput)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) GoldAccent else SubtleBorder,
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 13.sp,
                color = if (selected) GoldBright else TextPrimary
            )
            if (selected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Selected",
                    tint = GoldBright,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Text(
            text = badge,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            color = if (selected) GoldAccent else TextDim
        )
        Text(
            text = description,
            fontSize = 11.sp,
            lineHeight = 15.sp,
            color = if (selected) TextPrimary else TextMuted
        )
    }
}

@Composable
private fun TuningNumberField(
    label: String,
    helper: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    isDecimal: Boolean = false
) {
    var text by remember { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }

    LaunchedEffect(value, focused) {
        if (!focused) text = value
    }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextPrimary)
        Text(text = helper, fontSize = 10.sp, lineHeight = 13.sp, color = TextDim)
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                onValueChange(it)
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (isDecimal) KeyboardType.Decimal else KeyboardType.Number
            ),
            textStyle = TextStyle(fontFamily = JetBrainsMonoFamily, fontSize = 13.sp, color = TextPrimary),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = SurfaceInput,
                unfocusedContainerColor = SurfaceInput,
                focusedBorderColor = GoldAccent,
                unfocusedBorderColor = GoldBorder
            ),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused }
        )
    }
}

@Composable
private fun TuningTextField(
    label: String,
    helper: String,
    value: String,
    onValueChange: (String) -> Unit
) {
    var text by remember { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }

    LaunchedEffect(value, focused) {
        if (!focused) text = value
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextPrimary)
        Text(text = helper, fontSize = 10.sp, lineHeight = 13.sp, color = TextDim)
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                onValueChange(it)
            },
            singleLine = true,
            textStyle = TextStyle(fontFamily = JetBrainsMonoFamily, fontSize = 12.sp, color = TextPrimary),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = SurfaceInput,
                unfocusedContainerColor = SurfaceInput,
                focusedBorderColor = GoldAccent,
                unfocusedBorderColor = GoldBorder
            ),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused }
        )
    }
}
