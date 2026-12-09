package com.example.model

import kotlinx.serialization.Serializable

@Serializable
enum class NetworkHealth(val label: String) {
    CLEAN("CLEAN"),
    RESTRICTED("RESTRICTED"),
    HIGH_LATENCY("HIGH LATENCY"),
    VPN_ACTIVE("VPN ACTIVE"),
    UNKNOWN("UNKNOWN")
}

/**
 * Snapshot of the user's real connection before a scan starts. It is persisted
 * with the session so the UI and diagnostics report can explain which policy
 * was applied even after an app restart.
 */
@Serializable
data class PreflightReport(
    val timestampMs: Long = 0L,
    val transport: String = "UNKNOWN",
    val operatorName: String = "",
    val metered: Boolean = false,
    val ipv4: Boolean = false,
    val ipv6: Boolean = false,
    val vpnActive: Boolean = false,
    val publicIp: String = "",
    val colo: String = "",
    val loc: String = "",
    val dnsMs: Long? = null,
    val dnsPoisoned: Boolean = false,
    val baselineRttMs: Long? = null,
    val tlsBlocked: Boolean = false,
    val health: NetworkHealth = NetworkHealth.UNKNOWN,
    val notes: String = ""
) {
    val linkLabel: String
        get() {
            val link = when (transport) {
                "WIFI" -> "Wi-Fi"
                "CELLULAR" -> "Cellular"
                "ETHERNET" -> "Ethernet"
                else -> transport.lowercase().replaceFirstChar { it.uppercase() }
            }
            return link + if (metered) " · Metered" else " · Unmetered"
        }

    val operatorLabel: String
        get() = when {
            operatorName.isNotBlank() -> operatorName
            transport == "WIFI" -> "Wi-Fi"
            else -> "Unknown operator"
        }

    val stackLabel: String
        get() = listOfNotNull(
            "IPv4".takeIf { ipv4 },
            "IPv6".takeIf { ipv6 }
        ).joinToString("/").ifBlank { "IP —" }

    val displayPublicIp: String
        get() = maskIp(publicIp)

    val edgeLabel: String
        get() = buildString {
            if (colo.isNotBlank()) append("CF Edge: ").append(colo)
            if (displayPublicIp.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append(displayPublicIp)
            }
        }
}

@Serializable
data class EffectiveScanProfile(
    val mode: String = "BALANCED",
    val tcpConcurrency: Int = 160,
    val latencyConcurrency: Int = 32,
    val payloadConcurrency: Int = 16,
    val xrayBatchSize: Int = 64,
    val tcpTimeoutMs: Int = 2500,
    val proxyTimeoutMs: Int = 4000,
    val payloadTimeoutMs: Int = 7000,
    val downloadBytes: Int = 32768,
    val uploadBytes: Int = 16384,
    val latencySamples: Int = 2,
    val minDownloadBytes: Int = 16384,
    val minUploadBytes: Int = 8192
) {
    val summary: String
        get() = "Workers ${payloadConcurrency}/${latencyConcurrency} · " +
            "DL ${downloadBytes / 1024}KB / UL ${uploadBytes / 1024}KB · " +
            "${tcpTimeoutMs}ms TCP"

    companion object {
        fun fromConfig(config: ScanConfig): EffectiveScanProfile = EffectiveScanProfile(
            mode = "MANUAL",
            tcpConcurrency = config.maxConcurrency.coerceIn(10, 256),
            latencyConcurrency = config.maxConcurrency.coerceIn(4, 64),
            payloadConcurrency = config.maxConcurrency.coerceIn(4, 32),
            xrayBatchSize = 64,
            tcpTimeoutMs = (config.tcpTimeoutSec * 1000).toInt().coerceIn(400, 20000),
            proxyTimeoutMs = (config.httpTimeoutSec * 1000).toInt().coerceIn(1500, 20000),
            payloadTimeoutMs = ((config.httpTimeoutSec + 2.0) * 1000).toInt().coerceIn(3000, 20000),
            downloadBytes = config.downloadBytes.coerceIn(4096, 1048576),
            uploadBytes = config.uploadBytes.coerceIn(1024, 1048576),
            latencySamples = config.latencySamples.coerceIn(1, 5),
            minDownloadBytes = config.minDownloadBytes.coerceIn(
                1024,
                maxOf(1024, config.downloadBytes)
            ),
            minUploadBytes = config.minUploadBytes.coerceIn(
                512,
                maxOf(512, config.uploadBytes)
            )
        )
    }
}

fun maskIp(ip: String): String {
    if (ip.isBlank()) return ""
    if (ip.startsWith("::ffff:", ignoreCase = true) && '.' in ip) {
        return maskIp(ip.substringAfterLast(':'))
    }
    if (':' in ip) {
        val parts = ip.split(':').filter { it.isNotEmpty() }
        return if (parts.size >= 2) "${parts[0]}:${parts[1]}:••••" else "••••"
    }
    val parts = ip.split('.')
    return if (parts.size == 4) "${parts[0]}.${parts[1]}.••.••" else "••••"
}
