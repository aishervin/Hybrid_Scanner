package com.example.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.DefaultSources
import com.example.core.ScanPipeline
import com.example.core.net.PreflightAnalyzer
import com.example.core.SubscriptionExporter
import com.example.core.SubscriptionParser
import com.example.core.XrayEngine
import com.example.data.ConfigPreferences
import com.example.data.PersistedSession
import com.example.model.EffectiveScanProfile
import com.example.model.LogLevel
import com.example.model.NetworkHealth
import com.example.model.NodeSortMode
import com.example.model.NodeStatus
import com.example.model.NodeStatusFilter
import com.example.model.NodeVerdict
import com.example.model.PipelineStage
import com.example.model.PreflightReport
import com.example.model.ProtocolOption
import com.example.model.ProxyNode
import com.example.model.ResultMode
import com.example.model.ScanConfig
import com.example.model.ScanPhaseStatus
import com.example.model.ScanStats
import com.example.model.StageProgress
import com.example.model.StageState
import com.example.model.TerminalLogEntry
import com.example.model.TransportOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class ScannerUiState(
    val rawInput: String = "",
    val remark: String = DefaultSources.DEFAULT_REMARK,
    val maxOutputText: String = DefaultSources.DEFAULT_MAX_OUTPUT.toString(),
    val protocols: List<ProtocolOption> = DefaultSources.DEFAULT_PROTOCOLS,
    val transports: List<TransportOption> = DefaultSources.DEFAULT_TRANSPORTS,
    val autoRunHybrid: Boolean = true,
    val exportBase64: Boolean = false,
    val isExtracting: Boolean = false,
    val isHybridRunning: Boolean = false,
    val phaseStatus: ScanPhaseStatus = ScanPhaseStatus.IDLE,
    val termStatusText: String = "AWAITING COMMAND",
    val overallProgress: Float = 0f,
    val stages: Map<PipelineStage, StageProgress> = mapOf(
        PipelineStage.TCP to StageProgress(PipelineStage.TCP),
        PipelineStage.LATENCY to StageProgress(PipelineStage.LATENCY),
        PipelineStage.PAYLOAD to StageProgress(PipelineStage.PAYLOAD),
        PipelineStage.BROWSER to StageProgress(PipelineStage.BROWSER)
    ),
    val stats: ScanStats = ScanStats(),
    val showScanStats: Boolean = false,
    val logs: List<TerminalLogEntry> = emptyList(),
    val extractedUris: List<String> = emptyList(),
    val verifiedUris: List<String> = emptyList(),
    val resultMode: ResultMode = ResultMode.EXTRACTED,
    val resultHint: String = "Leave input empty for default pool and tap START for automated mining + real payload scan.",
    val allNodes: List<ProxyNode> = emptyList(),
    val nodeFilterQuery: String = "",
    val nodeSortMode: NodeSortMode = NodeSortMode.BEST,
    val nodeStatusFilter: NodeStatusFilter = NodeStatusFilter.LIVE,
    val scanConfig: ScanConfig = ScanConfig(),
    val preflight: PreflightReport? = null,
    val effectiveProfile: EffectiveScanProfile? = null,
    val isPreflightRunning: Boolean = false,
    val xrayReady: Boolean = false,
    val xrayVersion: String = "checking…",
    val xrayMajorVersion: Int = 26,
    val savedLocalPath: String = "",
    val toastMessage: String? = null
) {
    val activeUris: List<String>
        get() = if (resultMode == ResultMode.VERIFIED) verifiedUris else extractedUris

    val activeCount: Int
        get() = activeUris.size

    val isBusy: Boolean
        get() = isExtracting || isHybridRunning

    val resumableRemainingCount: Int
        get() = allNodes.count { it.status == NodeStatus.PENDING || it.status == NodeStatus.ALIVE }

    val canResumeInterrupted: Boolean
        get() = !isBusy && (phaseStatus == ScanPhaseStatus.INTERRUPTED || phaseStatus == ScanPhaseStatus.ERROR) && resumableRemainingCount > 0
}

class ScannerViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = ConfigPreferences(application)
    private val preflightAnalyzer = PreflightAnalyzer(application)
    private val logIdGen = AtomicLong(0L)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val persistLock = Any()
    private val runEpoch = AtomicLong(0L)

    private var activeJob: Job? = null
    private var activePipeline: ScanPipeline? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var lastTransportKey: String? = null
    @Volatile
    private var networkPauseRequested = false

    @Volatile
    private var lastCheckpointMs: Long = 0L

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<ScannerUiState> = _uiState.asStateFlow()

    init {
        val initialLogs = _uiState.value.logs
        val maxId = initialLogs.maxOfOrNull { it.id } ?: 0L
        logIdGen.set(maxId)

        if (initialLogs.isEmpty()) {
            appendLog("SYSTEM INITIALIZED. READY FOR AUTOMATED PIPELINE.", LogLevel.INFO)
        } else if (_uiState.value.phaseStatus == ScanPhaseStatus.INTERRUPTED) {
            val verifiedCount = _uiState.value.verifiedUris.size
            val remainingCount = _uiState.value.resumableRemainingCount
            val nodeCount = _uiState.value.allNodes.size
            appendLog(
                "Session restored ($nodeCount nodes, $verifiedCount verified, $remainingCount pending). Tap RESUME to continue from checkpoint.",
                LogLevel.SCAN
            )
        }
        probeXrayEngine()
    }

    private fun probeXrayEngine() {
        viewModelScope.launch(Dispatchers.IO) {
            val engine = XrayEngine(getApplication(), _uiState.value.scanConfig)
            val available = runCatching { engine.isAvailable() }.getOrDefault(false)
            val version = if (available) runCatching { engine.detectVersion() }.getOrDefault("") else ""
            val major = if (available) engine.majorVersion() else 26
            _uiState.update {
                it.copy(
                    xrayReady = available,
                    xrayVersion = version.ifBlank { if (available) "ready" else "unavailable" },
                    xrayMajorVersion = major
                )
            }
        }
    }

    private fun buildInitialState(): ScannerUiState {
        val saved = prefs.loadSession()
        val restoredNodes = if (saved.allNodes.isNotEmpty()) {
            saved.allNodes
        } else {
            restoreFallbackNodes(saved)
        }
        val rawPhase = runCatching { ScanPhaseStatus.valueOf(saved.phaseStatus) }
            .getOrDefault(ScanPhaseStatus.IDLE)
        val wasRunning = rawPhase == ScanPhaseStatus.EXTRACTING || rawPhase == ScanPhaseStatus.SCANNING
        val restoredPhase = if (wasRunning) ScanPhaseStatus.INTERRUPTED else rawPhase
        val restoredTermStatus = if (wasRunning) "INTERRUPTED" else saved.termStatusText

        val defaultStages = resetStages()
        val restoredStages = if (saved.stages.isNotEmpty()) {
            defaultStages.mapValues { (stage, fallback) ->
                val s = saved.stages[stage] ?: fallback
                if (wasRunning && s.state == StageState.ACTIVE) {
                    s.copy(state = StageState.IDLE)
                } else {
                    s
                }
            }
        } else {
            defaultStages
        }

        val pendingCount = restoredNodes.count { it.status == NodeStatus.PENDING || it.status == NodeStatus.ALIVE }
        val restoredStats = if (restoredNodes.isNotEmpty()) {
            saved.stats.copy(
                tcpAlive = restoredNodes.count { it.tcpOk },
                lowLatency = restoredNodes.count { it.status == NodeStatus.ALIVE || it.status == NodeStatus.VERIFIED },
                verified = restoredNodes.count { it.status == NodeStatus.VERIFIED },
                browserVerified = restoredNodes.count { it.browserCheckPassed },
                unstable = restoredNodes.count { it.effectiveVerdict == NodeVerdict.UNSTABLE },
                choked = restoredNodes.count { it.effectiveVerdict == NodeVerdict.CHOKED },
                dead = restoredNodes.count { it.effectiveVerdict == NodeVerdict.DEAD },
                remaining = pendingCount
            )
        } else {
            saved.stats
        }

        val restoredVerified = if (saved.verifiedUris.isNotEmpty()) {
            saved.verifiedUris
        } else {
            restoredNodes.filter { it.status == NodeStatus.VERIFIED }
                .sortedByDescending { it.qualityScore }
                .map { it.exportUri().trim() }
                .filter { it.isNotEmpty() }
                .distinct()
        }

        val restoredResultMode = runCatching { ResultMode.valueOf(saved.resultMode) }
            .getOrDefault(ResultMode.EXTRACTED)

        val defaultHint = when {
            wasRunning && pendingCount > 0 ->
                "Interrupted at ${restoredNodes.size - pendingCount}/${restoredNodes.size} nodes. Tap RESUME SCAN to finish remaining $pendingCount."
            restoredVerified.isNotEmpty() ->
                "Restored ${restoredVerified.size} verified configs from last session."
            saved.extractedUris.isNotEmpty() ->
                "Restored ${saved.extractedUris.size} extracted configs. Run Hybrid Scan to verify real traffic."
            else ->
                "Leave input empty for default pool and tap START for automated mining + real payload scan."
        }

        return ScannerUiState(
            rawInput = saved.rawInput,
            remark = saved.remark,
            maxOutputText = saved.maxOutput.toString(),
            protocols = DefaultSources.DEFAULT_PROTOCOLS.map {
                it.copy(selected = it.id in saved.selectedProtocols)
            },
            transports = DefaultSources.DEFAULT_TRANSPORTS.map {
                it.copy(selected = it.id in saved.selectedTransports)
            },
            autoRunHybrid = saved.autoRunHybrid,
            exportBase64 = saved.exportBase64,
            scanConfig = saved.scanConfig,
            preflight = saved.preflight,
            effectiveProfile = saved.effectiveProfile,
            extractedUris = saved.extractedUris,
            verifiedUris = restoredVerified,
            allNodes = restoredNodes,
            logs = saved.logs.takeLast(250),
            stages = restoredStages,
            showScanStats = saved.showScanStats || restoredNodes.any { it.tcpOk || it.status != NodeStatus.PENDING },
            resultMode = restoredResultMode,
            nodeSortMode = runCatching { NodeSortMode.valueOf(saved.nodeSortMode) }
                .getOrDefault(NodeSortMode.BEST),
            nodeStatusFilter = runCatching { NodeStatusFilter.valueOf(saved.nodeStatusFilter) }
                .getOrDefault(NodeStatusFilter.LIVE),
            stats = restoredStats,
            phaseStatus = restoredPhase,
            termStatusText = restoredTermStatus,
            overallProgress = saved.overallProgress,
            resultHint = if (wasRunning) defaultHint else saved.resultHint.ifBlank { defaultHint },
            savedLocalPath = saved.savedLocalPath
        )
    }

    private fun restoreFallbackNodes(saved: PersistedSession): List<ProxyNode> {
        val uris = if (saved.resultMode == ResultMode.VERIFIED.name && saved.verifiedUris.isNotEmpty()) {
            saved.verifiedUris
        } else {
            saved.extractedUris
        }
        return uris.mapNotNull { SubscriptionParser.parseUri(it, "restored") }
    }

    private fun persistState(immediate: Boolean) {
        val s = _uiState.value
        val snapshot = PersistedSession(
            rawInput = s.rawInput,
            remark = s.remark,
            maxOutput = s.maxOutputText.toIntOrNull() ?: DefaultSources.DEFAULT_MAX_OUTPUT,
            selectedProtocols = s.protocols.filter { it.selected }.map { it.id },
            selectedTransports = s.transports.filter { it.selected }.map { it.id },
            autoRunHybrid = s.autoRunHybrid,
            exportBase64 = s.exportBase64,
            scanConfig = s.scanConfig,
            preflight = s.preflight,
            effectiveProfile = s.effectiveProfile,
            extractedUris = s.extractedUris,
            verifiedUris = s.verifiedUris,
            allNodes = s.allNodes,
            logs = s.logs.takeLast(250),
            stages = s.stages,
            showScanStats = s.showScanStats,
            resultMode = s.resultMode.name,
            nodeSortMode = s.nodeSortMode.name,
            nodeStatusFilter = s.nodeStatusFilter.name,
            stats = s.stats,
            phaseStatus = s.phaseStatus.name,
            termStatusText = s.termStatusText,
            overallProgress = s.overallProgress,
            resultHint = s.resultHint,
            savedLocalPath = s.savedLocalPath
        )
        if (immediate) {
            synchronized(persistLock) {
                prefs.saveSession(snapshot, immediate = true)
            }
        } else {
            viewModelScope.launch(Dispatchers.IO) {
                synchronized(persistLock) {
                    prefs.saveSession(snapshot, immediate = false)
                }
            }
        }
    }

    fun persistNow() {
        persistState(immediate = true)
    }

    fun updateRawInput(value: String) {
        _uiState.update { it.copy(rawInput = value) }
        persistState(immediate = false)
    }

    fun appendFileContent(fileName: String, content: String, bytesSize: Int) {
        _uiState.update {
            val merged = if (it.rawInput.isBlank()) content else "${it.rawInput}\n$content"
            it.copy(rawInput = merged)
        }
        appendLog("Attached file: $fileName (${"%.1f".format(bytesSize / 1024.0)} KB)", LogLevel.OK)
        persistState(immediate = true)
    }

    fun updateRemark(value: String) {
        _uiState.update { it.copy(remark = value) }
        persistState(immediate = false)
    }

    fun updateMaxOutput(value: String) {
        val cleaned = value.filter { it.isDigit() }
        _uiState.update { it.copy(maxOutputText = cleaned) }
        persistState(immediate = false)
    }

    fun selectMaxOutputPreset(count: Int) {
        _uiState.update { it.copy(maxOutputText = count.toString()) }
        persistState(immediate = true)
    }

    fun toggleProtocol(id: String) {
        _uiState.update { state ->
            val updated = state.protocols.map {
                if (it.id == id) it.copy(selected = !it.selected) else it
            }
            state.copy(protocols = updated)
        }
        persistState(immediate = true)
    }

    fun toggleTransport(id: String) {
        _uiState.update { state ->
            val updated = state.transports.map {
                if (it.id == id) it.copy(selected = !it.selected) else it
            }
            state.copy(transports = updated)
        }
        persistState(immediate = true)
    }

    fun toggleAutoRunHybrid(enabled: Boolean) {
        _uiState.update { it.copy(autoRunHybrid = enabled) }
        persistState(immediate = true)
    }

    fun toggleExportFormat() {
        _uiState.update { it.copy(exportBase64 = !it.exportBase64) }
        persistState(immediate = true)
    }

    fun setResultMode(mode: ResultMode) {
        _uiState.update { it.copy(resultMode = mode) }
        persistState(immediate = true)
    }

    fun updateNodeFilter(query: String) {
        _uiState.update { it.copy(nodeFilterQuery = query) }
    }

    fun setNodeSortMode(mode: NodeSortMode) {
        _uiState.update { it.copy(nodeSortMode = mode) }
        persistState(immediate = false)
    }

    fun setNodeStatusFilter(filter: NodeStatusFilter) {
        _uiState.update { it.copy(nodeStatusFilter = filter) }
        persistState(immediate = false)
    }

    fun updateScanConfig(config: ScanConfig) {
        _uiState.update { cur ->
            val recalibrated = cur.preflight?.let { PreflightAnalyzer.calibrate(it, config) }
            cur.copy(scanConfig = config, effectiveProfile = recalibrated)
        }
        persistState(immediate = true)
    }

    fun resetConfigDefaults() {
        val defaults = ScanConfig.hybridPreset()
        _uiState.update {
            it.copy(
                scanConfig = defaults,
                autoRunHybrid = true,
                toastMessage = "Tuning reset to Hybrid defaults"
            )
        }
        persistState(immediate = true)
    }

    fun resetSession() {
        runEpoch.incrementAndGet()
        activePipeline?.stop()
        activeJob?.cancel()
        activePipeline = null
        activeJob = null
        _uiState.update { cur ->
            cur.copy(
                rawInput = "",
                isExtracting = false,
                isHybridRunning = false,
                phaseStatus = ScanPhaseStatus.IDLE,
                termStatusText = "AWAITING COMMAND",
                overallProgress = 0f,
                stages = resetStages(),
                stats = ScanStats(),
                showScanStats = false,
                preflight = null,
                effectiveProfile = null,
                isPreflightRunning = false,
                logs = emptyList(),
                extractedUris = emptyList(),
                verifiedUris = emptyList(),
                allNodes = emptyList(),
                nodeFilterQuery = "",
                nodeStatusFilter = NodeStatusFilter.LIVE,
                resultMode = ResultMode.EXTRACTED,
                savedLocalPath = "",
                resultHint = "Session reset. Leave input empty for default pool and tap START.",
                toastMessage = "Session reset"
            )
        }
        appendLog("Session reset. Ready for new automated pipeline.", LogLevel.INFO)
        prefs.clearSessionFile()
        persistState(immediate = true)
    }

    fun fullFactoryReset() {
        resetSession()
        val defaults = ScanConfig.hybridPreset()
        _uiState.update { cur ->
            cur.copy(
                remark = DefaultSources.DEFAULT_REMARK,
                maxOutputText = DefaultSources.DEFAULT_MAX_OUTPUT.toString(),
                protocols = DefaultSources.DEFAULT_PROTOCOLS,
                transports = DefaultSources.DEFAULT_TRANSPORTS,
                autoRunHybrid = true,
                exportBase64 = false,
                scanConfig = defaults,
                nodeSortMode = NodeSortMode.BEST,
                toastMessage = "All settings and session data reset"
            )
        }
        prefs.clearSessionFile()
        persistState(immediate = true)
    }

    fun clearToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }

    fun notifyToast(message: String) {
        _uiState.update { it.copy(toastMessage = message) }
    }

    fun clearTerminal() {
        _uiState.update { it.copy(logs = emptyList()) }
        appendLog("Terminal cleared.", LogLevel.INFO)
        persistState(immediate = false)
    }

    fun appendLog(message: String, level: LogLevel = LogLevel.INFO) {
        val entry = TerminalLogEntry(
            id = logIdGen.incrementAndGet(),
            timestamp = synchronized(timeFmt) { timeFmt.format(Date()) },
            level = level,
            message = message
        )
        _uiState.update { state ->
            val next = (state.logs + entry).takeLast(250)
            state.copy(logs = next)
        }
    }

    private suspend fun ensurePreflight(force: Boolean = false): EffectiveScanProfile {
        val state = _uiState.value
        val cached = state.preflight
        if (!force && cached != null &&
            System.currentTimeMillis() - cached.timestampMs < 120_000L
        ) {
            val existing = state.effectiveProfile
            if (existing != null) return existing
            val calibrated = PreflightAnalyzer.calibrate(cached, state.scanConfig)
            _uiState.update { it.copy(effectiveProfile = calibrated) }
            return calibrated
        }

        appendLog("Pre-flight: probing link, DNS, egress and direct TLS baseline…", LogLevel.SCAN)
        _uiState.update { it.copy(isPreflightRunning = true) }
        val report = try {
            preflightAnalyzer.analyze()
        } catch (e: CancellationException) {
            _uiState.update { it.copy(isPreflightRunning = false) }
            throw e
        } catch (_: Throwable) {
            PreflightReport(
                timestampMs = System.currentTimeMillis(),
                health = NetworkHealth.UNKNOWN,
                notes = "Pre-flight probe failed; falling back to manual/default profile."
            )
        }
        val profile = PreflightAnalyzer.calibrate(report, _uiState.value.scanConfig)
        _uiState.update {
            it.copy(
                preflight = report,
                effectiveProfile = profile,
                isPreflightRunning = false
            )
        }
        val healthText = report.health.label
        val ipText = report.displayPublicIp.ifBlank { "IP hidden" }
        appendLog(
            "Pre-flight: $healthText · ${report.linkLabel} · $ipText · ${profile.mode}",
            if (report.health == NetworkHealth.RESTRICTED) LogLevel.ERROR else LogLevel.INFO
        )
        return profile
    }

    fun refreshPreflight() {
        if (_uiState.value.isBusy || _uiState.value.isPreflightRunning) return
        viewModelScope.launch(Dispatchers.IO) {
            ensurePreflight(force = true)
            persistState(immediate = true)
        }
    }

    fun startExtraction() {
        if (_uiState.value.isBusy || _uiState.value.isPreflightRunning) return
        val allowedProtos = _uiState.value.protocols.filter { it.selected }.map { it.id }.toSet()
        val allowedNets = _uiState.value.transports.filter { it.selected }.map { it.id }.toSet()
        if (allowedProtos.isEmpty() || allowedNets.isEmpty()) {
            notifyToast("Select at least one protocol and one transport")
            return
        }
        val maxOut = (_uiState.value.maxOutputText.toIntOrNull() ?: DefaultSources.DEFAULT_MAX_OUTPUT)
            .coerceIn(1, 20000)
        val shouldAutoHybrid = _uiState.value.autoRunHybrid

        val epoch = runEpoch.incrementAndGet()
        activeJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isExtracting = true,
                    phaseStatus = ScanPhaseStatus.EXTRACTING,
                    termStatusText = "EXTRACTING SOURCES",
                    overallProgress = 0.04f,
                    extractedUris = emptyList(),
                    verifiedUris = emptyList(),
                    allNodes = emptyList(),
                    resultMode = ResultMode.EXTRACTED,
                    showScanStats = shouldAutoHybrid,
                    stats = ScanStats(),
                    stages = resetStages(),
                    resultHint = if (shouldAutoHybrid) {
                        "Automated pipeline running: Extract → TCP → Xray Ping → Payload → Browser…"
                    } else {
                        "Extracting and scoring configurations…"
                    }
                )
            }

            try {
                ensurePreflight(force = true)
                val summary = SubscriptionParser.extractAndScore(
                    rawInput = _uiState.value.rawInput,
                    allowedProtocols = allowedProtos,
                    allowedTransports = allowedNets,
                    remarkTag = _uiState.value.remark,
                    maxOutput = maxOut,
                    onLog = { msg, lvl -> appendLog(msg, lvl) },
                    onProgress = { pct, title ->
                        val scaled = if (shouldAutoHybrid) pct * 0.2f else pct
                        _uiState.update {
                            it.copy(overallProgress = scaled, termStatusText = title)
                        }
                    }
                )

                appendLog(
                    "Extracted ${summary.extractedUris.size} unique candidates (from ${summary.rawDiscoveredCount} raw).",
                    LogLevel.OK
                )

                _uiState.update {
                    it.copy(
                        isExtracting = false,
                        extractedUris = summary.extractedUris,
                        allNodes = summary.nodes,
                        stats = ScanStats(
                            total = summary.rawDiscoveredCount,
                            unique = summary.nodes.size,
                            duplicates = (summary.rawDiscoveredCount - summary.nodes.size - summary.filterDrops).coerceAtLeast(0),
                            remaining = summary.nodes.size
                        ),
                        resultMode = ResultMode.EXTRACTED
                    )
                }
                persistState(immediate = true)

                if (summary.nodes.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            phaseStatus = ScanPhaseStatus.IDLE,
                            termStatusText = "0 MATCHED",
                            overallProgress = 1f,
                            resultHint = "No matching configs found. Enable more protocols/transports or paste fresh links.",
                            toastMessage = "0 matching configs extracted"
                        )
                    }
                    persistState(immediate = true)
                    return@launch
                }

                if (epoch != runEpoch.get()) return@launch
                if (shouldAutoHybrid) {
                    executeHybridPipeline(preParsedNodes = summary.nodes, rawInputs = null, resumeExisting = false, runEpochSnapshot = epoch)
                } else {
                    appendLog("Auto-Hybrid is OFF. Press HYBRID SCAN to verify real upload + download.", LogLevel.SCAN)
                    _uiState.update {
                        it.copy(
                            phaseStatus = ScanPhaseStatus.IDLE,
                            termStatusText = "EXTRACTED ${summary.extractedUris.size}",
                            overallProgress = 1f,
                            resultHint = "Extracted ${summary.extractedUris.size} candidates. Tap HYBRID SCAN to keep only working configs.",
                            toastMessage = "${summary.extractedUris.size} configs extracted"
                        )
                    }
                    persistState(immediate = true)
                }
            } catch (_: CancellationException) {
                if (epoch != runEpoch.get()) return@launch
                appendLog("Operation cancelled by user.", LogLevel.ERROR)
                _uiState.update {
                    it.copy(
                        isExtracting = false,
                        isHybridRunning = false,
                        isPreflightRunning = false,
                        phaseStatus = ScanPhaseStatus.INTERRUPTED,
                        termStatusText = "CANCELLED",
                        overallProgress = 0f
                    )
                }
                persistState(immediate = true)
            } catch (e: Throwable) {
                if (epoch != runEpoch.get()) return@launch
                appendLog("Extraction error: ${e.message ?: "unknown"}", LogLevel.ERROR)
                _uiState.update {
                    it.copy(
                        isExtracting = false,
                        isHybridRunning = false,
                        isPreflightRunning = false,
                        phaseStatus = ScanPhaseStatus.ERROR,
                        termStatusText = "ERROR DETECTED",
                        overallProgress = 0f,
                        toastMessage = e.message ?: "Extraction failed"
                    )
                }
                persistState(immediate = true)
            }
        }
    }

    fun startHybridScan() {
        val state = _uiState.value
        if (state.isBusy || state.isPreflightRunning) return

        val existingNodes = if (state.extractedUris.isNotEmpty() && state.allNodes.isNotEmpty()) {
            state.allNodes
        } else {
            emptyList()
        }

        val inputs = if (existingNodes.isEmpty() && state.extractedUris.isNotEmpty()) {
            listOf(state.extractedUris.joinToString("\n"))
        } else if (existingNodes.isEmpty() && state.rawInput.isNotBlank()) {
            state.rawInput.lines().map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            emptyList()
        }

        if (existingNodes.isEmpty() && inputs.isEmpty()) {
            notifyToast("Paste configs or run START first")
            return
        }

        val epoch = runEpoch.incrementAndGet()
        activeJob = viewModelScope.launch(Dispatchers.IO) {
            ensurePreflight(force = true)
            executeHybridPipeline(
                preParsedNodes = existingNodes.ifEmpty { null },
                rawInputs = inputs.ifEmpty { null },
                resumeExisting = false,
                runEpochSnapshot = epoch
            )
        }
    }

    fun resumeInterruptedScan() {
        val state = _uiState.value
        if (state.isBusy || state.isPreflightRunning || state.allNodes.isEmpty()) return
        val epoch = runEpoch.incrementAndGet()
        activeJob = viewModelScope.launch(Dispatchers.IO) {
            ensurePreflight()
            executeHybridPipeline(
                preParsedNodes = state.allNodes,
                rawInputs = null,
                resumeExisting = true,
                runEpochSnapshot = epoch
            )
        }
    }

    private suspend fun executeHybridPipeline(
        preParsedNodes: List<ProxyNode>?,
        rawInputs: List<String>?,
        resumeExisting: Boolean,
        runEpochSnapshot: Long
    ) {
        val state = _uiState.value
        val candidateCount = preParsedNodes?.size ?: state.extractedUris.size.takeIf { it > 0 } ?: rawInputs?.size ?: 0
        lastCheckpointMs = System.currentTimeMillis()

        val preservedVerified = if (resumeExisting && preParsedNodes != null) {
            preParsedNodes.filter { it.status == NodeStatus.VERIFIED }
                .sortedByDescending { it.qualityScore }
                .mapNotNull { it.exportUri().trim().takeIf { u -> u.isNotEmpty() } }
                .distinct()
        } else {
            emptyList()
        }

        _uiState.update {
            it.copy(
                isExtracting = false,
                isHybridRunning = true,
                phaseStatus = ScanPhaseStatus.SCANNING,
                termStatusText = if (resumeExisting) "RESUMING" else "SCANNING",
                overallProgress = if (resumeExisting) maxOf(it.overallProgress, 0.1f) else 0.05f,
                verifiedUris = preservedVerified,
                resultMode = ResultMode.EXTRACTED,
                showScanStats = true,
                stats = if (resumeExisting && preParsedNodes != null) {
                    ScanStats(
                        total = maxOf(it.stats.total, candidateCount),
                        unique = candidateCount,
                        tcpAlive = preParsedNodes.count { n -> n.tcpOk },
                        lowLatency = preParsedNodes.count { n -> n.status == NodeStatus.ALIVE || n.status == NodeStatus.VERIFIED },
                        verified = preservedVerified.size,
                        browserVerified = preParsedNodes.count { it.browserCheckPassed },
                        unstable = preParsedNodes.count { it.effectiveVerdict == NodeVerdict.UNSTABLE },
                        choked = preParsedNodes.count { it.effectiveVerdict == NodeVerdict.CHOKED },
                        dead = preParsedNodes.count { it.effectiveVerdict == NodeVerdict.DEAD },
                        remaining = preParsedNodes.count { n -> n.status == NodeStatus.PENDING || n.status == NodeStatus.ALIVE }
                    )
                } else {
                    ScanStats(
                        total = maxOf(it.stats.total, candidateCount),
                        unique = candidateCount,
                        remaining = candidateCount
                    )
                },
                stages = if (resumeExisting) it.stages else resetStages(),
                resultHint = if (resumeExisting) {
                    "Resuming interrupted scan from checkpoint…"
                } else {
                    "Running 4-stage Hybrid Scan (TCP → Xray Ping → Payload → Browser)…"
                }
            )
        }

        appendLog(if (resumeExisting) "━━━ RESUMING HYBRID SCAN ━━━" else "━━━ HYBRID SCAN START ━━━", LogLevel.SCAN)
        registerNetworkWatch()

        val pipeline = ScanPipeline(
            context = getApplication(),
            config = _uiState.value.scanConfig,
            profile = _uiState.value.effectiveProfile
                ?: EffectiveScanProfile.fromConfig(_uiState.value.scanConfig),
            callbacks = object : ScanPipeline.Callbacks {
                override fun onLog(message: String, level: LogLevel) {
                    appendLog(message, level)
                }

                override fun onStageStart(stage: PipelineStage, total: Int) {
                    _uiState.update { cur ->
                        val nextStages = cur.stages.toMutableMap()
                        nextStages[stage] = StageProgress(stage, StageState.ACTIVE, 0, total)
                        cur.copy(stages = nextStages)
                    }
                }

                override fun onStageProgress(stage: PipelineStage, done: Int, total: Int) {
                    val stageIdx = when (stage) {
                        PipelineStage.TCP -> 0
                        PipelineStage.LATENCY -> 1
                        PipelineStage.PAYLOAD -> 2
                        PipelineStage.BROWSER -> 3
                    }
                    val stageLabel = when (stage) {
                        PipelineStage.TCP -> "TCP"
                        PipelineStage.LATENCY -> "PING"
                        PipelineStage.PAYLOAD -> "PAYLOAD"
                        PipelineStage.BROWSER -> "WEB"
                    }
                    val pct = ((stageIdx * 25.0f) + ((done.toFloat() / maxOf(total, 1)) * 25.0f)) / 100f
                    _uiState.update { cur ->
                        val nextStages = cur.stages.toMutableMap()
                        nextStages[stage] = StageProgress(stage, StageState.ACTIVE, done, total)
                        cur.copy(
                            stages = nextStages,
                            overallProgress = maxOf(cur.overallProgress, pct.coerceIn(0.05f, 0.99f)),
                            termStatusText = "$stageLabel $done/$total"
                        )
                    }
                }

                override fun onStageDone(stage: PipelineStage, passed: Int, total: Int) {
                    _uiState.update { cur ->
                        val nextStages = cur.stages.toMutableMap()
                        nextStages[stage] = StageProgress(stage, StageState.DONE, passed, total)
                        cur.copy(stages = nextStages)
                    }
                }

                override fun onNodesUpdated(nodes: List<ProxyNode>, stats: ScanStats) {
                    val liveVerified = nodes
                        .filter { it.status == NodeStatus.VERIFIED }
                        .sortedByDescending { it.qualityScore }
                        .mapNotNull { it.exportUri().trim().takeIf { u -> u.isNotEmpty() } }
                        .distinct()

                    _uiState.update { cur ->
                        cur.copy(
                            allNodes = nodes,
                            verifiedUris = liveVerified,
                            stats = stats.copy(
                                total = maxOf(cur.stats.total, stats.total)
                            )
                        )
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastCheckpointMs >= 1_500L) {
                        lastCheckpointMs = now
                        persistState(immediate = false)
                    }
                }
            }
        )
        activePipeline = pipeline

        try {
            val finalNodes = if (preParsedNodes != null) {
                pipeline.runNodes(preParsedNodes, resumeExisting = resumeExisting)
            } else {
                pipeline.run(rawInputs ?: emptyList())
            }

            val sortedVerifiedNodes = finalNodes
                .filter { it.status == NodeStatus.VERIFIED }
                .sortedByDescending { it.qualityScore }

            val verifiedList = sortedVerifiedNodes
                .map { it.exportUri().trim() }
                .filter { it.isNotEmpty() }
                .distinct()

            val base64Export = SubscriptionExporter.exportUris(
                verifiedList,
                SubscriptionExporter.Format.BASE64
            )
            val savedPath = runCatching { prefs.saveLocalExport(base64Export) }.getOrDefault("")

            if (verifiedList.isNotEmpty()) {
                appendLog(
                    "Pipeline complete: ${verifiedList.size} configs verified with real download + upload.",
                    LogLevel.OK
                )
            } else {
                appendLog(
                    "Pipeline complete: 0 configs passed real payload verification.",
                    LogLevel.ERROR
                )
            }

            val finalStats = ScanStats(
                total = maxOf(_uiState.value.stats.total, finalNodes.size),
                unique = finalNodes.size,
                duplicates = _uiState.value.stats.duplicates,
                tcpAlive = finalNodes.count { it.tcpOk },
                lowLatency = finalNodes.count { it.status == NodeStatus.ALIVE || it.status == NodeStatus.VERIFIED },
                verified = verifiedList.size,
                browserVerified = finalNodes.count { it.browserCheckPassed },
                unstable = finalNodes.count { it.effectiveVerdict == NodeVerdict.UNSTABLE },
                choked = finalNodes.count { it.effectiveVerdict == NodeVerdict.CHOKED },
                dead = finalNodes.count { it.effectiveVerdict == NodeVerdict.DEAD },
                remaining = 0
            )

            _uiState.update {
                it.copy(
                    isHybridRunning = false,
                    phaseStatus = ScanPhaseStatus.DONE,
                    termStatusText = if (verifiedList.isNotEmpty()) "VERIFIED (${verifiedList.size})" else "0 VERIFIED",
                    overallProgress = 1f,
                    allNodes = finalNodes,
                    stats = finalStats,
                    verifiedUris = verifiedList,
                    resultMode = ResultMode.VERIFIED,
                    savedLocalPath = savedPath,
                    resultHint = if (verifiedList.isNotEmpty()) {
                        "${verifiedList.size} configs passed TCP + Xray Ping + Real Payload + Browser check (sorted by health score). Copy or download now."
                    } else {
                        "0 configs passed the payload threshold. Switch to RAW for extracted list or relax Tuning limits."
                    },
                    toastMessage = if (verifiedList.isNotEmpty()) {
                        "Verified ${verifiedList.size} working configs"
                    } else {
                        "0 configs passed payload check"
                    }
                )
            }
            persistState(immediate = true)
        } catch (_: CancellationException) {
            pipeline.stop()
            if (runEpochSnapshot != runEpoch.get()) return
            appendLog("Hybrid Scan paused/cancelled by user. Progress saved.", LogLevel.SCAN)
            _uiState.update {
                it.copy(
                    isHybridRunning = false,
                    isPreflightRunning = false,
                    phaseStatus = ScanPhaseStatus.INTERRUPTED,
                    termStatusText = "INTERRUPTED",
                    resultHint = "Scan paused. Tap RESUME SCAN to continue remaining ${it.resumableRemainingCount} nodes."
                )
            }
            persistState(immediate = true)
        } catch (e: Throwable) {
            pipeline.stop()
            if (runEpochSnapshot != runEpoch.get()) return
            appendLog("Hybrid Scan failed: ${e.message ?: "unknown error"}", LogLevel.ERROR)
            _uiState.update {
                it.copy(
                    isHybridRunning = false,
                    isPreflightRunning = false,
                    phaseStatus = ScanPhaseStatus.ERROR,
                    termStatusText = "SCAN ERROR",
                    resultHint = "Scan failed, partial progress preserved. Tap RESUME or RE-RUN.",
                    toastMessage = e.message ?: "Hybrid Scan failed"
                )
            }
            persistState(immediate = true)
        } finally {
            unregisterNetworkWatch()
            activePipeline = null
        }
    }

    private fun registerNetworkWatch() {
        unregisterNetworkWatch()
        val cm = getApplication<Application>()
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val activeCaps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        lastTransportKey = transportKey(activeCaps)
        networkPauseRequested = false
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                val next = transportKey(caps)
                val previous = lastTransportKey
                lastTransportKey = next
                if (previous != null && previous != next &&
                    !networkPauseRequested && _uiState.value.isHybridRunning
                ) {
                    networkPauseRequested = true
                    appendLog(
                        "Network changed ($previous → $next). Pausing scan; tap RESUME to continue on the new link.",
                        LogLevel.ERROR
                    )
                    viewModelScope.launch { cancelOperation() }
                }
            }

            override fun onLost(network: Network) {
                if (!networkPauseRequested && _uiState.value.isHybridRunning) {
                    networkPauseRequested = true
                    appendLog("Default network lost. Pausing scan; tap RESUME when connected.", LogLevel.ERROR)
                    viewModelScope.launch { cancelOperation() }
                }
            }
        }
        runCatching { cm.registerDefaultNetworkCallback(callback) }
            .onSuccess { networkCallback = callback }
    }

    private fun unregisterNetworkWatch() {
        val callback = networkCallback ?: return
        networkCallback = null
        val cm = getApplication<Application>()
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching { cm?.unregisterNetworkCallback(callback) }
    }

    private fun transportKey(caps: NetworkCapabilities?): String = when {
        caps == null -> "NONE"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
        else -> "OTHER"
    }

    fun cancelOperation() {
        activePipeline?.stop()
        activeJob?.cancel()
    }

    fun getExportContent(format: SubscriptionExporter.Format): String {
        val state = _uiState.value
        return SubscriptionExporter.exportUris(state.activeUris, format)
    }

    private fun resetStages(): Map<PipelineStage, StageProgress> = mapOf(
        PipelineStage.TCP to StageProgress(PipelineStage.TCP),
        PipelineStage.LATENCY to StageProgress(PipelineStage.LATENCY),
        PipelineStage.PAYLOAD to StageProgress(PipelineStage.PAYLOAD),
        PipelineStage.BROWSER to StageProgress(PipelineStage.BROWSER)
    )

    override fun onCleared() {
        super.onCleared()
        persistNow()
        unregisterNetworkWatch()
        activePipeline?.stop()
        activeJob?.cancel()
    }
}
