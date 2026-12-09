package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.SubscriptionExporter
import com.example.model.LogLevel
import com.example.model.NetworkHealth
import com.example.model.PipelineStage
import com.example.model.ResultMode
import com.example.model.StageProgress
import com.example.model.StageState
import com.example.model.TerminalLogEntry
import com.example.ui.DiagnosticsReport
import com.example.ui.ScannerUiState
import com.example.ui.components.GlassPanel
import com.example.ui.theme.GoldAccent
import com.example.ui.theme.GoldBorder
import com.example.ui.theme.GoldBright
import com.example.ui.theme.GoldTint
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.StatusBad
import com.example.ui.theme.StatusBadBg
import com.example.ui.theme.StatusGood
import com.example.ui.theme.StatusGoodBg
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusInfoBg
import com.example.ui.theme.StatusWarn
import com.example.ui.theme.SubtleBorder
import com.example.ui.theme.SurfaceInput
import com.example.ui.theme.SurfaceTerminal
import com.example.ui.theme.TextDim
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary

private val NUMBER_REGEX = Regex("\\b\\d+(?:\\.\\d+)?(?:ms|KB|KB/s|%)?\\b")
private val URL_REGEX = Regex("https?://[^\\s]+")
private val CANDIDATE_PRESETS = listOf(250, 500, 1000, 2000)

