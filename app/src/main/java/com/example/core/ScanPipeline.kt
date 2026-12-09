package com.example.core

import android.content.Context
import com.example.model.EffectiveScanProfile
import com.example.model.FailureStage
import com.example.model.LogLevel
import com.example.model.NodeStatus
import com.example.model.NodeVerdict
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

class ScanPipeline(
    private val context: Context,
    private val config: ScanConfig,
    private val callbacks: Callbacks,
    private val profile: EffectiveScanProfile = EffectiveScanProfile.fromConfig(config)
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
        .connectTimeout(profile.proxyTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(profile.proxyTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
        .writeTimeout(profile.proxyTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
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
                    note = "",
                    verdict = NodeVerdict.PENDING,
                    failureStage = FailureStage.NONE,
                    browserCheckPassed = false,
                    probeSuccessCount = 0,
                    probeTotalCount = 0,
                    totalElapsedMs = 0L,
                    operationalScore = 0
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
                "Stage 1/4: TCP handshake on ${needTcpList.size} nodes (concurrency ${profile.tcpConcurrency})",
                LogLevel.SCAN
            )

            val tcpSem = Semaphore(profile.tcpConcurrency.coerceIn(1, 256))
            val tcpDone = AtomicInteger(alreadyTestedCount)
            val tcpTimeoutMs = profile.tcpTimeoutMs.coerceIn(400, 20000)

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
            callbacks.onStageDone(PipelineStage.BROWSER, 0, 0)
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
                        verdict = NodeVerdict.DEAD,
                        failureStage = FailureStage.CONFIG_PARSE,
                        note = "${n.protocol} unsupported by Xray-core"
                    )
                    continue
                }
                val invalidReason = XrayConfigBuilder.validateForXray(n)
                if (invalidReason != null) {
                    invalidCount++
                    nodeMap[n.signature] = n.copy(
                        status = NodeStatus.BRAINDEAD,
                        verdict = NodeVerdict.DEAD,
                        failureStage = FailureStage.CONFIG_PARSE,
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
            callbacks.onStageDone(PipelineStage.BROWSER, 0, 0)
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
            "Stage 2+3/4: pipelined Xray Ping + Payload test on ${supportedCandidates.size} nodes (batches of ${profile.xrayBatchSize})",
            LogLevel.SCAN
        )

        val latencyDone = AtomicInteger(0)
        val fastCount = AtomicInteger(0)
        val payloadQueued = AtomicInteger(preAliveCount)
        val payloadDone = AtomicInteger(0)
        val browserDone = AtomicInteger(0)
        val browserPassed = AtomicInteger(0)
        val browserStarted = AtomicBoolean(false)

        val batchSize = profile.xrayBatchSize.coerceIn(8, 64)
        val batches = supportedCandidates.chunked(batchSize)
        val latSem = Semaphore(profile.latencyConcurrency.coerceAtLeast(2))
        val loadSem = Semaphore(profile.payloadConcurrency.coerceAtLeast(2))
        val browserSem = Semaphore(profile.payloadConcurrency.coerceAtLeast(2).coerceAtMost(12))

        for ((batchIndex, batch) in batches.withIndex()) {
            currentCoroutineContext().ensureActive()
            val proxyPorts = startBatchSafely(batch, nodeMap)
            try {
                val batchFast = AtomicInteger(0)
                val batchVerified = AtomicInteger(0)

                batch.map { node ->
                    async(Dispatchers.IO) {
                        currentCoroutineContext().ensureActive()
                        val nodeStartedAt = System.currentTimeMillis()
                        val port = proxyPorts[node.signature]
                        if (port == null) {
                            val rejected = node.copy(
                                status = NodeStatus.BRAINDEAD,
                                verdict = NodeVerdict.DEAD,
                                failureStage = FailureStage.XRAY_CORE_INIT,
                                totalElapsedMs = System.currentTimeMillis() - nodeStartedAt,
                                note = "invalid config — rejected by Xray"
                            ).withOperationalScore()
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
                            }.copy(totalElapsedMs = System.currentTimeMillis() - nodeStartedAt)
                                .withOperationalScore()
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
                        }.copy(totalElapsedMs = System.currentTimeMillis() - nodeStartedAt)
                            .withOperationalScore()
                        logPayload(loadNode)
                        val doneLoad = payloadDone.incrementAndGet()
                        callbacks.onStageProgress(
                            PipelineStage.PAYLOAD,
                            doneLoad,
                            maxOf(payloadQueued.get(), doneLoad)
                        )

                        // Stage 4: Browser readiness. This runs while the batch
                        // Xray process is still alive, after payload verification.
                        val finalNode = if (config.browserCheckEnabled &&
                            loadNode.status == NodeStatus.VERIFIED
                        ) {
                            if (browserStarted.compareAndSet(false, true)) {
                                callbacks.onStageStart(
                                    PipelineStage.BROWSER,
                                    supportedCandidates.size.coerceAtLeast(1)
                                )
                            }
                            callbacks.onStageProgress(
                                PipelineStage.BROWSER,
                                browserDone.get(),
                                supportedCandidates.size.coerceAtLeast(1)
                            )
                            val checked = browserSem.withPermit {
                                currentCoroutineContext().ensureActive()
                                measureBrowserReadiness(loadNode, port)
                            }.copy(totalElapsedMs = System.currentTimeMillis() - nodeStartedAt)
                                .withOperationalScore()
                            val doneBrowser = browserDone.incrementAndGet()
                            if (checked.browserCheckPassed) browserPassed.incrementAndGet()
                            logBrowser(checked)
                            callbacks.onStageProgress(
                                PipelineStage.BROWSER,
                                doneBrowser,
                                supportedCandidates.size.coerceAtLeast(doneBrowser)
                            )
                            checked
                        } else {
                            loadNode
                        }

                        synchronized(nodeMap) { nodeMap[finalNode.signature] = finalNode }
                        if (finalNode.status == NodeStatus.VERIFIED) {
                            batchVerified.incrementAndGet()
                        }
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
        val browserTotal = if (config.browserCheckEnabled) browserDone.get() else 0
        callbacks.onStageDone(PipelineStage.BROWSER, browserPassed.get(), browserTotal)
        if (config.browserCheckEnabled) {
            callbacks.onLog(
                "Stage 4 complete: ${browserPassed.get()}/$browserTotal browser checks passed",
                if (browserPassed.get() > 0) LogLevel.OK else LogLevel.INFO
            )
        }
        finalList
    }

    private suspend fun measureBrowserReadiness(node: ProxyNode, port: Int): ProxyNode {
        val client = proxiedClient(
            port = port,
            timeoutMs = profile.proxyTimeoutMs.toLong().coerceIn(3000L, 5000L),
            readTimeoutMs = 3500L
        )
        val targets = listOf(
            "https://example.com/" to "<title>Example Domain</title>",
            "https://www.cloudflare.com/cdn-cgi/trace" to "h=",
            "https://www.wikipedia.org/" to "Wikipedia"
        )
        val browserUa = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

        for ((url, marker) in targets) {
            try {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", browserUa)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "en-US,en;q=0.9")
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                client.executeCancellable(request).use { response ->
                    if (response.code !in 200..299) return@use
                    val text = readTextLimited(response, 65536L)
                    if (text.contains(marker, ignoreCase = true)) {
                        val unstable = (node.jitterMs ?: 0.0) > config.jitterLimitMs ||
                            (node.probeTotalCount > 0 && node.probeSuccessCount < node.probeTotalCount)
                        return node.copy(
                            status = NodeStatus.VERIFIED,
                            verdict = if (unstable) NodeVerdict.UNSTABLE else NodeVerdict.OPERATIONAL,
                            browserCheckPassed = true,
                            failureStage = FailureStage.NONE,
                            note = if (unstable) "browser ok · unstable ping" else ""
                        ).withOperationalScore()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Try the next browser target.
            }
        }

        return node.copy(
            status = NodeStatus.BRAINDEAD,
            verdict = NodeVerdict.CHOKED,
            browserCheckPassed = false,
            failureStage = FailureStage.BROWSER_CHECK,
            note = "browser check failed (DPI block / spoofed page)"
        ).withOperationalScore()
    }

    private fun logBrowser(node: ProxyNode) {
        val name = node.displayAddress
        if (node.browserCheckPassed) {
            callbacks.onLog("WEB  ✓ $name — browser content verified", LogLevel.OK)
        } else {
            callbacks.onLog("WEB  ✗ $name — ${node.note.ifBlank { "browser check failed" }}", LogLevel.ERROR)
        }
    }

    private fun computeStats(nodes: Collection<ProxyNode>, base: ScanStats): ScanStats {
        var tcpOk = 0
        var lowLat = 0
        var verified = 0
        var browserVerified = 0
        var unstable = 0
        var choked = 0
        var dead = 0
        var remaining = 0
        for (n in nodes) {
            if (n.tcpOk) tcpOk++
            if (n.status == NodeStatus.ALIVE || n.status == NodeStatus.VERIFIED) lowLat++
            if (n.status == NodeStatus.VERIFIED) verified++
            if (n.browserCheckPassed) browserVerified++
            when (n.effectiveVerdict) {
                NodeVerdict.UNSTABLE -> unstable++
                NodeVerdict.CHOKED -> choked++
                NodeVerdict.DEAD -> dead++
                else -> Unit
            }
            if (n.status == NodeStatus.PENDING || n.status == NodeStatus.ALIVE) remaining++
        }
        return base.copy(
            tcpAlive = tcpOk,
            lowLatency = lowLat,
            verified = verified,
            browserVerified = browserVerified,
            unstable = unstable,
            choked = choked,
            dead = dead,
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
                        verdict = NodeVerdict.DEAD,
                        failureStage = FailureStage.XRAY_CORE_INIT,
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
                            verdict = NodeVerdict.DEAD,
                            failureStage = FailureStage.XRAY_CORE_INIT,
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
                status = NodeStatus.PENDING,
                verdict = NodeVerdict.PENDING,
                failureStage = FailureStage.NONE,
                note = ""
            ).withOperationalScore()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            node.copy(
                tcpOk = false,
                status = NodeStatus.DEAD,
                verdict = NodeVerdict.DEAD,
                failureStage = FailureStage.TCP_HANDSHAKE,
                note = e.javaClass.simpleName
            ).withOperationalScore()
        }
    }

    private fun proxiedClient(
        port: Int,
        timeoutMs: Long,
        readTimeoutMs: Long = timeoutMs
    ): OkHttpClient {
        val clamped = timeoutMs.coerceIn(1500L, 25000L)
        val readClamped = readTimeoutMs.coerceIn(800L, clamped)
        return baseHttpClient.newBuilder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
            .connectTimeout(clamped, TimeUnit.MILLISECONDS)
            .readTimeout(readClamped, TimeUnit.MILLISECONDS)
            .writeTimeout(clamped, TimeUnit.MILLISECONDS)
            .callTimeout(clamped, TimeUnit.MILLISECONDS)
            .build()
    }

    private suspend fun OkHttpClient.executeCancellable(request: Request): Response =
        suspendCancellableCoroutine { continuation ->
            val call = newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (continuation.isActive) {
                        continuation.resume(response)
                    } else {
                        response.close()
                    }
                }
            })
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

    private fun readTextLimited(resp: Response, maxBytes: Long): String {
        val stream = resp.body?.byteStream() ?: return ""
        val buf = ByteArray(8192)
        val out = java.io.ByteArrayOutputStream()
        var total = 0L
        stream.use { input ->
            while (total < maxBytes) {
                val want = minOf(buf.size.toLong(), maxBytes - total).toInt()
                val read = input.read(buf, 0, want)
                if (read <= 0) break
                out.write(buf, 0, read)
                total += read
            }
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private suspend fun measureLatency(node: ProxyNode, port: Int): ProxyNode {
        val configuredMs = profile.proxyTimeoutMs.toLong()
        val pingTimeoutMs = minOf(
            configuredMs,
            maxOf(config.latencyLimitMs.toLong() + 500L, 2500L),
            3800L
        )
        val client = proxiedClient(port, pingTimeoutMs)
        val urls = (config.testUrls + listOf(
            "https://cp.cloudflare.com/generate_204",
            "https://www.gstatic.com/generate_204"
        )).distinct().ifEmpty {
            listOf("https://cp.cloudflare.com/generate_204")
        }
        val primaryUrl = urls.first()
        val samples = mutableListOf<Double>()
        var attempts = 0
        var endpointServerError = false
        var nextFallback = 1

        val sampleCount = profile.latencySamples.coerceIn(1, 5)
        for (s in 0 until sampleCount) {
            val urlToUse = if (endpointServerError) {
                urls[nextFallback.coerceAtMost(urls.lastIndex)].also { nextFallback++ }
            } else {
                primaryUrl
            }
            attempts++
            try {
                val req = Request.Builder()
                    .url(urlToUse)
                    .header("User-Agent", "SubGuard/1.0")
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                val started = System.nanoTime()
                client.executeCancellable(req).use { resp ->
                    // 204 has an empty body by design; 2xx is the success signal.
                    readLimited(resp, 4096L)
                    val ms = (System.nanoTime() - started) / 1_000_000.0
                    if (resp.code in 200..299) {
                        samples.add(ms)
                    } else {
                        endpointServerError = true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                endpointServerError = true
            }
        }

        if (samples.isEmpty()) {
            return node.copy(
                status = NodeStatus.BRAINDEAD,
                verdict = NodeVerdict.CHOKED,
                failureStage = FailureStage.PROXY_PING,
                probeSuccessCount = 0,
                probeTotalCount = attempts,
                note = "no real HTTP response (timeout / DPI block)"
            ).withOperationalScore()
        }

        val minMs = samples.min()
        val maxMs = samples.max()
        val jitter = if (samples.size > 1) maxMs - minMs else 0.0
        val mean = samples.average()
        val passed = mean <= config.latencyLimitMs && jitter <= config.jitterLimitMs
        return if (passed) {
            node.copy(
                latencyMs = mean,
                jitterMs = jitter,
                status = NodeStatus.ALIVE,
                verdict = NodeVerdict.PENDING,
                failureStage = FailureStage.NONE,
                probeSuccessCount = samples.size,
                probeTotalCount = attempts,
                note = ""
            ).withOperationalScore()
        } else {
            node.copy(
                latencyMs = mean,
                jitterMs = jitter,
                status = NodeStatus.SLOW,
                verdict = NodeVerdict.UNSTABLE,
                failureStage = FailureStage.PROXY_PING,
                probeSuccessCount = samples.size,
                probeTotalCount = attempts,
                note = "ping ${mean.toInt()}ms / jitter ${jitter.toInt()}ms > limit"
            ).withOperationalScore()
        }
    }

    private suspend fun measureThroughput(node: ProxyNode, port: Int): ProxyNode {
        val throughputTimeoutMs = profile.payloadTimeoutMs.toLong().coerceIn(3000L, 20000L)
        // A read that makes no progress for this long is treated as a DPI
        // blackhole/stall instead of waiting for the full call timeout.
        val client = proxiedClient(port, throughputTimeoutMs, config.payloadStallTimeoutMs.toLong())
        var downBytes = 0L
        var downKbps: Double? = null
        var upBytes = 0L
        var upKbps: Double? = null
        val notes = mutableListOf<String>()

        val sep = if ('?' in config.downloadUrl) '&' else '?'
        val downUrl = "${config.downloadUrl}${sep}bytes=${profile.downloadBytes}"
        val maxRead = maxOf(4096L, profile.downloadBytes.toLong(), profile.minDownloadBytes.toLong())

        try {
            val req = Request.Builder()
                .url(downUrl)
                .header("User-Agent", "SubGuard/1.0")
                .header("Cache-Control", "no-cache")
                .get()
                .build()
            val started = System.nanoTime()
            client.executeCancellable(req).use { resp ->
                if (resp.code !in 200..299) {
                    notes.add("dl:HTTP${resp.code}")
                    return@use
                }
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
        val requiredDown = maxOf(
            profile.minDownloadBytes.toLong(),
            (profile.downloadBytes * 0.85).toLong()
        )
        if (downBytes < requiredDown || downRate < config.minThroughputKbps) {
            notes.add("dl=${downBytes}/${requiredDown}B (${"%.1f".format(downRate)}KB/s)")
            return node.copy(
                downloadBytes = downBytes,
                uploadBytes = 0L,
                downloadKbps = downKbps,
                uploadKbps = null,
                status = NodeStatus.BRAINDEAD,
                verdict = NodeVerdict.CHOKED,
                failureStage = FailureStage.PAYLOAD_DOWNLOAD,
                note = notes.joinToString(" ")
            ).withOperationalScore()
        }

        val prefix = "subguard-throughput-probe-".toByteArray(Charsets.US_ASCII)
        val payloadSize = maxOf(prefix.size, profile.uploadBytes)
        // Non-compressible random payload: a DPI/compression proxy cannot
        // shrink it and hide a throttled or blackholed upload.
        val payload = ByteArray(payloadSize)
        Random.Default.nextBytes(payload)
        prefix.copyInto(payload)

        try {
            val req = Request.Builder()
                .url(config.uploadUrl)
                .header("User-Agent", "SubGuard/1.0")
                .header("Cache-Control", "no-cache")
                .post(payload.toRequestBody("application/octet-stream".toMediaType()))
                .build()
            val started = System.nanoTime()
            client.executeCancellable(req).use { resp ->
                readLimited(resp, 4096L)
                val ms = (System.nanoTime() - started) / 1_000_000.0
                if (resp.code in 200..299) {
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

        val upRate = upKbps ?: 0.0
        val passed = upBytes >= profile.minUploadBytes && upRate >= config.minThroughputKbps
        return if (passed) {
            node.copy(
                downloadBytes = downBytes,
                uploadBytes = upBytes,
                downloadKbps = downKbps,
                uploadKbps = upKbps,
                status = NodeStatus.VERIFIED,
                verdict = NodeVerdict.OPERATIONAL,
                failureStage = FailureStage.NONE,
                note = ""
            ).withOperationalScore()
        } else {
            notes.add("ul=${upBytes}/${profile.minUploadBytes}B (${"%.1f".format(upRate)}KB/s)")
            node.copy(
                downloadBytes = downBytes,
                uploadBytes = upBytes,
                downloadKbps = downKbps,
                uploadKbps = upKbps,
                status = NodeStatus.BRAINDEAD,
                verdict = NodeVerdict.CHOKED,
                failureStage = FailureStage.PAYLOAD_UPLOAD,
                note = notes.joinToString(" ")
            ).withOperationalScore()
        }
    }
}
