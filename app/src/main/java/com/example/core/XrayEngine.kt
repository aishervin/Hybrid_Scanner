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

    // The JNI layer is not thread safe. startBatch, stop() and version probes
    // must never touch it at the same time (cancel + pipeline used to do that
    // and could take the whole process down).
    private val nativeLock = Any()

    val excludedSignatures = mutableSetOf<String>()

    data class LibResponse(
        val success: Boolean,
        val data: String,
        val error: String
    )

    /** Runs a JNI call under one lock; a native failure becomes a normal result. */
    private fun <T> native(default: T, block: () -> T): T =
        synchronized(nativeLock) {
            runCatching(block).getOrDefault(default)
        }

    private val detectedVersion: String by lazy {
        val res = decodeResponse(native("") { LibXray.xrayVersion() })
        if (res.success && res.data.isNotBlank()) res.data else res.error
    }

    fun detectVersion(): String = detectedVersion

    fun majorVersion(): Int {
        val ver = detectedVersion
        val match = Regex("""(\d+)\.""").find(ver) ?: Regex("""Xray\s+(\d+)""").find(ver)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 26
    }

    fun isAvailable(): Boolean =
        native(false) {
            LibXray.touch()
            true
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
                socket.connect(InetSocketAddress("127.0.0.1", port), 200)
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
            if (ports.size != active.size) return emptyMap()

            val jsonCfg = XrayConfigBuilder.buildConfig(active, ports, allowLegacyInsecure)
            val reqB64 = native("") { LibXray.newXrayRunFromJSONRequest(datDir, jsonCfg) }
            val resp = decodeResponse(native("") { LibXray.runXrayFromJSON(reqB64) })

            if (resp.success) {
                // Cap the wait even for configs persisted with the old 8s
                // default: a batch that is not up in ~6s is not usable.
                val deadlineMs = System.currentTimeMillis() +
                    (config.xrayStartTimeoutSec.coerceIn(1.0, 6.0) * 1000).toLong()
                while (System.currentTimeMillis() < deadlineMs) {
                    if (ports.all { isPortOpen(it) }) {
                        return active.zip(ports).associate { (n, p) -> n.signature to p }
                    }
                    delay(50)
                }
                val openMap = mutableMapOf<String, Int>()
                for ((n, p) in active.zip(ports)) {
                    if (isPortOpen(p)) openMap[n.signature] = p
                }
                if (openMap.isNotEmpty()) return openMap
                stop()
            } else {
                val badSigs = Regex("""out-([0-9a-f]{8,})""").findAll(resp.error)
                    .map { it.groupValues[1] }
                    .toSet()
                if (badSigs.isNotEmpty()) {
                    val before = excludedSignatures.size
                    excludedSignatures.addAll(badSigs)
                    if (excludedSignatures.size > before) continue
                }
                if (active.size == 1) {
                    excludedSignatures.add(active.first().signature)
                    return emptyMap()
                }
                // Let the caller isolate the offending config(s) one by one.
                throw IllegalStateException(
                    resp.error.ifBlank { "Xray rejected batch of ${active.size} configs" }
                )
            }
        }
        return emptyMap()
    }

    fun stop() {
        native(Unit) { LibXray.stopXray() }
    }
}