@Composable
fun ScannerScreen(
    uiState: ScannerUiState,
    onRawInputChange: (String) -> Unit,
    onAttachFile: (String, String, Int) -> Unit,
    onRemarkChange: (String) -> Unit,
    onMaxOutputChange: (String) -> Unit,
    onSelectMaxOutputPreset: (Int) -> Unit,
    onToggleProtocol: (String) -> Unit,
    onToggleTransport: (String) -> Unit,
    onToggleAutoRunHybrid: (Boolean) -> Unit,
    onToggleExportFormat: () -> Unit,
    onStartExtraction: () -> Unit,
    onStartHybridScan: () -> Unit,
    onResumeScan: () -> Unit,
    onCancelOperation: () -> Unit,
    onResetSession: () -> Unit,
    onClearTerminal: () -> Unit,
    onRefreshPreflight: () -> Unit,
    onSetResultMode: (ResultMode) -> Unit,
    onExportContent: (SubscriptionExporter.Format) -> String,
    onNotify: (String) -> Unit,
    onLog: (String, LogLevel) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    val openDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "configs.txt"
                onAttachFile(name, content, content.toByteArray().size)
            }.onFailure {
                onNotify("Could not read file: ${it.message}")
            }
        }
    }

    val createDocLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/plain")
    ) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val fmt = if (uiState.exportBase64) SubscriptionExporter.Format.BASE64 else SubscriptionExporter.Format.RAW
                val text = onExportContent(fmt) + "\n"
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                }
                onLog("Payload exported (${uiState.activeCount} configs).", LogLevel.OK)
                onNotify("Saved ${uiState.activeCount} configs")
            }.onFailure {
                onNotify("Export failed: ${it.message}")
            }
        }
    }

    val copyPayload: () -> Unit = {
        val fmt = if (uiState.exportBase64) SubscriptionExporter.Format.BASE64 else SubscriptionExporter.Format.RAW
        val text = onExportContent(fmt)
        if (text.isNotBlank()) {
            clipboard.setText(AnnotatedString(text))
            val modeName = if (uiState.resultMode == ResultMode.VERIFIED) "Verified" else "Extracted"
            onLog("$modeName payload copied to clipboard (${uiState.activeCount}).", LogLevel.OK)
            onNotify("Copied ${uiState.activeCount} configs")
        }
    }

    val downloadPayload: () -> Unit = {
        val prefix = if (uiState.resultMode == ResultMode.VERIFIED) "SHEN_Hybrid_Verified_" else "SHEN_Sub_Extracted_"
        createDocLauncher.launch("${prefix}${System.currentTimeMillis()}.txt")
    }

    val scrollState = rememberScrollState()
    var showDiagnostics by remember { mutableStateOf(false) }
    var maskDiagnostics by remember { mutableStateOf(true) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.shen_emblem),
                    contentDescription = "SHEN Emblem",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(34.dp)
                )
                Text(
                    text = stringResource(R.string.brand_name),
                    style = TextStyle(
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Black,
                        fontSize = 29.sp,
                        letterSpacing = 2.2.sp,
                        brush = Brush.verticalGradient(listOf(Color.White, Color(0xFFDADDE5)))
                    )
                )
            }
            Text(
                text = stringResource(R.string.brand_splitter),
                style = TextStyle(
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Black,
                    fontSize = 31.sp,
                    letterSpacing = 3.2.sp,
                    brush = Brush.verticalGradient(listOf(GoldBright, GoldAccent))
                ),
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(5.dp))
            Text(
                text = stringResource(R.string.brand_subtitle),
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                letterSpacing = 3.sp,
                color = GoldAccent.copy(alpha = 0.88f),
                textAlign = TextAlign.Center
            )
        }

        PreflightSummaryCard(uiState = uiState, onRefresh = onRefreshPreflight)

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val isWide = maxWidth >= 840.dp
            if (isWide) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    ConfigPanel(
                        uiState = uiState,
                        isTablet = true,
                        onRawInputChange = onRawInputChange,
                        onPickFile = { openDocLauncher.launch(arrayOf("text/*", "application/json", "*/*")) },
                        onRemarkChange = onRemarkChange,
                        onMaxOutputChange = onMaxOutputChange,
                        onSelectMaxOutputPreset = onSelectMaxOutputPreset,
                        onToggleProtocol = onToggleProtocol,
                        onToggleTransport = onToggleTransport,
                        onToggleAutoRunHybrid = onToggleAutoRunHybrid,
                        onStartExtraction = onStartExtraction,
                        onResetSession = onResetSession,
                        modifier = Modifier.weight(1f)
                    )
                    MonitorAndResultsPanel(
                        uiState = uiState,
                        isTablet = true,
                        onToggleExportFormat = onToggleExportFormat,
                        onStartHybridScan = onStartHybridScan,
                        onResumeScan = onResumeScan,
                        onCancelOperation = onCancelOperation,
                        onClearTerminal = onClearTerminal,
                        onSetResultMode = onSetResultMode,
                        onCopy = copyPayload,
                        onDownload = downloadPayload,
                        onShowDiagnostics = { showDiagnostics = true },
                        modifier = Modifier.weight(1.08f)
                    )
                }
            } else {
                Column(
                    modifier = Modifier.widthIn(max = 580.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    ConfigPanel(
                        uiState = uiState,
                        isTablet = false,
                        onRawInputChange = onRawInputChange,
                        onPickFile = { openDocLauncher.launch(arrayOf("text/*", "application/json", "*/*")) },
                        onRemarkChange = onRemarkChange,
                        onMaxOutputChange = onMaxOutputChange,
                        onSelectMaxOutputPreset = onSelectMaxOutputPreset,
                        onToggleProtocol = onToggleProtocol,
                        onToggleTransport = onToggleTransport,
                        onToggleAutoRunHybrid = onToggleAutoRunHybrid,
                        onStartExtraction = onStartExtraction,
                        onResetSession = onResetSession
                    )
                    MonitorAndResultsPanel(
                        uiState = uiState,
                        isTablet = false,
                        onToggleExportFormat = onToggleExportFormat,
                        onStartHybridScan = onStartHybridScan,
                        onResumeScan = onResumeScan,
                        onCancelOperation = onCancelOperation,
                        onClearTerminal = onClearTerminal,
                        onSetResultMode = onSetResultMode,
                        onCopy = copyPayload,
                        onDownload = downloadPayload,
                        onShowDiagnostics = { showDiagnostics = true }
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, bottom = 18.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(99.dp),
                color = Color(0xCC0D0F14),
                border = BorderStroke(1.dp, GoldBorder),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("footer_telegram_button")
                    .clickable {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/shervini")))
                        }
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.shen_emblem),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(R.string.footer_badge),
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        letterSpacing = 1.6.sp,
                        color = GoldAccent
                    )
                }
            }
        }

        if (showDiagnostics) {
            DiagnosticsDialog(
                uiState = uiState,
                maskSecrets = maskDiagnostics,
                onMaskChange = { maskDiagnostics = it },
                onCopyJson = {
                    clipboard.setText(
                        AnnotatedString(
                            DiagnosticsReport.buildJson(uiState, maskDiagnostics)
                        )
                    )
                    onLog(
                        "Diagnostics JSON copied (credentials masked=$maskDiagnostics).",
                        LogLevel.OK
                    )
                    onNotify("Diagnostics JSON copied")
                },
                onShare = {
                    val reportText = DiagnosticsReport.buildText(uiState, maskDiagnostics)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Hybrid Scanner diagnostics")
                        putExtra(Intent.EXTRA_TEXT, reportText)
                    }
                    runCatching {
                        context.startActivity(Intent.createChooser(intent, "Share diagnostics"))
                    }.onFailure { onNotify("Share failed: ${it.message}") }
                },
                onDismiss = { showDiagnostics = false }
            )
        }
    }
}

