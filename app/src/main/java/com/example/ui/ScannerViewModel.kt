package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.DefaultSources
import com.example.core.ScanPipeline
import com.example.core.SubscriptionExporter
import com.example.core.SubscriptionParser
import com.example.core.XrayEngine
import com.example.data.ConfigPreferences
import com.example.data.PersistedSession
import com.example.model.LogLevel
import com.example.model.NodeStatus
import com.example.model.PipelineStage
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
    val isExtracting: Boolean = false,
    val isHybridRunning: Boolean = false,
    val phaseStatus: ScanPhaseStatus = ScanPhaseStatus.IDLE,
    val termStatusText: String = "AWAITING COMMAND",
    val overallProgress: Float = 0f,
    val stages: Map<PipelineStage, StageProgress> = mapOf(
        PipelineStage.TCP to StageProgress(PipelineStage.TCP),
        PipelineStage.LATENCY to StageProgress(PipelineStage.LATENCY),
        PipelineStage.PAYLOAD to StageProgress(PipelineStage.PAYLOAD)
    ),
    val stats: ScanStats = ScanStats(),
    val showScanStats: Boolean = false,
    val logs: List<TerminalLogEntry> = emptyList(),
    val extractedUris: List<String> = emptyList(),
    val verifiedUris: List<String> = emptyList(),
    val resultMode: ResultMode = ResultMode.EXTRACTED,
    val resultHint: String = "Copy/export the extracted list, or run Hybrid Scan to keep only configs that pass a real upload + download test.",
    val allNodes: List<ProxyNode> = emptyList(),
    val nodeFilterQuery: String = "",
    val nodeStatusFilter: NodeStatus? = null,
    val scanConfig: ScanConfig = ScanConfig(),
    val xrayReady: Boolean = false,
    val xrayVersion: String = "",
    val savedLocalPath: String = "",
    val toastMessage: String? = null
) {
    val activeUris: List<String>
        get() = if (resultMode == ResultMode.VERIFIED) verifiedUris else extractedUris

    val activeCount: Int
        get() = activeUris.size

    val isBusy: Boolean
        get() = isExtracting || isHybridRunning
}

class ScannerViewModel(application: Application) : AndroidViewModel(application) {
    private val prefs = ConfigPreferences(application)
    private val logIdGen = AtomicLong(0L)
    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    private var activeJob: Job? = null
    private var activePipeline: ScanPipeline? = null

    private val _uiState = MutableStateFlow(buildInitialState())
    val uiState: StateFlow<ScannerUiState> = _uiState.asStateFlow()

    init {
        appendLog("SYSTEM INITIALIZED. READY FOR EXTRACTION.", LogLevel.INFO)
        _uiState.update {
            it.copy(xrayReady = true, xrayVersion = "on-demand")
        }
    }

