package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ScanConfig
import com.example.ui.components.GlassPanel
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.GoldBorder
import com.example.ui.theme.GoldTint
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.SurfaceInput
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary

@Composable
fun SettingsScreen(
    config: ScanConfig,
    xrayReady: Boolean,
    xrayVersion: String,
    onUpdateConfig: (ScanConfig) -> Unit,
    onResetDefaults: () -> Unit,
    scrollState: ScrollState,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        GlassPanel(
            title = "Pipeline Tuning",
            headerAction = {
                com.example.ui.components.EngineBadge(xrayReady = xrayReady, version = xrayVersion)
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    text = "PRESETS",
                    style = MaterialTheme.typography.labelMedium,
                    color = TextMuted
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            onUpdateConfig(
                                config.copy(
                                    maxConcurrency = 120,
                                    tcpTimeoutSec = 1.5,
                                    httpTimeoutSec = 5.0,
                                    latencyLimitMs = 5000.0,
                                    latencySamples = 1,
                                    downloadBytes = 32768,
                                    uploadBytes = 16384,
                                    minDownloadBytes = 16384,
                                    minUploadBytes = 8192
                                )
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, GoldAccent),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = GoldTint,
                            contentColor = GoldAccent
                        ),
                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                    ) {
                        Text("HYBRID (5000ms)", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = {
                            onUpdateConfig(
                                config.copy(
                                    maxConcurrency = 80,
                                    tcpTimeoutSec = 3.0,
                                    httpTimeoutSec = 9.0,
                                    latencyLimitMs = 500.0,
                                    latencySamples = 2,
                                    downloadBytes = 65536,
                                    uploadBytes = 32768,
                                    minDownloadBytes = 32768,
                                    minUploadBytes = 16384
                                )
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, GoldBorder),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = SurfaceInput,
                            contentColor = TextPrimary
                        ),
                        modifier = Modifier.weight(1f).minimumInteractiveComponentSize()
                    ) {
                        Text("STRICT (500ms)", fontFamily = JetBrainsMonoFamily, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TuningNumberField(
                        label = "CONCURRENCY",
                        value = config.maxConcurrency.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { onUpdateConfig(config.copy(maxConcurrency = it.coerceIn(1, 256))) }
                        },
                        modifier = Modifier.weight(1f).testTag("setting_concurrency")
                    )
                    TuningNumberField(
                        label = "MAX PING (MS)",
                        value = config.latencyLimitMs.toInt().toString(),
                        onValueChange = { v ->
                            v.toDoubleOrNull()?.let { onUpdateConfig(config.copy(latencyLimitMs = it.coerceIn(50.0, 15000.0))) }
                        },
                        modifier = Modifier.weight(1f).testTag("setting_latency")
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TuningNumberField(
                        label = "TCP TIMEOUT (S)",
                        value = config.tcpTimeoutSec.toString(),
                        isDecimal = true,
                        onValueChange = { v ->
                            v.toDoubleOrNull()?.let { onUpdateConfig(config.copy(tcpTimeoutSec = it.coerceIn(0.5, 20.0))) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TuningNumberField(
                        label = "PING SAMPLES",
                        value = config.latencySamples.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { onUpdateConfig(config.copy(latencySamples = it.coerceIn(1, 5))) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TuningNumberField(
                        label = "DOWN BYTES",
                        value = config.downloadBytes.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { onUpdateConfig(config.copy(downloadBytes = it.coerceIn(4096, 1048576))) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TuningNumberField(
                        label = "UP BYTES",
                        value = config.uploadBytes.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { onUpdateConfig(config.copy(uploadBytes = it.coerceIn(2048, 524288))) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TuningNumberField(
                        label = "MIN DOWN (B)",
                        value = config.minDownloadBytes.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { onUpdateConfig(config.copy(minDownloadBytes = it.coerceIn(1024, 1048576))) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                    TuningNumberField(
                        label = "MIN UP (B)",
                        value = config.minUploadBytes.toString(),
                        onValueChange = { v ->
                            v.toIntOrNull()?.let { onUpdateConfig(config.copy(minUploadBytes = it.coerceIn(1024, 524288))) }
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("TLS Allow Insecure", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                        Text(
                            "Permits legacy self-signed certs on older Xray cores",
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

        GlassPanel(title = "Payload Probe Endpoints") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                TuningTextField(
                    label = "DOWNLOAD ENDPOINT",
                    value = config.downloadUrl,
                    onValueChange = { onUpdateConfig(config.copy(downloadUrl = it)) }
                )
                TuningTextField(
                    label = "UPLOAD ENDPOINT",
                    value = config.uploadUrl,
                    onValueChange = { onUpdateConfig(config.copy(uploadUrl = it)) }
                )
                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onResetDefaults,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, SubtleBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = SurfaceInput,
                        contentColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("reset_defaults_button")
                ) {
                    Text("RESET TO DEFAULTS", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun TuningNumberField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    isDecimal: Boolean = false
) {
    // Keep the raw text locally so deleting a digit doesn't instantly snap
    // back to the old value while the user is typing. Only sync from the
    // external config when the field is not focused (presets / reset).
    var text by remember { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(value, focused) {
        if (!focused) text = value
    }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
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
    value: String,
    onValueChange: (String) -> Unit
) {
    var text by remember { mutableStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(value, focused) {
        if (!focused) text = value
    }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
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