@Composable
private fun DiagnosticsDialog(
    uiState: ScannerUiState,
    maskSecrets: Boolean,
    onMaskChange: (Boolean) -> Unit,
    onCopyJson: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "DIAGNOSTICS / BUG REPORT",
                fontFamily = InterFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = TextPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Mask credentials & public IP",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = TextMuted
                    )
                    Switch(
                        checked = maskSecrets,
                        onCheckedChange = onMaskChange,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBg,
                            checkedTrackColor = GoldAccent,
                            uncheckedThumbColor = TextMuted,
                            uncheckedTrackColor = SurfaceInput
                        )
                    )
                }
                val text = remember(uiState, maskSecrets) {
                    DiagnosticsReport.buildText(uiState, maskSecrets)
                }
                Text(
                    text = text,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 9.sp,
                    lineHeight = 13.sp,
                    color = TextMuted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onCopyJson) {
                Text("COPY JSON", fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onShare) {
                    Text("SHARE", fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                }
                TextButton(onClick = onDismiss) {
                    Text("CLOSE", fontFamily = JetBrainsMonoFamily, fontSize = 10.sp)
                }
            }
        }
    )
}

@Composable
private fun PreflightSummaryCard(
    uiState: ScannerUiState,
    onRefresh: () -> Unit
) {
    val report = uiState.preflight
    val profile = uiState.effectiveProfile
    val health = report?.health ?: NetworkHealth.UNKNOWN
    val healthColor = when (health) {
        NetworkHealth.CLEAN -> StatusGood
        NetworkHealth.RESTRICTED -> StatusBad
        NetworkHealth.HIGH_LATENCY -> StatusWarn
        NetworkHealth.VPN_ACTIVE -> StatusInfo
        NetworkHealth.UNKNOWN -> TextMuted
    }
    val healthBg = when (health) {
        NetworkHealth.CLEAN -> StatusGoodBg
        NetworkHealth.RESTRICTED -> StatusBadBg
        NetworkHealth.HIGH_LATENCY -> GoldTint
        NetworkHealth.VPN_ACTIVE -> StatusInfoBg
        NetworkHealth.UNKNOWN -> SurfaceInput
    }

    GlassPanel(
        title = "Network Pre-Flight",
        headerAction = {
            TextButton(
                onClick = onRefresh,
                enabled = !uiState.isBusy && !uiState.isPreflightRunning
            ) {
                Text(
                    text = if (uiState.isPreflightRunning) "PROBING…" else "REFRESH",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = if (uiState.isPreflightRunning) TextDim else GoldAccent
                )
            }
        }
    ) {
        if (report == null) {
            Text(
                text = "No network snapshot yet. Pre-flight runs automatically before START / HYBRID.",
                fontFamily = JetBrainsMonoFamily,
                fontSize = 11.sp,
                color = TextMuted
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "${report.linkLabel} · ${report.operatorLabel}",
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = TextPrimary
                    )
                    Text(
                        text = "${report.stackLabel} · ${report.edgeLabel.ifBlank { "edge unknown" }}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = TextMuted
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = healthBg,
                    border = BorderStroke(1.dp, healthColor.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = health.label,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 9.sp,
                        color = healthColor
                    )
                }
            }
            if (profile != null) {
                Text(
                    text = "POLICY ${profile.mode} · ${profile.summary}",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = GoldAccent.copy(alpha = 0.9f)
                )
            }
            if (report.notes.isNotBlank()) {
                Text(
                    text = report.notes,
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = TextDim
                )
            }
        }
    }
}

