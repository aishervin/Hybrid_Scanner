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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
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
        // Push a fresh snapshot every ~2% of the list so the on-screen
        // counter visibly counts down while TCP probes are still running.
        val liveUpdateEvery = maxOf(1, uniqueList.size / 50)

        val tcpResults = uniqueList.map { node ->
            async(Dispatchers.IO) {
                tcpSem.withPermit {
                    currentCoroutineContext().ensureActive()
                    val updated = probeTcp(node, tcpTimeoutMs)
                    logTcp(updated)
                    val done = tcpDone.incrementAndGet()
                    callbacks.onStageProgress(PipelineStage.TCP, done, uniqueList.size)
                    if (done % liveUpdateEvery == 0 || done == uniqueList.size) {
                        val snapshot = synchronized(nodeMap) {
                            nodeMap[updated.signature] = updated
                            nodeMap.values.toList()
                        }
                        callbacks.onNodesUpdated(
                            snapshot,
                            stats.copy(tcpAlive = snapshot.count { it.tcpOk })
                        )
                    } else {
                        synchronized(nodeMap) { nodeMap[updated.signature] = updated }
                    }
                    updated
                }
            }
        }.awaitAll()

        synchronized(nodeMap) {
            for (n in tcpResults) nodeMap[n.signature] = n
        }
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
        // Stage 2 + 3: one Xray start per batch is reused for BOTH the real
        // handshake/latency check and the payload check. Starting Xray twice
        // for every batch was the main reason scans were slow (and crashy).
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
        if (supportedTcpAlive.isEmpty()) {
            return@coroutineScope nodeMap.values.toList()
        }

        callbacks.onStageStart(PipelineStage.LATENCY, supportedTcpAlive.size)
        callbacks.onStageStart(PipelineStage.PAYLOAD, supportedTcpAlive.size)
        callbacks.onLog("Stage 2/3: real proxy handshake + latency on ${supportedTcpAlive.size} nodes", LogLevel.SCAN)

        val latencyDone = AtomicInteger(0)
        val payloadDone = AtomicInteger(0)
        val fastNodes = mutableListOf<ProxyNode>()
        val verifiedNodes = mutableListOf<ProxyNode>()
        // Smaller batches keep the native config simple and make bad-config
        // isolation cheap; combined processing keeps the overall scan fast.
        val batchSize = 24
        val batches = supportedTcpAlive.chunked(batchSize)

        for ((batchIndex, batch) in batches.withIndex()) {
            currentCoroutineContext().ensureActive()
            val proxyPorts = startBatchSafely(batch, nodeMap)

            val latSem = Semaphore(minOf(config.maxConcurrency, 32).coerceAtLeast(1))
            val loadSem = Semaphore(minOf(config.maxConcurrency, 24).coerceAtLeast(4))
            try {
                val latencyOut = batch.map { node ->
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
                            logLatency(updated)
                            val done = latencyDone.incrementAndGet()
                            callbacks.onStageProgress(
                                PipelineStage.LATENCY,
                                done,
                                supportedTcpAlive.size
                            )
                            updated
                        }
                    }
                }.awaitAll()

                val fastBatch = latencyOut.filter { it.status == NodeStatus.ALIVE }
                fastNodes.addAll(fastBatch)

                val payloadOut = fastBatch.map { node ->
                    async(Dispatchers.IO) {
                        loadSem.withPermit {
                            currentCoroutineContext().ensureActive()
                            val port = proxyPorts[node.signature]
                            val updated = if (port == null) {
                                node.copy(status = NodeStatus.ERROR, note = "missing proxy route")
                            } else {
                                measureThroughput(node, port)
                            }
                            logPayload(updated)
                            val done = payloadDone.incrementAndGet()
                            callbacks.onStageProgress(
                                PipelineStage.PAYLOAD,
                                done,
                                maxOf(fastNodes.size, 1)
                            )
                            updated
                        }
                    }
                }.awaitAll()

                for (n in latencyOut) nodeMap[n.signature] = n
                var verifiedInBatch = 0
                for (n in payloadOut) {
                    nodeMap[n.signature] = n
                    if (n.status == NodeStatus.VERIFIED) {
                        verifiedNodes.add(n)
                        verifiedInBatch++
                    }
                }
                callbacks.onLog(
                    "Batch ${batchIndex + 1}/${batches.size}: ${fastBatch.size} fast, $verifiedInBatch verified",
                    LogLevel.INFO
                )
            } finally {
                // Always release the native engine, even on error / cancel.
                engine.stop()
            }

            stats = stats.copy(lowLatency = fastNodes.size, verified = verifiedNodes.size)
            callbacks.onNodesUpdated(nodeMap.values.toList(), stats)
        }

        callbacks.onStageDone(PipelineStage.LATENCY, fastNodes.size, supportedTcpAlive.size)
        callbacks.onLog(
            "Stage 2 complete: ${fastNodes.size}/${supportedTcpAlive.size} nodes under ${config.latencyLimitMs.toInt()}ms",
            if (fastNodes.isNotEmpty()) LogLevel.OK else LogLevel.INFO
        )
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
        // Fast path: the whole batch starts on the first try.
        try {
            return engine.startBatch(batch)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Fall through to bisection.
        }

        if (batch.size <= 1) {
            batch.firstOrNull()?.let {
                nodeMap[it.signature] = it.copy(
                    status = NodeStatus.BRAINDEAD,
                    note = "invalid config — rejected by Xray"
                )
            }
            return emptyMap()
        }

        // Bisection instead of testing every node one by one. With one bad
        // config in a batch of 24 this is ~10 Xray starts instead of 24.
        callbacks.onLog("Isolating bad config(s) in batch of ${batch.size}…", LogLevel.INFO)
        val good = mutableListOf<ProxyNode>()

        suspend fun probe(nodes: List<ProxyNode>) {
            if (nodes.isEmpty()) return
            currentCoroutineContext().ensureActive()
            if (nodes.size == 1) {
                val node = nodes.first()
                val ok = try {
                    val ports = engine.startBatch(listOf(node))
                    engine.stop()
                    ports.isNotEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
                if (ok) {
                    good.add(node)
                } else {
                    nodeMap[node.signature] = node.copy(
                        status = NodeStatus.BRAINDEAD,
                        note = "invalid config — rejected by Xray"
                    )
                }
                return
            }
            val okAll = try {
                val ports = engine.startBatch(nodes)
                engine.stop()
                ports.size == nodes.size
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                false
            }
            if (okAll) {
                good.addAll(nodes)
                return
            }
            val mid = nodes.size / 2
            probe(nodes.subList(0, mid))
            probe(nodes.subList(mid, nodes.size))
        }

        probe(batch)
        if (good.isEmpty()) return emptyMap()
        return try {
            engine.startBatch(good)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    // --- live, line-by-line monitor output ----------------------------------

    private fun logTcp(node: ProxyNode) {
        if (node.tcpOk) {
            callbacks.onLog("TCP  ✓ ${node.displayAddress} — ${node.tcpMs?.toInt() ?: 0}ms", LogLevel.OK)
        } else {
            callbacks.onLog("TCP  ✗ ${node.displayAddress} — ${node.note}", LogLevel.INFO)
        }
    }

    private fun logLatency(node: ProxyNode) {
        val name = node.displayAddress
        when (node.status) {
            NodeStatus.ALIVE -> callbacks.onLog(
                "PING ✓ $name — ${node.latencyMs?.toInt() ?: 0}ms (jitter ${node.jitterMs?.toInt() ?: 0}ms)",
                LogLevel.OK
            )
            NodeStatus.SLOW -> callbacks.onLog(
                "PING ~ $name — ${node.note}",
                LogLevel.SCAN
            )
            else -> callbacks.onLog(
                "PING ✗ $name — ${node.note.ifBlank { "no real payload" }}",
                LogLevel.ERROR
            )
        }
    }

    private fun logPayload(node: ProxyNode) {
        val name = node.displayAddress
        if (node.status == NodeStatus.VERIFIED) {
            callbacks.onLog(
                "LOAD ✓ $name — ${"%.1f".format(node.downloadKbps ?: 0.0)}KB/s ↓ · ${"%.1f".format(node.uploadKbps ?: 0.0)}KB/s ↑",
                LogLevel.OK
            )
        } else {
            callbacks.onLog("LOAD ✗ $name — ${node.note.ifBlank { "payload check failed" }}", LogLevel.ERROR)
        }
    }

    // --- network probes -----------------------------------------------------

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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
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

    /**
     * Drains at most [maxBytes] bytes and throws them away. Reading full
     * response bodies into a ByteArray was a real OOM risk during scanning.
     */
    private fun readLimited(resp: Response, maxBytes: Long): Long {
        val stream = resp.body?.byteStream() ?: return 0L
        val buf = ByteArray(8192)
        var total = 0L
        stream.use { input ->
            while (total < maxBytes) {
                val want = minOf(buf.size.toLong(), maxBytes - total).toInt()
                val read = input.read(buf, 0, want)
                if (read <= 0) break
                total += read
            }
        }
        return total
    }

    private fun measureLatency(node: ProxyNode, port: Int): ProxyNode {
        val client = proxiedClient(port, minOf(config.httpTimeoutSec, 5.0))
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
                        val bytes = readLimited(resp, 4096L)
                        val ms = (System.nanoTime() - started) / 1_000_000.0
                        if (resp.code < 500 && bytes > 0) {
                            samples.add(ms)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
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
        val maxRead = maxOf(4096L, config.downloadBytes * 2L, config.minDownloadBytes * 2L)
        try {
            val req = Request.Builder()
                .url(downUrl)
                .header("User-Agent", "SubGuard/1.0")
                .header("Cache-Control", "no-cache")
                .get()
                .build()
            val started = System.nanoTime()
            client.newCall(req).execute().use { resp ->
                downBytes = readLimited(resp, maxRead)
                val ms = (System.nanoTime() - started) / 1_000_000.0
                if (ms > 0) {
                    downKbps = (downBytes / 1024.0) / (ms / 1000.0)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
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
                readLimited(resp, 4096L)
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
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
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
