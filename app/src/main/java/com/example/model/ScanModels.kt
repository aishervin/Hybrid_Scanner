package com.example.model

import kotlinx.serialization.Serializable

@Serializable
enum class NodeVerdict(val label: String) {
    PENDING("pending"),
    OPERATIONAL("operational"),
    UNSTABLE("unstable"),
    CHOKED("choked"),
    DEAD("dead")
}

@Serializable
enum class FailureStage(val label: String) {
    NONE("none"),
    CONFIG_PARSE("config parse"),
    TCP_HANDSHAKE("tcp handshake"),
    XRAY_CORE_INIT("xray core init"),
    PROXY_PING("proxy ping"),
    PAYLOAD_DOWNLOAD("payload download"),
    PAYLOAD_UPLOAD("payload upload"),
    BROWSER_CHECK("browser check"),
    CANCELLED("cancelled")
}

@Serializable
data class ScanConfig(
    val maxConcurrency: Int = 160,
    val tcpTimeoutSec: Double = 1.2,
    val httpTimeoutSec: Double = 4.0,
    val latencyLimitMs: Double = 5000.0,
    val jitterLimitMs: Double = 350.0,
    val latencySamples: Int = 2,
    val downloadBytes: Int = 32768,
    val uploadBytes: Int = 16384,
    val minDownloadBytes: Int = 16384,
    val minUploadBytes: Int = 8192,
    val minThroughputKbps: Double = 2.0,
    val testUrls: List<String> = listOf(
        "https://cp.cloudflare.com/generate_204",
        "https://www.gstatic.com/generate_204",
        "http://www.cloudflare.com/robots.txt"
    ),
    val downloadUrl: String = "https://speed.cloudflare.com/__down",
    val uploadUrl: String = "https://speed.cloudflare.com/__up",
    val tlsInsecure: Boolean = true,
    val xrayStartTimeoutSec: Double = 5.0,
    val payloadStallTimeoutMs: Int = 2200,
    val browserCheckEnabled: Boolean = true,
    val autoCalibrate: Boolean = true,
    val dataSaver: Boolean = false
) {
    companion object {
        fun hybridPreset(): ScanConfig = ScanConfig(
            maxConcurrency = 160,
            tcpTimeoutSec = 1.2,
            httpTimeoutSec = 4.0,
            latencyLimitMs = 5000.0,
            jitterLimitMs = 350.0,
            latencySamples = 2,
            downloadBytes = 32768,
            uploadBytes = 16384,
            minDownloadBytes = 16384,
            minUploadBytes = 8192,
            minThroughputKbps = 2.0,
            xrayStartTimeoutSec = 5.0
        )

        fun strictPreset(): ScanConfig = ScanConfig(
            maxConcurrency = 100,
            tcpTimeoutSec = 2.0,
            httpTimeoutSec = 6.0,
            latencyLimitMs = 600.0,
            jitterLimitMs = 150.0,
            latencySamples = 3,
            downloadBytes = 65536,
            uploadBytes = 32768,
            minDownloadBytes = 32768,
            minUploadBytes = 16384,
            minThroughputKbps = 15.0,
            xrayStartTimeoutSec = 5.0
        )
    }

    fun detectPreset(): ScanPreset {
        val h = hybridPreset()
        val s = strictPreset()
        return when {
            matchesCore(h) -> ScanPreset.HYBRID
            matchesCore(s) -> ScanPreset.STRICT
            else -> ScanPreset.CUSTOM
        }
    }

    private fun matchesCore(other: ScanConfig): Boolean =
        maxConcurrency == other.maxConcurrency &&
            tcpTimeoutSec == other.tcpTimeoutSec &&
            httpTimeoutSec == other.httpTimeoutSec &&
            latencyLimitMs == other.latencyLimitMs &&
            jitterLimitMs == other.jitterLimitMs &&
            latencySamples == other.latencySamples &&
            downloadBytes == other.downloadBytes &&
            uploadBytes == other.uploadBytes &&
            minDownloadBytes == other.minDownloadBytes &&
            minUploadBytes == other.minUploadBytes &&
            minThroughputKbps == other.minThroughputKbps
}

enum class ScanPreset(val title: String, val subtitle: String) {
    HYBRID("HYBRID", "Fast · Ping ≤ 5000ms · 32KB DL / 16KB UL"),
    STRICT("STRICT", "Quality · Ping ≤ 600ms · 3 samples · 64KB DL"),
    CUSTOM("CUSTOM", "Manual tuning active")
}

@Serializable
enum class ScanPhaseStatus(val label: String) {
    IDLE("IDLE"),
    EXTRACTING("EXTRACTING"),
    SCANNING("SCANNING"),
    DONE("VERIFIED"),
    ERROR("ERROR"),
    INTERRUPTED("INTERRUPTED")
}

@Serializable
enum class PipelineStage {
    TCP,
    LATENCY,
    PAYLOAD,
    BROWSER
}

@Serializable
enum class StageState {
    IDLE,
    ACTIVE,
    DONE
}

@Serializable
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
    val browserVerified: Int = 0,
    val unstable: Int = 0,
    val choked: Int = 0,
    val dead: Int = 0,
    val remaining: Int = 0
)

@Serializable
enum class LogLevel(val badge: String) {
    INFO("INFO"),
    SCAN("SCAN"),
    OK("SUCCESS"),
    ERROR("ERROR")
}

@Serializable
data class TerminalLogEntry(
    val id: Long,
    val timestamp: String,
    val level: LogLevel,
    val message: String
)

@Serializable
enum class ResultMode {
    EXTRACTED,
    VERIFIED
}

@Serializable
enum class NodeSortMode(val label: String, val description: String) {
    BEST("BEST RANK", "Verified first (speed + low ping), then Ping OK by lowest latency"),
    PING("LOWEST PING", "Verified & Ping OK ordered by fastest Xray HTTP / TCP ping"),
    SPEED("TOP SPEED", "Highest real download & upload throughput first"),
    JITTER("STABILITY", "Lowest ping jitter & steadier connections first")
}

@Serializable
enum class NodeStatusFilter(val label: String) {
    LIVE("LIVE"),
    VERIFIED("VERIFIED"),
    ALL("ALL"),
    FAILED("FAILED")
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