@Composable
private fun ConfigPanel(
    uiState: ScannerUiState,
    isTablet: Boolean,
    onRawInputChange: (String) -> Unit,
    onPickFile: () -> Unit,
    onRemarkChange: (String) -> Unit,
    onMaxOutputChange: (String) -> Unit,
    onSelectMaxOutputPreset: (Int) -> Unit,
    onToggleProtocol: (String) -> Unit,
    onToggleTransport: (String) -> Unit,
    onToggleAutoRunHybrid: (Boolean) -> Unit,
    onStartExtraction: () -> Unit,
    onResetSession: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showResetDialog by remember { mutableStateOf(false) }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = Color(0xFF07080C),
        unfocusedContainerColor = Color(0xFF07080C),
        focusedBorderColor = GoldAccent,
        unfocusedBorderColor = Color(0x28C9A227),
        focusedTextColor = TextPrimary,
        unfocusedTextColor = TextPrimary,
        cursorColor = GoldBright
    )

    GlassPanel(
        title = "SYSTEM CONFIGURATION",
        headerAction = {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF090A0E),
                border = BorderStroke(1.dp, StatusBad.copy(alpha = 0.4f)),
                modifier = Modifier
                    .clickable { showResetDialog = true }
                    .testTag("reset_session_button")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.RestartAlt,
                        contentDescription = "Reset session",
                        tint = StatusBad,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = stringResource(R.string.btn_reset),
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        color = StatusBad
                    )
                }
            }
        },
        modifier = modifier
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                FieldHeading(stringResource(R.string.input_label))
                Box(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = uiState.rawInput,
                        onValueChange = onRawInputChange,
                        placeholder = {
                            Text(
                                text = stringResource(R.string.input_placeholder),
                                fontSize = 12.sp,
                                lineHeight = 18.sp,
                                color = TextMuted.copy(alpha = 0.55f),
                                modifier = Modifier.padding(end = 36.dp)
                            )
                        },
                        textStyle = TextStyle(
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 12.sp,
                            lineHeight = 18.sp,
                            color = TextPrimary
                        ),
                        minLines = 4,
                        maxLines = 7,
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("subscription_input")
                    )
                    IconButton(
                        onClick = onPickFile,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(4.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("attach_file_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AttachFile,
                            contentDescription = "Attach subscription file",
                            tint = GoldBright.copy(alpha = 0.85f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            if (isTablet) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RemarkField(
                        value = uiState.remark,
                        onValueChange = onRemarkChange,
                        fieldColors = fieldColors,
                        modifier = Modifier.weight(1.45f)
                    )
                    MaxOutputField(
                        value = uiState.maxOutputText,
                        onValueChange = onMaxOutputChange,
                        onSelectPreset = onSelectMaxOutputPreset,
                        fieldColors = fieldColors,
                        modifier = Modifier.weight(0.95f)
                    )
                }
            } else {
                RemarkField(
                    value = uiState.remark,
                    onValueChange = onRemarkChange,
                    fieldColors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
                MaxOutputField(
                    value = uiState.maxOutputText,
                    onValueChange = onMaxOutputChange,
                    onSelectPreset = onSelectMaxOutputPreset,
                    fieldColors = fieldColors,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldHeading(stringResource(R.string.allowed_protocols))
                UniformThreeColumnGrid(
                    items = uiState.protocols,
                    idOf = { it.id },
                    labelOf = { it.label },
                    selectedOf = { it.selected },
                    tagPrefix = "proto",
                    onToggle = onToggleProtocol
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldHeading(stringResource(R.string.allowed_transports))
                UniformThreeColumnGrid(
                    items = uiState.transports,
                    idOf = { it.id },
                    labelOf = { it.label },
                    selectedOf = { it.selected },
                    tagPrefix = "transport",
                    onToggle = onToggleTransport
                )
            }

            // Automated pipeline switch
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = Color(0xFF0A0B0F),
                border = BorderStroke(1.dp, if (uiState.autoRunHybrid) GoldBorder else SubtleBorder)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "AUTO HYBRID PIPELINE",
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = if (uiState.autoRunHybrid) GoldBright else TextPrimary
                        )
                        Text(
                            text = "Extract → TCP → Xray Ping → Real Payload automatically",
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = TextMuted
                        )
                    }
                    Switch(
                        checked = uiState.autoRunHybrid,
                        onCheckedChange = onToggleAutoRunHybrid,
                        enabled = !uiState.isBusy,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianBg,
                            checkedTrackColor = GoldAccent,
                            uncheckedThumbColor = TextMuted,
                            uncheckedTrackColor = SurfaceInput
                        )
                    )
                }
            }

            OutlinedButton(
                onClick = onStartExtraction,
                enabled = !uiState.isBusy,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.5.dp, if (uiState.isBusy) SubtleBorder else GoldAccent),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = if (uiState.isBusy) GoldTint else Color(0xFF0B0C10),
                    contentColor = GoldBright,
                    disabledContentColor = TextDim
                ),
                contentPadding = PaddingValues(vertical = 15.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("start_extract_button")
            ) {
                Text(
                    text = when {
                        uiState.isBusy -> stringResource(R.string.btn_running)
                        uiState.autoRunHybrid -> stringResource(R.string.btn_start_auto)
                        else -> stringResource(R.string.btn_start)
                    },
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Black,
                    fontSize = 14.sp,
                    letterSpacing = 1.4.sp
                )
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            containerColor = SurfaceInput,
            titleContentColor = TextPrimary,
            textContentColor = TextMuted,
            title = {
                Text(
                    text = "Reset Scan Session?",
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            },
            text = {
                Text(
                    text = "Clears extracted/verified configs, node list, and saved checkpoint while keeping your tuning settings.",
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showResetDialog = false
                    onResetSession()
                }) {
                    Text("RESET SESSION", fontFamily = JetBrainsMonoFamily, fontWeight = FontWeight.Bold, color = StatusBad)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("CANCEL", fontFamily = JetBrainsMonoFamily, color = TextMuted)
                }
            }
        )
    }
}

