package com.example.core

import android.content.Context
import android.util.Base64
import com.example.model.ProxyNode
import com.example.model.ScanConfig
import kotlinx.coroutines.delay
import libXray.LibXray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

class XrayEngine(
    private val context: Context,
    private val config: ScanConfig
) {
    private val datDir: String by lazy {
        File(context.filesDir, "xray_dat").apply { mkdirs() }.absolutePath
    }

    val excludedSignatures = mutableSetOf<String>()

    data class LibResponse(
        val success: Boolean,
        val data: String,
        val error: String
    )

    fun detectVersion(): String {
        return runCatching {
            val res = decodeResponse(LibXray.xrayVersion())
            if (res.success && res.data.isNotBlank()) res.data else res.error
        }.getOrDefault("")
    }

    fun majorVersion(): Int {
        val ver = detectVersion()
        val match = Regex("""(\d+)\.""").find(ver) ?: Regex("""Xray\s+(\d+)""").find(ver)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 26
    }

    fun isAvailable(): Boolean {
        return runCatching {
            LibXray.touch()
            true
        }.getOrDefault(false)
    }

    private fun decodeResponse(raw: String): LibResponse {
        val text = raw.trim()
        val jsonStr = if (text.startsWith("{")) {
            text
        } else {
            runCatching {
                String(Base64.decode(text, Base64.DEFAULT), Charsets.UTF_8)
            }.getOrDefault(text)
        }
        return runCatching {
            val obj = JSONObject(jsonStr)
            LibResponse(
                success = obj.optBoolean("success", false),
                data = obj.opt("data")?.toString() ?: "",
                error = obj.optString("error", "")
            )
        }.getOrElse {
            LibResponse(success = false, data = "", error = text)
        }
    }

    private fun allocateFreePorts(count: Int): List<Int> {
        val sockets = mutableListOf<ServerSocket>()
        val ports = mutableListOf<Int>()
        try {
            repeat(count) {
                val s = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
                sockets.add(s)
                ports.add(s.localPort)
            }
        } finally {
            sockets.forEach { runCatching { it.close() } }
        }
        return ports
    }

    private fun isPortOpen(port: Int): Boolean {
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("127.0.0.1", port), 250)
                true
            }
        }.getOrDefault(false)
    }

    suspend fun startBatch(nodes: List<ProxyNode>): Map<String, Int> {
        if (nodes.isEmpty()) return emptyMap()
        stop()

        val allowLegacyInsecure = config.tlsInsecure && majorVersion() < 26
        val pending = nodes.toMutableList()
        val maxAttempts = minOf(30, nodes.size + 1)

        for (attempt in 0 until maxAttempts) {
            val active = pending.filter { it.signature !in excludedSignatures }
            if (active.isEmpty()) return emptyMap()

            val ports = allocateFreePorts(active.size)
            val jsonCfg = XrayConfigBuilder.buildConfig(active, ports, allowLegacyInsecure)
            val reqB64 = LibXray.newXrayRunFromJSONRequest(datDir, jsonCfg)
            val resp = decodeResponse(LibXray.runXrayFromJSON(reqB64))

            if (resp.success) {
                val deadlineMs = System.currentTimeMillis() + (config.xrayStartTimeoutSec * 1000).toLong()
                while (System.currentTimeMillis() < deadlineMs) {
                    if (ports.all { isPortOpen(it) }) {
                        return active.zip(ports).associate { (n, p) -> n.signature to p }
                    }
                    delay(120)
                }
                val openMap = mutableMapOf<String, Int>()
                for ((n, p) in active.zip(ports)) {
                    if (isPortOpen(p)) openMap[n.signature] = p
                }
                if (openMap.isNotEmpty()) return openMap
                stop()
            } else {
                val errText = resp.error
                val badSigs = Regex("""out-([0-9a-f]{8,})""").findAll(errText)
                    .map { it.groupValues[1] }
                    .toSet()
                if (badSigs.isNotEmpty()) {
                    val before = excludedSignatures.size
                    excludedSignatures.addAll(badSigs)
                    if (excludedSignatures.size > before) continue
                }
                // If Xray failed without identifying a single outbound tag and batch > 1,
                // split batch or return empty so the caller can isolate bad configs.
                if (active.size == 1) {
                    excludedSignatures.add(active.first().signature)
                    return emptyMap()
                }
                // Bisect to isolate faulty configs
                val mid = active.size / 2
                val left = active.subList(0, mid)
                val right = active.subList(mid, active.size)
                // Return empty here; caller handles fallback or sub-batching if needed
                throw IllegalStateException(errText.ifBlank { "Xray rejected batch of ${active.size} configs" })
            }
        }
        return emptyMap()
    }

    fun stop() {
        runCatching {
            if (LibXray.getXrayState()) {
                LibXray.stopXray()
            } else {
                LibXray.stopXray()
            }
        }
    }
}
