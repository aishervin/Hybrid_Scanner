package com.example.model

import kotlinx.serialization.Serializable

@Serializable
data class ScanConfig(
    val maxConcurrency: Int = 120,
    val tcpTimeoutSec: Double = 1.5,
    val httpTimeoutSec: Double = 5.0,
    val latencyLimitMs: Double = 5000.0,
    val jitterLimitMs: Double = 220.0,
    val latencySamples: Int = 1,
    val downloadBytes: Int = 32768,
    val uploadBytes: Int = 16384,
    val minDownloadBytes: Int = 16384,
    val minUploadBytes: Int = 8192,
    val minThroughputKbps: Double = 2.0,
    val testUrls: List<String> = listOf(
        "http://www.cloudflare.com/robots.txt",
        "http://www.google.com/robots.txt"
    ),
    val downloadUrl: String = "http://speed.cloudflare.com/__down",
    val uploadUrl: String = "http://speed.cloudflare.com/__up",
    val tlsInsecure: Boolean = true,
    // Lower default: a rejected Xray batch must never block the pipeline.
    val xrayStartTimeoutSec: Double = 5.0
)

enum class ScanPhaseStatus(val label: String) {
    IDLE("IDLE"),
    EXTRACTING("EXTRACTING"),
    SCANNING("SCANNING"),
    DONE("VERIFIED"),
    ERROR("ERROR"),
    INTERRUPTED("INTERRUPTED")
}

enum class PipelineStage {
    TCP,
    LATENCY,
    PAYLOAD
}

enum class StageState {
    IDLE,
    ACTIVE,
    DONE
}

data class StageProgress(
    val stage: PipelineStage,
    val state: StageState = StageState.IDLE,
    val done: Int = 0,
    val total: Int = 0
) {
    val percent: Float
        get() = when (state) {
            StageState.DONE -> 1f
            StageState.IDLE -> 0f
            StageState.ACTIVE -> if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
        }
}

@Serializable
data class ScanStats(
    val total: Int = 0,
    val unique: Int = 0,
    val duplicates: Int = 0,
    val tcpAlive: Int = 0,
    val lowLatency: Int = 0,
    val verified: Int = 0,
    // Live counter: nodes that can still become VERIFIED. It starts at the
    // initial extraction count and counts down as configs fail each stage.
    val remaining: Int = 0
)

enum class LogLevel(val badge: String) {
    INFO("INFO"),
    SCAN("SCAN"),
    OK("SUCCESS"),
    ERROR("ERROR")
}

data class TerminalLogEntry(
    val id: Long,
    val timestamp: String,
    val level: LogLevel,
    val message: String
)

enum class ResultMode {
    EXTRACTED,
    VERIFIED
}

data class ProtocolOption(
    val id: String,
    val label: String,
    val selected: Boolean
)

data class TransportOption(
    val id: String,
    val label: String,
    val selected: Boolean
)
