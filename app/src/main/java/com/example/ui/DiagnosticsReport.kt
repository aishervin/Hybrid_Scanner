package com.example.ui

import android.os.Build
import com.example.BuildConfig
import com.example.model.ProxyNode
import com.example.model.maskIp
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds a shareable diagnostics payload for bug reports. Credentials are
 * redacted by default; users must explicitly opt in to include them.
 */
object DiagnosticsReport {

    fun buildJson(state: ScannerUiState, maskSecrets: Boolean = true): String {
        val failures = state.allNodes.groupingBy { it.failureStage.name }.eachCount()
        val root = buildJsonObject {
            put("schema", "hybrid-scanner/diagnostics-v1")
            put("generatedAt", timestamp())
            put("app", buildJsonObject {
                put("versionName", BuildConfig.VERSION_NAME)
                put("versionCode", BuildConfig.VERSION_CODE)
            })
            put("device", buildJsonObject {
                put("manufacturer", Build.MANUFACTURER)
                put("model", Build.MODEL)
                put("android", Build.VERSION.RELEASE)
                put("sdk", Build.VERSION.SDK_INT)
                put("abis", Build.SUPPORTED_ABIS.joinToString(","))
            })
            put("phase", state.phaseStatus.name)
            put("scanConfig", buildJsonObject {
                put("autoCalibrate", state.scanConfig.autoCalibrate)
                put("dataSaver", state.scanConfig.dataSaver)
                put("browserCheck", state.scanConfig.browserCheckEnabled)
                put("latencySamples", state.scanConfig.latencySamples)
                put("latencyLimitMs", state.scanConfig.latencyLimitMs)
                put("jitterLimitMs", state.scanConfig.jitterLimitMs)
                put("maxConcurrency", state.scanConfig.maxConcurrency)
                put("downloadBytes", state.scanConfig.downloadBytes)
                put("uploadBytes", state.scanConfig.uploadBytes)
                put("minThroughputKbps", state.scanConfig.minThroughputKbps)
            })

            val preflight = state.preflight
            if (preflight == null) {
                put("preflight", JsonNull)
            } else {
                put("preflight", buildJsonObject {
                    put("transport", preflight.transport)
                    put("operator", preflight.operatorName)
                    put("metered", preflight.metered)
                    put("vpnActive", preflight.vpnActive)
                    put("ipv4", preflight.ipv4)
                    put("ipv6", preflight.ipv6)
                    put("health", preflight.health.name)
                    put("publicIp", if (maskSecrets) maskIp(preflight.publicIp) else preflight.publicIp)
                    put("colo", preflight.colo)
                    put("dnsMs", preflight.dnsMs)
                    put("dnsPoisoned", preflight.dnsPoisoned)
                    put("baselineRttMs", preflight.baselineRttMs)
                    put("tlsBlocked", preflight.tlsBlocked)
                    put("notes", preflight.notes)
                })
            }

            val profile = state.effectiveProfile
            if (profile == null) {
                put("effectiveProfile", JsonNull)
            } else {
                put("effectiveProfile", buildJsonObject {
                    put("mode", profile.mode)
                    put("tcpConcurrency", profile.tcpConcurrency)
                    put("latencyConcurrency", profile.latencyConcurrency)
                    put("payloadConcurrency", profile.payloadConcurrency)
                    put("xrayBatchSize", profile.xrayBatchSize)
                    put("tcpTimeoutMs", profile.tcpTimeoutMs)
                    put("proxyTimeoutMs", profile.proxyTimeoutMs)
                    put("payloadTimeoutMs", profile.payloadTimeoutMs)
                    put("downloadBytes", profile.downloadBytes)
                    put("uploadBytes", profile.uploadBytes)
                    put("latencySamples", profile.latencySamples)
                })
            }

            put("stats", buildJsonObject {
                put("total", state.stats.total)
                put("unique", state.stats.unique)
                put("duplicates", state.stats.duplicates)
                put("tcpAlive", state.stats.tcpAlive)
                put("lowLatency", state.stats.lowLatency)
                put("payloadVerified", state.stats.verified)
                put("browserVerified", state.stats.browserVerified)
                put("unstable", state.stats.unstable)
                put("choked", state.stats.choked)
                put("dead", state.stats.dead)
                put("remaining", state.stats.remaining)
            })

            put("failures", buildJsonObject {
                failures.forEach { (stage, count) -> put(stage, count) }
            })

            val reportNodes = state.allNodes.take(2000)
            put("nodesTruncated", state.allNodes.size > reportNodes.size)
            put("nodes", buildJsonArray {
                reportNodes.forEachIndexed { index, node ->
                    add(nodeJson(index, node, maskSecrets))
                }
            })
        }
        return Json {
            prettyPrint = true
            encodeDefaults = true
        }.encodeToString(root)
    }

