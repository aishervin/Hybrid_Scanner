package com.example.data

import com.example.core.DefaultSources
import com.example.model.EffectiveScanProfile
import com.example.model.NodeSortMode
import com.example.model.NodeStatusFilter
import com.example.model.PipelineStage
import com.example.model.PreflightReport
import com.example.model.ProxyNode
import com.example.model.ScanConfig
import com.example.model.ScanStats
import com.example.model.StageProgress
import com.example.model.TerminalLogEntry
import kotlinx.serialization.Serializable

/**
 * Full session state persisted atomically so restarting or killing the app
 * restores every scanned node, metric, log entry, setting, and result.
 */
@Serializable
data class PersistedSession(
    val rawInput: String = "",
    val remark: String = DefaultSources.DEFAULT_REMARK,
    val maxOutput: Int = DefaultSources.DEFAULT_MAX_OUTPUT,
    val selectedProtocols: List<String> = listOf("vless"),
    val selectedTransports: List<String> = listOf("ws", "grpc", "tcp", "tls"),
    val autoRunHybrid: Boolean = true,
    val exportBase64: Boolean = false,
    val scanConfig: ScanConfig = ScanConfig(),
    val preflight: PreflightReport? = null,
    val effectiveProfile: EffectiveScanProfile? = null,
    val extractedUris: List<String> = emptyList(),
    val verifiedUris: List<String> = emptyList(),
    val allNodes: List<ProxyNode> = emptyList(),
    val logs: List<TerminalLogEntry> = emptyList(),
    val stages: Map<PipelineStage, StageProgress> = emptyMap(),
    val showScanStats: Boolean = false,
    val resultMode: String = "EXTRACTED",
    val nodeSortMode: String = NodeSortMode.BEST.name,
    val nodeStatusFilter: String = NodeStatusFilter.LIVE.name,
    val stats: ScanStats = ScanStats(),
    val phaseStatus: String = "IDLE",
    val termStatusText: String = "AWAITING COMMAND",
    val overallProgress: Float = 0f,
    val resultHint: String = "",
    val savedLocalPath: String = ""
)