    private fun buildInitialState(): ScannerUiState {
        val saved = prefs.loadSession()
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
            scanConfig = saved.scanConfig,
            extractedUris = saved.extractedUris,
            verifiedUris = saved.verifiedUris,
            resultMode = runCatching { ResultMode.valueOf(saved.resultMode) }
                .getOrDefault(ResultMode.EXTRACTED),
            allNodes = restoreNodes(saved),
            stats = saved.stats,
            phaseStatus = runCatching { ScanPhaseStatus.valueOf(saved.phaseStatus) }
                .getOrDefault(ScanPhaseStatus.IDLE),
            termStatusText = saved.termStatusText,
            overallProgress = saved.overallProgress,
            resultHint = saved.resultHint,
            savedLocalPath = saved.savedLocalPath,
            xrayReady = true,
            xrayVersion = "on-demand"
        )
    }

    private fun restoreNodes(saved: PersistedSession): List<ProxyNode> {
        val uris = if (saved.resultMode == ResultMode.VERIFIED.name) {
            saved.verifiedUris
        } else {
            saved.extractedUris
        }
        return uris.mapNotNull { SubscriptionParser.parseUri(it, "restored") }
    }

    /** Writes one consistent snapshot; called after every meaningful state change. */
    private fun persistState(immediate: Boolean) {
        val s = _uiState.value
        prefs.saveSession(
            PersistedSession(
                rawInput = s.rawInput,
                remark = s.remark,
                maxOutput = s.maxOutputText.toIntOrNull()
                    ?: DefaultSources.DEFAULT_MAX_OUTPUT,
                selectedProtocols = s.protocols.filter { it.selected }.map { it.id },
                selectedTransports = s.transports.filter { it.selected }.map { it.id },
                scanConfig = s.scanConfig,
                extractedUris = s.extractedUris,
                verifiedUris = s.verifiedUris,
                resultMode = s.resultMode.name,
                stats = s.stats,
                phaseStatus = s.phaseStatus.name,
                termStatusText = s.termStatusText,
                overallProgress = s.overallProgress,
                resultHint = s.resultHint,
                savedLocalPath = s.savedLocalPath
            ),
            immediate = immediate
        )
    }

    /** Public flush used by MainActivity.onStop() and onCleared(). */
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

    fun setResultMode(mode: ResultMode) {
        _uiState.update { it.copy(resultMode = mode) }
        persistState(immediate = true)
    }

    fun updateNodeFilter(query: String) {
        _uiState.update { it.copy(nodeFilterQuery = query) }
    }

    fun updateNodeStatusFilter(status: NodeStatus?) {
        _uiState.update { it.copy(nodeStatusFilter = status) }
    }

    fun updateScanConfig(config: ScanConfig) {
        _uiState.update { it.copy(scanConfig = config) }
        persistState(immediate = true)
    }

    fun resetConfigDefaults() {
        val defaults = ScanConfig()
        _uiState.update {
            it.copy(
                scanConfig = defaults,
                toastMessage = "Tuning reset to defaults"
            )
        }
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
    }

    fun appendLog(message: String, level: LogLevel = LogLevel.INFO) {
        val entry = TerminalLogEntry(
            id = logIdGen.incrementAndGet(),
            timestamp = synchronized(timeFmt) { timeFmt.format(Date()) },
            level = level,
            message = message
        )
        _uiState.update { state ->
            val next = (state.logs + entry).takeLast(400)
            state.copy(logs = next)
        }
    }

    fun startExtraction() {
        if (_uiState.value.isBusy) return
        val allowedProtos = _uiState.value.protocols.filter { it.selected }.map { it.id }.toSet()
        val allowedNets = _uiState.value.transports.filter { it.selected }.map { it.id }.toSet()
        if (allowedProtos.isEmpty() || allowedNets.isEmpty()) {
            notifyToast("Select at least one protocol and one transport")
            return
        }
        val maxOut = (_uiState.value.maxOutputText.toIntOrNull() ?: DefaultSources.DEFAULT_MAX_OUTPUT)
            .coerceIn(1, 20000)

        activeJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isExtracting = true,
                    phaseStatus = ScanPhaseStatus.EXTRACTING,
                    termStatusText = "INITIALIZING TARGETS",
                    overallProgress = 0.05f,
                    extractedUris = emptyList(),
                    verifiedUris = emptyList(),
                    resultMode = ResultMode.EXTRACTED,
                    showScanStats = false,
                    stats = ScanStats(),
                    stages = resetStages(),
                    resultHint = "Extracting and scoring configurations..."
                )
            }
            try {
                val summary = SubscriptionParser.extractAndScore(
                    rawInput = _uiState.value.rawInput,
                    allowedProtocols = allowedProtos,
                    allowedTransports = allowedNets,
                    remarkTag = _uiState.value.remark,
                    maxOutput = maxOut,
                    onLog = { msg, lvl -> appendLog(msg, lvl) },
                    onProgress = { pct, title ->
                        _uiState.update {
                            it.copy(overallProgress = pct, termStatusText = title)
                        }
                    }
                )
                appendLog(
                    "Engine complete. ${summary.extractedUris.size} optimized configs generated.",
                    LogLevel.OK
                )
                appendLog(
                    "Press HYBRID SCAN to keep only configs with real upload + download.",
                    LogLevel.SCAN
                )
                _uiState.update {
                    it.copy(
                        isExtracting = false,
                        phaseStatus = ScanPhaseStatus.IDLE,
                        termStatusText = "OPERATION COMPLETE",
                        overallProgress = 1f,
                        extractedUris = summary.extractedUris,
                        allNodes = summary.nodes,
                        stats = ScanStats(
                            total = summary.rawDiscoveredCount,
                            unique = summary.nodes.size,
                            remaining = summary.nodes.size
                        ),
                        resultMode = ResultMode.EXTRACTED,
                        resultHint = if (summary.extractedUris.isNotEmpty()) {
                            "Copy/export the extracted list, or run Hybrid Scan to keep only configs that pass a real upload + download test."
                        } else {
                            "No matching configs found. Try enabling more protocols/transports or pasting fresh links."
                        },
                        toastMessage = "${summary.extractedUris.size} configs extracted"
                    )
                }
                persistState(immediate = true)
            } catch (_: CancellationException) {
                appendLog("Extraction cancelled by user.", LogLevel.ERROR)
                _uiState.update {
                    it.copy(
                        isExtracting = false,
                        phaseStatus = ScanPhaseStatus.INTERRUPTED,
                        termStatusText = "CANCELLED",
                        overallProgress = 0f
                    )
                }
                persistState(immediate = true)
            } catch (e: Throwable) {
                appendLog("Extraction error: ${e.message ?: "unknown"}", LogLevel.ERROR)
                _uiState.update {
                    it.copy(
                        isExtracting = false,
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
        if (state.isBusy) return
        val inputs = if (state.extractedUris.isNotEmpty()) {
            listOf(state.extractedUris.joinToString("\n"))
        } else if (state.rawInput.isNotBlank()) {
            state.rawInput.lines().map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            notifyToast("Run START first or paste configs to scan")
            return
        }

        activeJob = viewModelScope.launch(Dispatchers.IO) {
            _uiState.update {
                it.copy(
                    isHybridRunning = true,
                    phaseStatus = ScanPhaseStatus.SCANNING,
                    termStatusText = "SCANNING",
                    overallProgress = 0f,
                    verifiedUris = emptyList(),
                    resultMode = ResultMode.EXTRACTED,
                    showScanStats = true,
                    // Seed the countdown so it never flashes 0 before the
                    // first pipeline callback arrives.
                    stats = ScanStats(
                        remaining = if (state.extractedUris.isNotEmpty()) {
                            state.extractedUris.size
                        } else {
                            state.allNodes.size
                        }
                    ),
                    stages = resetStages(),
                    resultHint = "Running 3-stage Hybrid Scan (TCP -> Xray Ping -> Real Payload)..."
                )
            }
            appendLog("━━━ HYBRID SCAN START ━━━", LogLevel.SCAN)
            val countLabel = if (state.extractedUris.isNotEmpty()) state.extractedUris.size else inputs.size
            appendLog("Sending $countLabel input(s) into the real-payload pipeline…", LogLevel.INFO)

            val pipeline = ScanPipeline(
                context = getApplication(),
                config = _uiState.value.scanConfig,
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
                        }
                        val stageLabel = when (stage) {
                            PipelineStage.TCP -> "TCP"
                            PipelineStage.LATENCY -> "PING"
                            PipelineStage.PAYLOAD -> "PAYLOAD"
                        }
                        val pct = ((stageIdx * 33.33f) + ((done.toFloat() / maxOf(total, 1)) * 33.33f)) / 100f
                        _uiState.update { cur ->
                            val nextStages = cur.stages.toMutableMap()
                            nextStages[stage] = StageProgress(stage, StageState.ACTIVE, done, total)
                            cur.copy(
                                stages = nextStages,
                                overallProgress = pct.coerceIn(0f, 1f),
                                // Short, single-line title so the three window
                                // dots and the live indicator never get pushed.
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
                        val remaining = nodes.count {
                            it.status == NodeStatus.PENDING ||
                                it.status == NodeStatus.ALIVE ||
                                it.status == NodeStatus.VERIFIED
                        }
                        _uiState.update { cur ->
                            cur.copy(
                                allNodes = nodes,
                                stats = stats.copy(remaining = remaining)
                            )
                        }
                    }
                }
            )
            activePipeline = pipeline

            try {
                val finalNodes = pipeline.run(inputs)
                val verifiedText = SubscriptionExporter.exportVerified(
                    finalNodes,
                    SubscriptionExporter.Format.RAW
                )
                val verifiedList = verifiedText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                val base64Export = SubscriptionExporter.exportVerified(
                    finalNodes,
                    SubscriptionExporter.Format.BASE64
                )
                val savedPath = runCatching { prefs.saveLocalExport(base64Export) }.getOrDefault("")

                if (verifiedList.isNotEmpty()) {
                    appendLog(
                        "Hybrid Scan finished: ${verifiedList.size} configs passed real upload + download.",
                        LogLevel.OK
                    )
                } else {
                    appendLog(
                        "Hybrid Scan finished, but no config passed the real payload check.",
                        LogLevel.ERROR
                    )
                }

                _uiState.update {
                    it.copy(
                        isHybridRunning = false,
                        phaseStatus = ScanPhaseStatus.DONE,
                        termStatusText = if (verifiedList.isNotEmpty()) "VERIFIED" else "0 VERIFIED",
                        overallProgress = 1f,
                        allNodes = finalNodes,
                        verifiedUris = verifiedList,
                        resultMode = ResultMode.VERIFIED,
                        savedLocalPath = savedPath,
                        resultHint = if (verifiedList.isNotEmpty()) {
                            "Only these ${verifiedList.size} configs passed the final real-payload check. Copy or export them now."
                        } else {
                            "No config passed the final quality check. Try START again with fresh sources, then Hybrid Scan."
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
                appendLog("Hybrid Scan cancelled by user.", LogLevel.ERROR)
                _uiState.update {
                    it.copy(
                        isHybridRunning = false,
                        phaseStatus = ScanPhaseStatus.INTERRUPTED,
                        termStatusText = "INTERRUPTED",
                        resultHint = "The scan was cancelled. Your extracted list is still available."
                    )
                }
                persistState(immediate = true)
            } catch (e: Throwable) {
                pipeline.stop()
                appendLog("Hybrid Scan failed: ${e.message ?: "unknown error"}", LogLevel.ERROR)
                _uiState.update {
                    it.copy(
                        isHybridRunning = false,
                        phaseStatus = ScanPhaseStatus.ERROR,
                        termStatusText = "SCAN ERROR",
                        resultHint = "Scan failed, so the extracted list is still available. Fix the error and run Hybrid Scan again.",
                        toastMessage = e.message ?: "Hybrid Scan failed"
                    )
                }
                persistState(immediate = true)
            } finally {
                activePipeline = null
            }
        }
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
        PipelineStage.PAYLOAD to StageProgress(PipelineStage.PAYLOAD)
    )

    override fun onCleared() {
        super.onCleared()
        persistNow()
        activePipeline?.stop()
        activeJob?.cancel()
    }
}