    fun buildText(state: ScannerUiState, maskSecrets: Boolean = true): String {
        val preflight = state.preflight
        val profile = state.effectiveProfile
        return buildString {
            appendLine("HYBRID SCANNER DIAGNOSTICS")
            appendLine("Generated : ${timestamp()}")
            appendLine("Device    : ${Build.MANUFACTURER} ${Build.MODEL} / Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("App       : ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Phase     : ${state.phaseStatus.name}")
            appendLine()
            appendLine("PRE-FLIGHT")
            if (preflight == null) {
                appendLine("  not available")
            } else {
                appendLine("  link      : ${preflight.linkLabel} · ${preflight.operatorLabel}")
                appendLine("  health    : ${preflight.health.label}")
                appendLine("  stack     : ${preflight.stackLabel} · VPN=${preflight.vpnActive}")
                appendLine("  egress    : ${if (maskSecrets) maskIp(preflight.publicIp) else preflight.publicIp} · edge=${preflight.colo.ifBlank { "?" }}")
                appendLine("  dns       : ${preflight.dnsMs ?: "?"}ms · poisoned=${preflight.dnsPoisoned}")
                appendLine("  baseline  : ${preflight.baselineRttMs ?: "?"}ms · tlsBlocked=${preflight.tlsBlocked}")
                if (preflight.notes.isNotBlank()) appendLine("  notes     : ${preflight.notes}")
            }
            appendLine()
            appendLine("EFFECTIVE PROFILE")
            if (profile == null) {
                appendLine("  not calibrated")
            } else {
                appendLine("  ${profile.mode} · ${profile.summary}")
                appendLine("  timeout   : TCP ${profile.tcpTimeoutMs}ms / proxy ${profile.proxyTimeoutMs}ms / payload ${profile.payloadTimeoutMs}ms")
                appendLine("  workers   : tcp ${profile.tcpConcurrency} / ping ${profile.latencyConcurrency} / payload ${profile.payloadConcurrency} / batch ${profile.xrayBatchSize}")
            }
            appendLine()
            appendLine("FUNNEL")
            appendLine("  total=${state.stats.total} unique=${state.stats.unique} tcp=${state.stats.tcpAlive} lowLatency=${state.stats.lowLatency}")
            appendLine("  payload=${state.stats.verified} browser=${state.stats.browserVerified} unstable=${state.stats.unstable} choked=${state.stats.choked} dead=${state.stats.dead}")
            appendLine()
            val failures = state.allNodes.groupingBy { it.failureStage.name }.eachCount()
                .entries.sortedByDescending { it.value }
            if (failures.isNotEmpty()) {
                appendLine("FAILURE STAGES")
                failures.forEach { (stage, count) -> appendLine("  $stage=$count") }
                appendLine()
            }
            appendLine("TOP NODES (by operational score)")
            state.allNodes
                .sortedByDescending { it.operationalScore }
                .take(20)
                .forEachIndexed { index, node ->
                    appendLine(
                        "  #${index + 1} ${node.protocol}/${node.displayTransport} " +
                            "${node.status.name}/${node.effectiveVerdict.name} " +
                            "score=${node.operationalScore} " +
                            "ping=${node.latencyMs?.toInt() ?: "?"}ms " +
                            "down=${node.downloadKbps?.toInt() ?: "?"}KB/s " +
                            "up=${node.uploadKbps?.toInt() ?: "?"}KB/s " +
                            "fail=${node.failureStage.name}"
                    )
                    if (node.note.isNotBlank()) appendLine("     note: ${node.note}")
                }
            if (maskSecrets) appendLine("\nCredentials: REDACTED (enable the mask toggle off to include).")
        }
    }

    private fun nodeJson(index: Int, node: ProxyNode, maskSecrets: Boolean) = buildJsonObject {
        put("id", index)
        put("name", node.name)
        put("protocol", node.protocol)
        put("transport", node.displayTransport)
        put("security", node.security)
        put("address", node.address)
        put("port", node.port)
        put("status", node.status.name)
        put("verdict", node.effectiveVerdict.name)
        put("failureStage", node.failureStage.name)
        put("tcpOk", node.tcpOk)
        put("tcpMs", node.tcpMs)
        put("latencyMs", node.latencyMs)
        put("jitterMs", node.jitterMs)
        put("downloadKbps", node.downloadKbps)
        put("uploadKbps", node.uploadKbps)
        put("downloadBytes", node.downloadBytes)
        put("uploadBytes", node.uploadBytes)
        put("probeSuccess", node.probeSuccessCount)
        put("probeTotal", node.probeTotalCount)
        put("browserCheckPassed", node.browserCheckPassed)
        put("operationalScore", node.operationalScore)
        put("totalElapsedMs", node.totalElapsedMs)
        put("note", node.note)
        if (maskSecrets) {
            put("credentials", "REDACTED")
        } else {
            put("uuid", node.uuid)
            put("password", node.password)
        }
    }

    private fun timestamp(): String = SimpleDateFormat(
        "yyyy-MM-dd'T'HH:mm:ssZ",
        Locale.US
    ).format(Date())
}
