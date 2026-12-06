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
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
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
import java.util.concurrent.atomic.AtomicLong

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

    private val sharedDispatcher = Dispatcher().apply {
        maxRequests = 256
        maxRequestsPerHost = 256
    }

    private val sharedPool = ConnectionPool(64, 30, TimeUnit.SECONDS)

    private val baseHttpClient = OkHttpClient.Builder()
        .dispatcher(sharedDispatcher)
        .connectionPool(sharedPool)
        .connectTimeout((config.httpTimeoutSec * 1000).toLong().coerceIn(1500L, 20000L), TimeUnit.MILLISECONDS)
        .readTimeout((config.httpTimeoutSec * 1000).toLong().coerceIn(1500L, 20000L), TimeUnit.MILLISECONDS)
        .writeTimeout((config.httpTimeoutSec * 1000).toLong().coerceIn(1500L, 20000L), TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .build()

    private val lastLiveEmitMs = AtomicLong(0L)

    fun stop() {
        engine.stop()
    }

    suspend fun run(inputs: List<String>): List<ProxyNode> {
        callbacks.onLog("Ingesting ${inputs.size} subscription input(s)...", LogLevel.INFO)
        val rawNodes = SubscriptionParser.ingestInputs(inputs, config.httpTimeoutSec)
        if (rawNodes.isEmpty()) {
            throw IllegalStateException("No valid nodes found in the provided input(s)")
        }
        return runNodes(rawNodes, resumeExisting = false)
    }

    suspend fun runNodes(
        rawNodes: List<ProxyNode>,
        resumeExisting: Boolean = false
    ): List<ProxyNode> = coroutineScope {
        if (rawNodes.isEmpty()) {
            throw IllegalStateException("No valid nodes available to scan")
        }

        val deduped = NodeDeduplicator.dedupe(rawNodes)
        val nodeMap = LinkedHashMap<String, ProxyNode>(deduped.unique.size)

        if (resumeExisting) {
            for (n in deduped.unique) {
                nodeMap[n.signature] = n
            }
        } else {
            for (n in deduped.unique) {
                nodeMap[n.signature] = n.copy(
                    status = NodeStatus.PENDING,
                    tcpOk = false,
                    tcpMs = null,
                    latencyMs = null,
                    jitterMs = null,
                    downloadKbps = null,
                    uploadKbps = null,
                    downloadBytes = 0L,
                    uploadBytes = 0L,
                    note = ""
                )
            }
        }

        val baseStats = ScanStats(
            total = rawNodes.size,
            unique = nodeMap.size,
            duplicates = deduped.duplicatesRemoved,
            remaining = nodeMap.values.count { it.status == NodeStatus.PENDING || it.status == NodeStatus.ALIVE }
        )

        callbacks.onNodesUpdated(nodeMap.values.toList(), computeStats(nodeMap.values, baseStats))

        val needTcpList = nodeMap.values.filter { it.status == NodeStatus.PENDING && !it.tcpOk }
        val alreadyTestedCount = nodeMap.size - needTcpList.size

        if (resumeExisting && alreadyTestedCount > 0) {
            callbacks.onLog(
                "Resuming checkpoint: $alreadyTestedCount node(s) preserved, ${needTcpList.size} need TCP check.",
                LogLevel.SCAN
            )
        } else {
            callbacks.onLog(
                "Prepared ${rawNodes.size} nodes → ${nodeMap.size} unique (${deduped.duplicatesRemoved} duplicates removed)",
                LogLevel.OK
            )
        }

        currentCoroutineContext().ensureActive()

        // ------------------------------------------------------------------
        // Stage 1: Fast Parallel TCP Handshake Filter
        // Note: Passing TCP keeps status = PENDING (with tcpOk = true) so
        // PING OK strictly measures real Xray HTTP latency in Stage 2.
        // ------------------------------------------------------------------
        val totalTcpUniverse = nodeMap.size
        if (needTcpList.isNotEmpty()) {
            callbacks.onStageStart(PipelineStage.TCP, totalTcpUniverse)
            callbacks.onLog(
                "Stage 1/3: TCP handshake on ${needTcpList.size} nodes (concurrency ${config.maxConcurrency})",
                LogLevel.SCAN
            )

            val tcpSem = Semaphore(config.maxConcurrency.coerceIn(1, 256))
            val tcpDone = AtomicInteger(alreadyTestedCount)
            val tcpTimeoutMs = (config.tcpTimeoutSec * 1000).toInt().coerceIn(400, 20000)

            needTcpList.map { node ->
                async(Dispatchers.IO) {
                    tcpSem.withPermit {
                        currentCoroutineContext().ensureActive()
                        val updated = probeTcp(node, tcpTimeoutMs)
                        logTcp(updated)
                        val done = tcpDone.incrementAndGet()
                        callbacks.onStageProgress(PipelineStage.TCP, done, totalTcpUniverse)
                        synchronized(nodeMap) {
                            nodeMap[updated.signature] = updated
                        }
                        maybeEmitLiveUpdate(nodeMap, baseStats, force = done == totalTcpUniverse)
                        updated
                    }
                }
            }.awaitAll()
        } else {
            callbacks.onStageStart(PipelineStage.TCP, totalTcpUniverse)
        }

        val tcpAliveCountAll = nodeMap.values.count { it.tcpOk }
        val afterTcpStats = computeStats(nodeMap.values, baseStats)
        callbacks.onNodesUpdated(nodeMap.values.toList(), afterTcpStats)
        callbacks.onStageDone(PipelineStage.TCP, tcpAliveCountAll, totalTcpUniverse)
        callbacks.onLog(
            "Stage 1 complete: $tcpAliveCountAll/$totalTcpUniverse ports reachable",
            if (tcpAliveCountAll > 0) LogLevel.OK else LogLevel.INFO
        )

        val needLatencyOrPayload = nodeMap.values.filter {
            (it.status == NodeStatus.PENDING && it.tcpOk) || it.status == NodeStatus.ALIVE
        }
        if (needLatencyOrPayload.isEmpty()) {
            val lowLatAll = nodeMap.values.count { it.status == NodeStatus.ALIVE || it.status == NodeStatus.VERIFIED }
            val verAll = nodeMap.values.count { it.status == NodeStatus.VERIFIED }
            callbacks.onStageDone(PipelineStage.LATENCY, lowLatAll, maxOf(tcpAliveCountAll, lowLatAll))
            callbacks.onStageDone(PipelineStage.PAYLOAD, verAll, maxOf(lowLatAll, verAll))
            return@coroutineScope nodeMap.values.toList()
        }

        currentCoroutineContext().ensureActive()

        // ------------------------------------------------------------------
        // Pre-validate configs before spinning up Xray-core
        // ------------------------------------------------------------------
        val xrayReady = engine.isAvailable()
        if (!xrayReady) {
            throw IllegalStateException("Xray-core native engine could not be initialized")
        }
        val ver = engine.detectVersion()
        callbacks.onLog("Xray-core ready${if (ver.isNotBlank()) " ($ver)" else ""}", LogLevel.OK)

        val supportedCandidates = mutableListOf<ProxyNode>()
        var unsupportedCount = 0
        var invalidCount = 0
        synchronized(nodeMap) {
            for (n in needLatencyOrPayload) {
                if (n.protocol !in ProxyNode.XRAY_SUPPORTED_PROTOCOLS) {
                    unsupportedCount++
                    nodeMap[n.signature] = n.copy(
                        status = NodeStatus.UNVERIFIED,
                        note = "${n.protocol} unsupported by Xray-core"
                    )
                    continue
                }
                val invalidReason = XrayConfigBuilder.validateForXray(n)
                if (invalidReason != null) {
                    invalidCount++
                    nodeMap[n.signature] = n.copy(
                        status = NodeStatus.BRAINDEAD,
                        note = "skipped pre-check: $invalidReason"
                    )
                    continue
                }
                supportedCandidates.add(n)
            }
        }
        if (unsupportedCount > 0) {
            callbacks.onLog("$unsupportedCount non-Xray protocol node(s) skipped (e.g. hysteria)", LogLevel.INFO)
        }
        if (invalidCount > 0) {
            callbacks.onLog("$invalidCount malformed config(s) filtered pre-Xray", LogLevel.INFO)
        }
        maybeEmitLiveUpdate(nodeMap, baseStats, force = true)
        if (supportedCandidates.isEmpty()) {
            val lowLatAll = nodeMap.values.count { it.status == NodeStatus.ALIVE || it.status == NodeStatus.VERIFIED }
            val verAll = nodeMap.values.count { it.status == NodeStatus.VERIFIED }
            callbacks.onStageDone(PipelineStage.LATENCY, lowLatAll, maxOf(tcpAliveCountAll, lowLatAll))
            callbacks.onStageDone(PipelineStage.PAYLOAD, verAll, maxOf(lowLatAll, verAll))
            return@coroutineScope nodeMap.values.toList()
        }

        // ------------------------------------------------------------------
        // Stage 2 + 3: Pipelined Xray Proxy Ping -> Real Payload Verification
        // Already-ALIVE nodes resume directly at Stage 3 Payload.
        // ------------------------------------------------------------------
        val needLatencyCount = supportedCandidates.count { it.status == NodeStatus.PENDING }
        val preAliveCount = supportedCandidates.count { it.status == NodeStatus.ALIVE }
        val totalLatencyUniverse = maxOf(needLatencyCount, 1)

        if (needLatencyCount > 0) {
            callbacks.onStageStart(PipelineStage.LATENCY, needLatencyCount)
        } else {
            callbacks.onStageDone(PipelineStage.LATENCY, preAliveCount, maxOf(preAliveCount, 1))
        }
        if (preAliveCount > 0) {
            callbacks.onStageStart(PipelineStage.PAYLOAD, preAliveCount)
        }

        callbacks.onLog(
            "Stage 2+3/3: pipelined Xray Ping + Payload test on ${supportedCandidates.size} nodes (batches of 64)",
            LogLevel.SCAN
        )

        val latencyDone = AtomicInteger(0)
        val fastCount = AtomicInteger(0)
        val payloadQueued = AtomicInteger(preAliveCount)
        val payloadDone = AtomicInteger(0)
        val verifiedCount = AtomicInteger(0)

        val batchSize = 64
        val batches = supportedCandidates.chunked(batchSize)
        val latSem = Semaphore(minOf(config.maxConcurrency, 64).coerceAtLeast(4))
        val loadSem = Semaphore(minOf(config.maxConcurrency, 32).coerceAtLeast(4))

        for ((batchIndex, batch) in batches.withIndex()) {
            currentCoroutineContext().ensureActive()
            val proxyPorts = startBatchSafely(batch, nodeMap)
            try {
                val batchFast = AtomicInteger(0)
                val batchVerified = AtomicInteger(0)

                batch.map { node ->
                    async(Dispatchers.IO) {
                        currentCoroutineContext().ensureActive()
                        val port = proxyPorts[node.signature]
                        if (port == null) {
                            val rejected = node.copy(
                                status = NodeStatus.BRAINDEAD,
                                note = "invalid config — rejected by Xray"
                            )
                            synchronized(nodeMap) { nodeMap[rejected.signature] = rejected }
                            if (node.status == NodeStatus.PENDING && needLatencyCount > 0) {
                                val doneLat = latencyDone.incrementAndGet()
                                callbacks.onStageProgress(PipelineStage.LATENCY, doneLat, totalLatencyUniverse)
                            }
                            maybeEmitLiveUpdate(nodeMap, baseStats, force = false)
                            return@async
                        }

                        val readyForPayload: ProxyNode = if (node.status == NodeStatus.ALIVE) {
                            // Resumed node already passed Xray Ping previously
                            batchFast.incrementAndGet()
                            node
                        } else {
                            // Stage 2: Proxy Ping
                            val latNode = latSem.withPermit {
                                currentCoroutineContext().ensureActive()
                                measureLatency(node, port)
                            }
                            logLatency(latNode)
                            synchronized(nodeMap) { nodeMap[latNode.signature] = latNode }
                            val doneLat = latencyDone.incrementAndGet()
                            if (needLatencyCount > 0) {
                                callbacks.onStageProgress(PipelineStage.LATENCY, doneLat, totalLatencyUniverse)
                            }
                            if (latNode.status != NodeStatus.ALIVE) {
                                maybeEmitLiveUpdate(nodeMap, baseStats, force = false)
                                return@async
                            }
                            fastCount.incrementAndGet()
                            batchFast.incrementAndGet()
                            val totalQueued = payloadQueued.incrementAndGet()
                            if (totalQueued == 1) {
                                callbacks.onStageStart(PipelineStage.PAYLOAD, 1)
                            } else {
                                callbacks.onStageProgress(
                                    PipelineStage.PAYLOAD,
                                    payloadDone.get(),
                                    totalQueued
                                )
                            }
                            maybeEmitLiveUpdate(nodeMap, baseStats, force = false)
                            latNode
                        }

                        // Stage 3: Real Download + Upload Payload Verification
                        val loadNode = loadSem.withPermit {
                            currentCoroutineContext().ensureActive()
                            measureThroughput(readyForPayload, port)
                        }
                        logPayload(loadNode)
                        synchronized(nodeMap) { nodeMap[loadNode.signature] = loadNode }
                        if (loadNode.status == NodeStatus.VERIFIED) {
                            verifiedCount.incrementAndGet()
                            batchVerified.incrementAndGet()
                        }
                        val doneLoad = payloadDone.incrementAndGet()
                        val totalPayload = maxOf(payloadQueued.get(), doneLoad)
                        callbacks.onStageProgress(PipelineStage.PAYLOAD, doneLoad, totalPayload)
                        maybeEmitLiveUpdate(nodeMap, baseStats, force = false)
                    }
                }.awaitAll()

                callbacks.onLog(
                    "Batch ${batchIndex + 1}/${batches.size}: ${batchFast.get()} ping ok, ${batchVerified.get()} verified",
                    if (batchVerified.get() > 0) LogLevel.OK else LogLevel.INFO
                )
                maybeEmitLiveUpdate(nodeMap, baseStats, force = true)
            } finally {
                engine.stop()
            }
        }

        val finalList = synchronized(nodeMap) { nodeMap.values.toList() }
        val finalStats = computeStats(finalList, baseStats)
        callbacks.onNodesUpdated(finalList, finalStats)

        val totalFast = fastCount.get()
        val totalVerifiedAll = finalList.count { it.status == NodeStatus.VERIFIED }
        val totalPayloadRan = payloadQueued.get()

        val totalLowLatencyAll = finalList.count { it.status == NodeStatus.ALIVE || it.status == NodeStatus.VERIFIED }
        callbacks.onStageDone(
            PipelineStage.LATENCY,
            totalLowLatencyAll,
            maxOf(needLatencyCount + preAliveCount, totalLowLatencyAll)
        )
        callbacks.onLog(
            "Stage 2 complete: $totalFast/${maxOf(needLatencyCount, 0)} new nodes under ${config.latencyLimitMs.toInt()}ms",
            if (totalFast > 0 || totalLowLatencyAll > 0) LogLevel.OK else LogLevel.INFO
        )
        callbacks.onStageDone(PipelineStage.PAYLOAD, totalVerifiedAll, maxOf(totalPayloadRan, totalVerifiedAll))
        callbacks.onLog(
            "Stage 3 complete: $totalVerifiedAll total nodes operationally verified",
            if (totalVerifiedAll > 0) LogLevel.OK else LogLevel.ERROR
        )
        finalList
    }

    private fun computeStats(nodes: Collection<ProxyNode>, base: ScanStats): ScanStats {
        var tcpOk = 0
        var lowLat = 0
        var verified = 0
        var remaining = 0
        for (n in nodes) {
            if (n.tcpOk) tcpOk++
            if (n.status == NodeStatus.ALIVE || n.status == NodeStatus.VERIFIED) lowLat++
            if (n.status == NodeStatus.VERIFIED) verified++
            if (n.status == NodeStatus.PENDING || n.status == NodeStatus.ALIVE) remaining++
        }
        return base.copy(
            tcpAlive = tcpOk,
            lowLatency = lowLat,
            verified = verified,
            remaining = remaining
        )
    }

    private fun maybeEmitLiveUpdate(
        nodeMap: MutableMap<String, ProxyNode>,
        baseStats: ScanStats,
        force: Boolean
    ) {
        val now = System.currentTimeMillis()
        val prev = lastLiveEmitMs.get()
        if (!force && now - prev < 350L) return
        if (!force && !lastLiveEmitMs.compareAndSet(prev, now)) return
        if (force) lastLiveEmitMs.set(now)
        val snapshot = synchronized(nodeMap) { nodeMap.values.toList() }
        val stats = computeStats(snapshot, baseStats)
        callbacks.onNodesUpdated(snapshot, stats)
    }

    private suspend fun startBatchSafely(
        batch: List<ProxyNode>,
        nodeMap: MutableMap<String, ProxyNode>
    ): Map<String, Int> {
        try {
            return engine.startBatch(batch)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Fall through to bisection only if pre-validation missed an edge case.
        }
        if (batch.size <= 1) {
            batch.firstOrNull()?.let {
                synchronized(nodeMap) {
                    nodeMap[it.signature] = it.copy(
                        status = NodeStatus.BRAINDEAD,
                        note = "invalid config — rejected by Xray"
                    )
                }
            }
            return emptyMap()
        }
        callbacks.onLog("Isolating rejected config(s) in batch of ${batch.size}…", LogLevel.INFO)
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
                    synchronized(nodeMap) {
                        nodeMap[node.signature] = node.copy(
                            status = NodeStatus.BRAINDEAD,
                            note = "invalid config — rejected by Xray"
                        )
                    }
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

    // Keep status = PENDING on TCP success; Stage 2 Xray Ping promotes to ALIVE.
    private fun probeTcp(node: ProxyNode, timeoutMs: Int): ProxyNode {
        val started = System.nanoTime()
        return try {
            Socket().use { socket ->
                socket.soTimeout = timeoutMs
                socket.connect(InetSocketAddress(node.address, node.port), timeoutMs)
            }
            val ms = (System.nanoTime() - started) / 1_000_000.0
            node.copy(
                tcpOk = true,
                tcpMs = ms,
                status = NodeStatus.PENDING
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

    private fun proxiedClient(port: Int, timeoutMs: Long): OkHttpClient {
        val clamped = timeoutMs.coerceIn(1500L, 25000L)
        return baseHttpClient.newBuilder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
            .connectTimeout(clamped, TimeUnit.MILLISECONDS)
            .readTimeout(clamped, TimeUnit.MILLISECONDS)
            .writeTimeout(clamped, TimeUnit.MILLISECONDS)
            .callTimeout(clamped, TimeUnit.MILLISECONDS)
            .build()
    }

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
        val configuredMs = (config.httpTimeoutSec * 1000).toLong()
        val pingTimeoutMs = minOf(
            configuredMs,
            maxOf(config.latencyLimitMs.toLong() + 500L, 2500L),
            3800L
        )
        val client = proxiedClient(port, pingTimeoutMs)
        val primaryUrl = config.testUrls.firstOrNull() ?: "http://www.cloudflare.com/robots.txt"
        val fallbackUrl = config.testUrls.getOrNull(1)
        val samples = mutableListOf<Double>()
        var endpointServerError = false

        val sampleCount = config.latencySamples.coerceIn(1, 5)
        for (s in 0 until sampleCount) {
            val urlToUse = if (endpointServerError && fallbackUrl != null) fallbackUrl else primaryUrl
            try {
                val req = Request.Builder()
                    .url(urlToUse)
                    .header("User-Agent", "SubGuard/1.0")
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                val started = System.nanoTime()
                client.newCall(req).execute().use { resp ->
                    val bytes = readLimited(resp, 4096L)
                    val ms = (System.nanoTime() - started) / 1_000_000.0
                    if (resp.code in 200..499 && bytes > 0) {
                        samples.add(ms)
                    } else if (resp.code >= 500 && fallbackUrl != null && !endpointServerError) {
                        endpointServerError = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                if (s == 0) break
            }
        }

        if (samples.isEmpty()) {
            return node.copy(
                status = NodeStatus.BRAINDEAD,
                note = "no real HTTP payload (timeout / DPI block)"
            )
        }

        val minMs = samples.min()
        val jitter = if (samples.size > 1) samples.max() - minMs else 0.0
        val mean = samples.average()

        return if (mean <= config.latencyLimitMs && jitter <= config.jitterLimitMs) {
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
                note = "ping ${mean.toInt()}ms / jitter ${jitter.toInt()}ms > limit"
            )
        }
    }

    private fun measureThroughput(node: ProxyNode, port: Int): ProxyNode {
        val throughputTimeoutMs = ((config.httpTimeoutSec + 2.0) * 1000).toLong().coerceIn(3000L, 20000L)
        val client = proxiedClient(port, throughputTimeoutMs)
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
            notes.add("dl:${e.javaClass.simpleName}")
        }

        val downRate = downKbps ?: 0.0
        if (downBytes < config.minDownloadBytes || downRate < config.minThroughputKbps) {
            notes.add("dl=${downBytes}/${config.minDownloadBytes}B (${"%.1f".format(downRate)}KB/s)")
            return node.copy(
                downloadBytes = downBytes,
                uploadBytes = 0L,
                downloadKbps = downKbps,
                uploadKbps = null,
                status = NodeStatus.BRAINDEAD,
                note = notes.joinToString(" ")
            )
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
                    notes.add("ul:HTTP${resp.code}")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            notes.add("ul:${e.javaClass.simpleName}")
        }

        val passed = upBytes >= config.minUploadBytes
        return if (passed) {
            node.copy(
                downloadBytes = downBytes,
                uploadBytes = upBytes,
                downloadKbps = downKbps,
                uploadKbps = upKbps,
                status = NodeStatus.VERIFIED
            )
        } else {
            notes.add("ul=${upBytes}/${config.minUploadBytes}B")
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
