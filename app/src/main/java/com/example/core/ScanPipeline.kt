package com.example.core

import android.content.Context
import com.example.model.LogLevel
import com.example.model.NodeStatus
import com.example.model.PipelineStage
import com.example.model.ProxyNode
import com.example.model.ScanConfig
import com.example.model.ScanStats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ScanPipeline(
    private val context: Context,
    private val config: ScanConfig,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onLog(message: String, level: LogLevel)
        fun onStageStart(stage: PipelineStage, total: Int)
        fun onStageProgress(stage: PipelineStage, done: Int, total: Int)
        fun onStageDone(stage: PipelineStage, passed: Int, total: Int)
        fun onNodesUpdated(nodes: List<ProxyNode>, stats: ScanStats)
    }

    private val engine = XrayEngine(context, config)
    private val baseHttpClient = OkHttpClient.Builder()
        .connectTimeout((config.httpTimeoutSec * 1000).toLong(), TimeUnit.MILLISECONDS)
        .readTimeout((config.httpTimeoutSec * 1000).toLong(), TimeUnit.MILLISECONDS)
        .writeTimeout((config.httpTimeoutSec * 1000).toLong(), TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .build()

    fun stop() {
        engine.stop()
    }

    suspend fun run(inputs: List<String>): List<ProxyNode> = coroutineScope {
        callbacks.onLog("Ingesting ${inputs.size} subscription input(s)...", LogLevel.INFO)
        val rawNodes = SubscriptionParser.ingestInputs(inputs, config.httpTimeoutSec)
        if (rawNodes.isEmpty()) {
            throw IllegalStateException("No valid nodes found in the provided input(s)")
        }

        val deduped = NodeDeduplicator.dedupe(rawNodes)
        val nodeMap = LinkedHashMap<String, ProxyNode>()
        for (n in deduped.unique) {
            nodeMap[n.signature] = n.copy(status = NodeStatus.PENDING)
        }
        var stats = ScanStats(
            total = rawNodes.size,
            unique = nodeMap.size,
            duplicates = deduped.duplicatesRemoved
        )
        callbacks.onNodesUpdated(nodeMap.values.toList(), stats)
        callbacks.onLog(
            "Parsed ${rawNodes.size} nodes → ${nodeMap.size} unique (${deduped.duplicatesRemoved} duplicates removed)",
            LogLevel.OK
        )

        currentCoroutineContext().ensureActive()

        // ------------------------------------------------------------------
        // Stage 1: TCP Handshake Filter
        // ------------------------------------------------------------------
        val uniqueList = nodeMap.values.toList()
        callbacks.onStageStart(PipelineStage.TCP, uniqueList.size)
        callbacks.onLog("Stage 1/3: TCP handshake on ${uniqueList.size} unique nodes", LogLevel.SCAN)

        val tcpSem = Semaphore(config.maxConcurrency.coerceIn(1, 256))
        val tcpDone = AtomicInteger(0)
        val tcpTimeoutMs = (config.tcpTimeoutSec * 1000).toInt().coerceIn(500, 20000)

        val tcpResults = uniqueList.map { node ->
            async(Dispatchers.IO) {
                tcpSem.withPermit {
                    currentCoroutineContext().ensureActive()
                    val updated = probeTcp(node, tcpTimeoutMs)
                    val done = tcpDone.incrementAndGet()
                    callbacks.onStageProgress(PipelineStage.TCP, done, uniqueList.size)
                    updated
                }
            }
        }.awaitAll()

        for (n in tcpResults) nodeMap[n.signature] = n
        val tcpAlive = tcpResults.filter { it.tcpOk }
        stats = stats.copy(tcpAlive = tcpAlive.size)
        callbacks.onNodesUpdated(nodeMap.values.toList(), stats)
        callbacks.onStageDone(PipelineStage.TCP, tcpAlive.size, uniqueList.size)
        callbacks.onLog(
            "Stage 1 complete: ${tcpAlive.size}/${uniqueList.size} ports reachable",
            if (tcpAlive.isNotEmpty()) LogLevel.OK else LogLevel.INFO
        )

        if (tcpAlive.isEmpty()) {
            return@coroutineScope nodeMap.values.toList()
        }
        currentCoroutineContext().ensureActive()

        // ------------------------------------------------------------------
        // Stage 2: Real Xray Handshake + Latency & Jitter Filter
        // ------------------------------------------------------------------
        val xrayReady = engine.isAvailable()
        if (!xrayReady) {
            throw IllegalStateException("Xray-core native engine could not be initialized")
        }
        val ver = engine.detectVersion()
        callbacks.onLog("Xray-core initialized${if (ver.isNotBlank()) " ($ver)" else ""}", LogLevel.OK)

        val supportedTcpAlive = tcpAlive.filter { it.protocol in ProxyNode.XRAY_SUPPORTED_PROTOCOLS }
        val unsupported = tcpAlive.filter { it.protocol !in ProxyNode.XRAY_SUPPORTED_PROTOCOLS }
        for (u in unsupported) {
            nodeMap[u.signature] = u.copy(
                status = NodeStatus.UNVERIFIED,
                note = "${u.protocol} unsupported by Xray-core"
            )
        }
        if (unsupported.isNotEmpty()) {
            callbacks.onLog("${unsupported.size} non-Xray protocol node(s) skipped (e.g. hysteria)", LogLevel.INFO)
        }

        callbacks.onStageStart(PipelineStage.LATENCY, supportedTcpAlive.size)
        callbacks.onLog("Stage 2/3: real proxy handshake + latency on ${supportedTcpAlive.size} nodes", LogLevel.SCAN)

        val latencyDone = AtomicInteger(0)
        val fastNodes = mutableListOf<ProxyNode>()
        val batchSize = 36

        for (batch in supportedTcpAlive.chunked(batchSize)) {
            currentCoroutineContext().ensureActive()
            val proxyPorts = startBatchSafely(batch, nodeMap)
            val latSem = Semaphore(minOf(config.maxConcurrency, 48).coerceAtLeast(1))

            val batchOut = batch.map { node ->
                async(Dispatchers.IO) {
                    latSem.withPermit {
                        currentCoroutineContext().ensureActive()
                        val port = proxyPorts[node.signature]
                        val updated = if (port == null) {
                            node.copy(
                                status = NodeStatus.BRAINDEAD,
                                note = "invalid config — rejected by Xray"
                            )
                        } else {
                            measureLatency(node, port)
                        }
                        val done = latencyDone.incrementAndGet()
                        callbacks.onStageProgress(PipelineStage.LATENCY, done, supportedTcpAlive.size)
                        updated
                    }
                }
            }.awaitAll()

            engine.stop()
            for (n in batchOut) {
                nodeMap[n.signature] = n
                if (n.status == NodeStatus.ALIVE) fastNodes.add(n)
            }
            stats = stats.copy(lowLatency = fastNodes.size)
            callbacks.onNodesUpdated(nodeMap.values.toList(), stats)
        }

        callbacks.onStageDone(PipelineStage.LATENCY, fastNodes.size, supportedTcpAlive.size)
        callbacks.onLog(
            "Stage 2 complete: ${fastNodes.size}/${supportedTcpAlive.size} nodes under ${config.latencyLimitMs.toInt()}ms",
            if (fastNodes.isNotEmpty()) LogLevel.OK else LogLevel.INFO
        )

        if (fastNodes.isEmpty()) {
            return@coroutineScope nodeMap.values.toList()
        }
        currentCoroutineContext().ensureActive()

        // ------------------------------------------------------------------
        // Stage 3: Real Download + Upload Payload Validation
        // ------------------------------------------------------------------
        callbacks.onStageStart(PipelineStage.PAYLOAD, fastNodes.size)
        callbacks.onLog("Stage 3/3: payload download/upload validation on ${fastNodes.size} nodes", LogLevel.SCAN)

        val payloadDone = AtomicInteger(0)
        val verifiedNodes = mutableListOf<ProxyNode>()

        for (batch in fastNodes.chunked(batchSize)) {
            currentCoroutineContext().ensureActive()
            val proxyPorts = startBatchSafely(batch, nodeMap)
            val loadSem = Semaphore(minOf(config.maxConcurrency, 32).coerceAtLeast(4))

            val batchOut = batch.map { node ->
                async(Dispatchers.IO) {
                    loadSem.withPermit {
                        currentCoroutineContext().ensureActive()
                        val port = proxyPorts[node.signature]
                        val updated = if (port == null) {
                            node.copy(status = NodeStatus.ERROR, note = "missing proxy route")
                        } else {
                            measureThroughput(node, port)
                        }
                        val done = payloadDone.incrementAndGet()
                        callbacks.onStageProgress(PipelineStage.PAYLOAD, done, fastNodes.size)
                        updated
                    }
                }
            }.awaitAll()

            engine.stop()
            for (n in batchOut) {
                nodeMap[n.signature] = n
                if (n.status == NodeStatus.VERIFIED) verifiedNodes.add(n)
            }
            stats = stats.copy(verified = verifiedNodes.size)
            callbacks.onNodesUpdated(nodeMap.values.toList(), stats)
        }

        callbacks.onStageDone(PipelineStage.PAYLOAD, verifiedNodes.size, fastNodes.size)
        callbacks.onLog(
            "Stage 3 complete: ${verifiedNodes.size} nodes operationally verified",
            if (verifiedNodes.isNotEmpty()) LogLevel.OK else LogLevel.ERROR
        )

        nodeMap.values.toList()
    }

    private suspend fun startBatchSafely(
        batch: List<ProxyNode>,
        nodeMap: MutableMap<String, ProxyNode>
    ): Map<String, Int> {
        return try {
            engine.startBatch(batch)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (batch.size <= 1) {
                batch.firstOrNull()?.let {
                    nodeMap[it.signature] = it.copy(
                        status = NodeStatus.BRAINDEAD,
                        note = "Xray rejected: ${e.message?.take(60) ?: "invalid"}"
                    )
                }
                emptyMap()
            } else {
                callbacks.onLog("Isolating bad config in batch of ${batch.size}...", LogLevel.INFO)
                val validNodes = mutableListOf<ProxyNode>()
                for (n in batch) {
                    val singleOk = runCatching {
                        val map = engine.startBatch(listOf(n))
                        engine.stop()
                        map.isNotEmpty()
                    }.getOrDefault(false)
                    if (singleOk) {
                        validNodes.add(n)
                    } else {
                        nodeMap[n.signature] = n.copy(
                            status = NodeStatus.BRAINDEAD,
                            note = "invalid config — rejected by Xray"
                        )
                    }
                }
                if (validNodes.isEmpty()) emptyMap() else runCatching { engine.startBatch(validNodes) }.getOrDefault(emptyMap())
            }
        }
    }

    private fun probeTcp(node: ProxyNode, timeoutMs: Int): ProxyNode {
        val started = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(node.address, node.port), timeoutMs)
            }
            val ms = (System.nanoTime() - started) / 1_000_000.0
            node.copy(
                tcpOk = true,
                tcpMs = ms,
                status = NodeStatus.ALIVE
            )
        } catch (e: Exception) {
            node.copy(
                tcpOk = false,
                status = NodeStatus.DEAD,
                note = e.javaClass.simpleName
            )
        }
    }

    private fun proxiedClient(port: Int, timeoutSec: Double): OkHttpClient {
        val ms = (timeoutSec * 1000).toLong().coerceIn(2000L, 30000L)
        return baseHttpClient.newBuilder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
            .connectTimeout(ms, TimeUnit.MILLISECONDS)
            .readTimeout(ms, TimeUnit.MILLISECONDS)
            .writeTimeout(ms, TimeUnit.MILLISECONDS)
            .callTimeout(ms + 3000L, TimeUnit.MILLISECONDS)
            .build()
    }

    private fun measureLatency(node: ProxyNode, port: Int): ProxyNode {
        val client = proxiedClient(port, minOf(config.httpTimeoutSec, 8.0))
        val samples = mutableListOf<Double>()

        for (url in config.testUrls) {
            for (s in 0 until config.latencySamples.coerceIn(1, 5)) {
                try {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "SubGuard/1.0")
                        .header("Cache-Control", "no-cache")
                        .get()
                        .build()
                    val started = System.nanoTime()
                    client.newCall(req).execute().use { resp ->
                        val bytes = resp.body?.bytes() ?: ByteArray(0)
                        val ms = (System.nanoTime() - started) / 1_000_000.0
                        if (resp.code < 500 && bytes.isNotEmpty()) {
                            samples.add(ms)
                        }
                    }
                } catch (_: Exception) {
                }
            }
            if (samples.isNotEmpty()) break
        }

        if (samples.isEmpty()) {
            return node.copy(
                status = NodeStatus.BRAINDEAD,
                note = "no real payload through proxy (fake handshake or DPI block)"
            )
        }

        val minMs = samples.min()
        val jitter = if (samples.size > 1) samples.max() - minMs else 0.0
        val mean = samples.average()
        return if (mean < config.latencyLimitMs && jitter <= config.jitterLimitMs) {
            node.copy(
                latencyMs = minMs,
                jitterMs = jitter,
                status = NodeStatus.ALIVE
            )
        } else {
            node.copy(
                latencyMs = minMs,
                jitterMs = jitter,
                status = NodeStatus.SLOW,
                note = "mean ${mean.toInt()}ms / jitter ${jitter.toInt()}ms"
            )
        }
    }

    private fun measureThroughput(node: ProxyNode, port: Int): ProxyNode {
        val client = proxiedClient(port, config.httpTimeoutSec + 3.0)
        var downBytes = 0L
        var downKbps: Double? = null
        var upBytes = 0L
        var upKbps: Double? = null
        val notes = mutableListOf<String>()

        val sep = if ('?' in config.downloadUrl) '&' else '?'
        val downUrl = "${config.downloadUrl}${sep}bytes=${config.downloadBytes}"
        try {
            val req = Request.Builder()
                .url(downUrl)
                .header("User-Agent", "SubGuard/1.0")
                .header("Cache-Control", "no-cache")
                .get()
                .build()
            val started = System.nanoTime()
            client.newCall(req).execute().use { resp ->
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                val ms = (System.nanoTime() - started) / 1_000_000.0
                downBytes = bytes.size.toLong()
                if (ms > 0) {
                    downKbps = (downBytes / 1024.0) / (ms / 1000.0)
                }
            }
        } catch (e: Exception) {
            notes.add("download:${e.javaClass.simpleName}")
        }

        val prefix = "subguard-throughput-probe-".toByteArray(Charsets.US_ASCII)
        val payloadSize = maxOf(prefix.size, config.uploadBytes)
        val payload = ByteArray(payloadSize) { idx ->
            if (idx < prefix.size) prefix[idx] else 'x'.code.toByte()
        }
        try {
            val req = Request.Builder()
                .url(config.uploadUrl)
                .header("User-Agent", "SubGuard/1.0")
                .header("Cache-Control", "no-cache")
                .post(payload.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            val started = System.nanoTime()
            client.newCall(req).execute().use { resp ->
                resp.body?.bytes()
                val ms = (System.nanoTime() - started) / 1_000_000.0
                if (resp.code < 500) {
                    upBytes = payload.size.toLong()
                    if (ms > 0) {
                        upKbps = (upBytes / 1024.0) / (ms / 1000.0)
                    }
                } else {
                    notes.add("upload:HTTP${resp.code}")
                }
            }
        } catch (e: Exception) {
            notes.add("upload:${e.javaClass.simpleName}")
        }

        val downRate = downKbps ?: 0.0
        val passed = downBytes >= config.minDownloadBytes &&
            upBytes >= config.minUploadBytes &&
            downRate >= config.minThroughputKbps

        return if (passed) {
            node.copy(
                downloadBytes = downBytes,
                uploadBytes = upBytes,
                downloadKbps = downKbps,
                uploadKbps = upKbps,
                status = NodeStatus.VERIFIED
            )
        } else {
            notes.add("braindead: down=${downBytes}/${config.minDownloadBytes}B up=${upBytes}/${config.minUploadBytes}B")
            node.copy(
                downloadBytes = downBytes,
                uploadBytes = upBytes,
                downloadKbps = downKbps,
                uploadKbps = upKbps,
                status = NodeStatus.BRAINDEAD,
                note = notes.joinToString(" ")
            )
        }
    }
}
