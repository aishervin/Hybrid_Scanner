package com.example.data

import com.example.core.DefaultSources
import com.example.model.ScanConfig
import com.example.model.ScanStats
import kotlinx.serialization.Serializable

/**
 * Everything that must survive an app restart / process death.
 *
 * Kept as a single JSON blob so a single commit() writes a consistent snapshot.
 */
@Serializable
data class PersistedSession(
    val rawInput: String = "",
    val remark: String = DefaultSources.DEFAULT_REMARK,
    val maxOutput: Int = DefaultSources.DEFAULT_MAX_OUTPUT,
    val selectedProtocols: List<String> = listOf("vless"),
    val selectedTransports: List<String> = listOf("ws", "grpc", "tcp", "tls"),
    val scanConfig: ScanConfig = ScanConfig(),
    val extractedUris: List<String> = emptyList(),
    val verifiedUris: List<String> = emptyList(),
    val resultMode: String = "EXTRACTED",
    val stats: ScanStats = ScanStats(),
    val phaseStatus: String = "IDLE",
    val termStatusText: String = "AWAITING COMMAND",
    val overallProgress: Float = 0f,
    val resultHint: String = "",
    val savedLocalPath: String = ""
)