@Composable
private fun FieldHeading(text: String) {
    Text(
        text = text,
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        letterSpacing = 0.7.sp,
        color = Color(0xFFB3B8C4)
    )
}

@Composable
private fun RemarkField(
    value: String,
    onValueChange: (String) -> Unit,
    fieldColors: androidx.compose.material3.TextFieldColors,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        FieldHeading(stringResource(R.string.remark_label))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 13.sp,
                color = TextPrimary
            ),
            shape = RoundedCornerShape(12.dp),
            colors = fieldColors,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("remark_input")
        )
    }
}

@Composable
private fun MaxOutputField(
    value: String,
    onValueChange: (String) -> Unit,
    onSelectPreset: (Int) -> Unit,
    fieldColors: androidx.compose.material3.TextFieldColors,
    modifier: Modifier = Modifier
) {
    val activeNum = value.toIntOrNull()
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        FieldHeading(stringResource(R.string.max_output_label))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = TextStyle(
                fontFamily = JetBrainsMonoFamily,
                fontSize = 13.sp,
                color = TextPrimary
            ),
            shape = RoundedCornerShape(12.dp),
            colors = fieldColors,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("max_output_input")
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CANDIDATE_PRESETS.forEach { preset ->
                val selected = activeNum == preset
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (selected) GoldTint else Color(0xFF0A0B0F))
                        .border(1.dp, if (selected) GoldAccent else SubtleBorder, RoundedCornerShape(8.dp))
                        .clickable { onSelectPreset(preset) }
                        .padding(vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = preset.toString(),
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
                        fontSize = 10.sp,
                        color = if (selected) GoldBright else TextMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun <T> UniformThreeColumnGrid(
    items: List<T>,
    idOf: (T) -> String,
    labelOf: (T) -> String,
    selectedOf: (T) -> Boolean,
    tagPrefix: String,
    onToggle: (String) -> Unit
) {
    val rows = items.chunked(3)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                rowItems.forEach { item ->
                    val itemId = idOf(item)
                    SelectableGridPill(
                        label = labelOf(item),
                        selected = selectedOf(item),
                        onClick = { onToggle(itemId) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("${tagPrefix}_${itemId}")
                    )
                }
                repeat(3 - rowItems.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun SelectableGridPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg = if (selected) GoldTint else Color(0xFF0A0B0F)
    val border = if (selected) GoldAccent else Color(0x20FFFFFF)
    val fg = if (selected) GoldBright else Color(0xFF8D93A0)
    Box(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(if (selected) 1.2.dp else 1.dp, border, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 10.sp,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun MonitorAndResultsPanel(
    uiState: ScannerUiState,
    isTablet: Boolean,
    onToggleExportFormat: () -> Unit,
    onStartHybridScan: () -> Unit,
    onResumeScan: () -> Unit,
    onCancelOperation: () -> Unit,
    onClearTerminal: () -> Unit,
    onSetResultMode: (ResultMode) -> Unit,
    onCopy: () -> Unit,
    onDownload: () -> Unit,
    onShowDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val newestLogId = uiState.logs.lastOrNull()?.id
    LaunchedEffect(newestLogId) {
        if (newestLogId != null && uiState.logs.isNotEmpty()) {
            listState.scrollToItem(uiState.logs.lastIndex)
        }
    }

    val bumpScale by animateFloatAsState(
        targetValue = if (uiState.activeCount > 0 || uiState.isHybridRunning) 1f else 0.96f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "scoreScale"
    )

    GlassPanel(
        title = stringResource(R.string.monitor_title),
        leadingDot = false,
        leadingContent = {
            Text(
                text = "><",
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Black,
                fontSize = 14.sp,
                color = GoldAccent
            )
        },
        contentPadding = false,
        headerAction = {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF090A0E),
                border = BorderStroke(1.dp, SubtleBorder),
                modifier = Modifier
                    .clickable(onClick = onClearTerminal)
                    .testTag("clear_terminal_button")
            ) {
                Text(
                    text = stringResource(R.string.btn_clear),
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    color = TextPrimary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        },
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(SurfaceTerminal)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF0B0C10))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.width(45.dp)
                ) {
                    Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(Color(0xFFFF5F56)))
                    Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(Color(0xFFFFBD2E)))
                    Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(Color(0xFF27C93F)))
                }
                Text(
                    text = uiState.termStatusText,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    letterSpacing = 0.8.sp,
                    color = Color(0xFFA0A7B4),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    val liveColor = when {
                        uiState.isBusy -> StatusGood
                        uiState.xrayReady -> GoldAccent
                        else -> StatusWarn
                    }
                    Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(liveColor))
                    Text(
                        text = when {
                            uiState.isBusy -> "live"
                            uiState.xrayReady -> "ready"
                            else -> "init"
                        },
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 10.sp,
                        color = TextMuted
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF07080B))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                StageChip(
                    label = "1. TCP",
                    progress = uiState.stages[PipelineStage.TCP] ?: StageProgress(PipelineStage.TCP),
                    modifier = Modifier.weight(1f)
                )
                StageChip(
                    label = "2. PING",
                    progress = uiState.stages[PipelineStage.LATENCY] ?: StageProgress(PipelineStage.LATENCY),
                    modifier = Modifier.weight(1f)
                )
                StageChip(
                    label = "3. LOAD",
                    progress = uiState.stages[PipelineStage.PAYLOAD] ?: StageProgress(PipelineStage.PAYLOAD),
                    modifier = Modifier.weight(1f)
                )
                StageChip(
                    label = "4. WEB",
                    progress = uiState.stages[PipelineStage.BROWSER] ?: StageProgress(PipelineStage.BROWSER),
                    modifier = Modifier.weight(1f)
                )
            }

            val animatedOverall by animateFloatAsState(
                targetValue = uiState.overallProgress.coerceIn(0f, 1f),
                animationSpec = tween(durationMillis = 220),
                label = "overallProgressScale"
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(Color(0xFF101218))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .graphicsLayer {
                            scaleX = animatedOverall
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        }
                        .background(Brush.horizontalGradient(listOf(GoldBright, GoldAccent)))
                )
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(235.dp)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("terminal_log_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(uiState.logs, key = { it.id }) { entry ->
                    TerminalLogRow(entry)
                }
            }
        }

        HorizontalDivider(color = GoldBorder.copy(alpha = 0.25f), thickness = 1.dp)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0x9908090D))
                .padding(horizontal = 16.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = when {
                        uiState.isHybridRunning -> "REMAINING IN QUEUE"
                        uiState.isExtracting -> "EXTRACTING CANDIDATES"
                        uiState.resultMode == ResultMode.VERIFIED -> "VERIFIED WORKING"
                        else -> "EXTRACTED CANDIDATES"
                    },
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    letterSpacing = 0.8.sp,
                    color = TextMuted
                )
                val isVerified = uiState.resultMode == ResultMode.VERIFIED
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = if (isVerified) StatusGoodBg else Color(0xFF0A0B0F),
                    border = BorderStroke(1.dp, if (isVerified) StatusGood.copy(alpha = 0.45f) else SubtleBorder),
                    modifier = Modifier.clickable(enabled = !uiState.isBusy && uiState.extractedUris.isNotEmpty()) {
                        onSetResultMode(if (isVerified) ResultMode.EXTRACTED else ResultMode.VERIFIED)
                    }
                ) {
                    Text(
                        text = if (isVerified) "VERIFIED" else "RAW",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 10.sp,
                        color = if (isVerified) StatusGood else TextMuted,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                    )
                }
            }

            val displayCount = if (uiState.isHybridRunning) {
                uiState.stats.remaining
            } else {
                uiState.activeCount
            }
            Text(
                text = displayCount.toString(),
                style = TextStyle(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 54.sp,
                    brush = Brush.verticalGradient(listOf(Color.White, GoldBright, GoldAccent))
                ),
                modifier = Modifier
                    .scale(bumpScale)
                    .testTag("results_count")
            )

            val pingLabel = "PING <${uiState.scanConfig.latencyLimitMs.toInt()}ms"
            if (uiState.showScanStats || uiState.isHybridRunning) {
                if (isTablet) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MiniStatBox("PARSED", uiState.stats.unique.takeIf { it > 0 } ?: uiState.stats.total, false, Modifier.weight(1f))
                        MiniStatBox("TCP OK", uiState.stats.tcpAlive, false, Modifier.weight(1f))
                        MiniStatBox(pingLabel, uiState.stats.lowLatency, false, Modifier.weight(1f))
                        MiniStatBox("VERIFIED", uiState.stats.verified, true, Modifier.weight(1f))
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MiniStatBox("PARSED", uiState.stats.unique.takeIf { it > 0 } ?: uiState.stats.total, false, Modifier.weight(1f))
                            MiniStatBox("TCP OK", uiState.stats.tcpAlive, false, Modifier.weight(1f))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MiniStatBox(pingLabel, uiState.stats.lowLatency, false, Modifier.weight(1f))
                            MiniStatBox("VERIFIED", uiState.stats.verified, true, Modifier.weight(1f))
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(StatusWarn))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.vpn_warning),
                    fontSize = 11.sp,
                    lineHeight = 16.sp,
                    color = Color(0xFFE0B446),
                    textAlign = TextAlign.Center
                )
            }

            AnimatedVisibility(visible = uiState.canResumeInterrupted) {
                Button(
                    onClick = onResumeScan,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.3.dp, StatusGood),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StatusGoodBg,
                        contentColor = StatusGood
                    ),
                    contentPadding = PaddingValues(vertical = 13.dp, horizontal = 16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("resume_scan_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "RESUME CHECKPOINT (${uiState.resumableRemainingCount} LEFT)",
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp,
                        letterSpacing = 0.8.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }

            val canRunHybrid = (uiState.extractedUris.isNotEmpty() || uiState.rawInput.isNotBlank()) && !uiState.isBusy
            val glowAlpha = if (uiState.isHybridRunning) {
                val pulse = rememberInfiniteTransition(label = "hybrid")
                pulse.animateFloat(
                    initialValue = 0.14f,
                    targetValue = 0.30f,
                    animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
                    label = "hybridGlow"
                ).value
            } else {
                0.18f
            }

            Button(
                onClick = onStartHybridScan,
                enabled = canRunHybrid,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.3.dp, if (canRunHybrid || uiState.isHybridRunning) GoldBright else SubtleBorder),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (uiState.isHybridRunning) GoldAccent.copy(alpha = glowAlpha) else Color(0x26C9A227),
                    contentColor = GoldBright,
                    disabledContainerColor = SurfaceInput,
                    disabledContentColor = TextDim
                ),
                contentPadding = PaddingValues(vertical = 14.dp, horizontal = 16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("hybrid_scan_button")
            ) {
                Icon(
                    imageVector = if (uiState.verifiedUris.isNotEmpty()) Icons.Rounded.VerifiedUser else Icons.Outlined.Shield,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = when {
                        uiState.isHybridRunning -> "HYBRID SCAN RUNNING…"
                        uiState.verifiedUris.isNotEmpty() || uiState.extractedUris.isNotEmpty() -> stringResource(R.string.btn_hybrid_again)
                        else -> stringResource(R.string.btn_hybrid_scan)
                    },
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 12.sp,
                    letterSpacing = 0.8.sp,
                    textAlign = TextAlign.Center,
                    lineHeight = 17.sp
                )
            }

            AnimatedVisibility(visible = uiState.isBusy) {
                OutlinedButton(
                    onClick = onCancelOperation,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, StatusBad.copy(alpha = 0.55f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = StatusBadBg,
                        contentColor = StatusBad
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("cancel_scan_button")
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.btn_cancel),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }

            val hasData = uiState.activeCount > 0
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onCopy,
                    enabled = hasData,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, if (hasData) Color(0x28FFFFFF) else SubtleBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0xFF0A0B0F),
                        contentColor = TextPrimary,
                        disabledContentColor = TextDim
                    ),
                    contentPadding = PaddingValues(vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("copy_configs_button")
                ) {
                    Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.btn_copy),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        letterSpacing = 0.8.sp
                    )
                }

                OutlinedButton(
                    onClick = onDownload,
                    enabled = hasData,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, if (hasData) Color(0x28FFFFFF) else SubtleBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0xFF0A0B0F),
                        contentColor = TextPrimary,
                        disabledContentColor = TextDim
                    ),
                    contentPadding = PaddingValues(vertical = 14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("export_txt_button")
                ) {
                    Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.btn_download),
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        letterSpacing = 0.8.sp
                    )
                }

                OutlinedButton(
                    onClick = onShowDiagnostics,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, GoldBorder),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0xFF0A0B0F),
                        contentColor = GoldAccent
                    ),
                    contentPadding = PaddingValues(vertical = 12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("diagnostics_button")
                ) {
                    Text(
                        text = "DIAGNOSTICS / BUG REPORT",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        letterSpacing = 0.8.sp
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "OUTPUT FORMAT:",
                    fontFamily = JetBrainsMonoFamily,
                    fontSize = 10.sp,
                    color = TextDim
                )
                Surface(
                    shape = RoundedCornerShape(99.dp),
                    color = Color(0xFF0B0C10),
                    border = BorderStroke(1.dp, GoldBorder),
                    modifier = Modifier
                        .clickable(onClick = onToggleExportFormat)
                        .testTag("export_format_toggle")
                ) {
                    Text(
                        text = if (uiState.exportBase64) "BASE64 SUB" else "RAW URI LIST",
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        color = GoldAccent,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
            }

            Text(
                text = uiState.resultHint,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = TextMuted,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun StageChip(
    label: String,
    progress: StageProgress,
    modifier: Modifier = Modifier
) {
    val (border, fg, bg) = when (progress.state) {
        StageState.IDLE -> Triple(SubtleBorder, TextMuted, Color(0xFF0B0C10))
        StageState.ACTIVE -> Triple(GoldAccent, GoldAccent, GoldTint)
        StageState.DONE -> Triple(StatusGood.copy(alpha = 0.45f), StatusGood, StatusGoodBg)
    }
    val borderColor = if (progress.state == StageState.ACTIVE) {
        val pulse by rememberInfiniteTransition(label = "stagePulse").animateFloat(
            initialValue = 0.25f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
            label = "stagePulseAlpha"
        )
        GoldAccent.copy(alpha = pulse)
    } else {
        border
    }
    val borderWidth = if (progress.state == StageState.ACTIVE) 1.5.dp else 1.dp

    val countText = when {
        progress.state == StageState.IDLE -> "—"
        progress.state == StageState.DONE -> "${progress.done}"
        progress.total > 0 -> "${progress.done}/${progress.total}"
        else -> "run"
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(borderWidth, borderColor, RoundedCornerShape(8.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 9.sp,
                color = fg,
                maxLines = 1
            )
            Text(
                text = countText,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 9.sp,
                color = fg,
                maxLines = 1
            )
        }
        val stagePct by animateFloatAsState(
            targetValue = progress.percent.coerceIn(0f, 1f),
            animationSpec = tween(durationMillis = 180),
            label = "stagePct"
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(Color(0xFF101218))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .graphicsLayer {
                        scaleX = stagePct
                        transformOrigin = TransformOrigin(0f, 0.5f)
                    }
                    .background(fg)
            )
        }
    }
}

@Composable
private fun MiniStatBox(
    label: String,
    value: Int,
    accent: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (accent) StatusGoodBg else Color(0xFF0A0B0F))
            .border(
                1.dp,
                if (accent) StatusGood.copy(alpha = 0.45f) else SubtleBorder,
                RoundedCornerShape(10.dp)
            )
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 8.sp,
            color = if (accent) StatusGood else TextMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value.toString(),
            fontFamily = JetBrainsMonoFamily,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 14.sp,
            color = if (accent) StatusGood else TextPrimary
        )
    }
}

@Composable
private fun TerminalLogRow(entry: TerminalLogEntry) {
    val (badgeBg, badgeFg, msgColor) = when (entry.level) {
        LogLevel.INFO -> Triple(StatusInfoBg, StatusInfo, Color(0xFFA0A7B4))
        LogLevel.SCAN -> Triple(GoldTint, GoldBright, Color(0xFFECE2BE))
        LogLevel.OK -> Triple(StatusGoodBg, StatusGood, Color(0xFFD6F5E0))
        LogLevel.ERROR -> Triple(StatusBadBg, StatusBad, Color(0xFFFCA5A5))
    }

    val styledMessage = remember(entry.id, entry.message) {
        buildAnnotatedString {
            append(entry.message)
            NUMBER_REGEX.findAll(entry.message).forEach { m ->
                addStyle(
                    SpanStyle(color = GoldBright, fontWeight = FontWeight.Bold),
                    m.range.first,
                    m.range.last + 1
                )
            }
            URL_REGEX.findAll(entry.message).forEach { m ->
                addStyle(
                    SpanStyle(color = StatusInfo),
                    m.range.first,
                    m.range.last + 1
                )
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "[${entry.timestamp}]",
            fontFamily = JetBrainsMonoFamily,
            fontSize = 10.sp,
            color = TextDim
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(badgeBg)
                .padding(horizontal = 5.dp, vertical = 1.dp)
        ) {
            Text(
                text = entry.level.badge,
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 9.sp,
                color = badgeFg
            )
        }
        Text(
            text = styledMessage,
            fontFamily = JetBrainsMonoFamily,
            fontSize = 11.sp,
            lineHeight = 16.sp,
            color = msgColor,
            modifier = Modifier.weight(1f)
        )
    }
}
