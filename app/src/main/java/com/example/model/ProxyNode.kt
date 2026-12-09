package com.example.model

import android.util.Base64
import kotlinx.serialization.Serializable
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.math.roundToInt

@Serializable
enum class NodeStatus(val label: String) {
    PENDING("pending"),
    ALIVE("ping ok"),
    VERIFIED("verified"),
    SLOW("slow"),
    BRAINDEAD("failed"),
    DEAD("dead"),
    UNVERIFIED("unverified"),
    ERROR("error")
}

@Serializable
data class ProxyNode(
    val protocol: String,
    val name: String,
    val address: String,
    val port: Int,
    val uuid: String = "",
    val password: String = "",
    val params: Map<String, String> = emptyMap(),
    val raw: String = "",
    val source: String = "",
    val score: Int = 50,
    val tcpOk: Boolean = false,
    val tcpMs: Double? = null,
    val latencyMs: Double? = null,
    val jitterMs: Double? = null,
    val downloadKbps: Double? = null,
    val uploadKbps: Double? = null,
    val downloadBytes: Long = 0L,
    val uploadBytes: Long = 0L,
    val status: NodeStatus = NodeStatus.PENDING,
    val note: String = "",
    val verdict: NodeVerdict = NodeVerdict.PENDING,
    val failureStage: FailureStage = FailureStage.NONE,
    val browserCheckPassed: Boolean = false,
    val probeSuccessCount: Int = 0,
    val probeTotalCount: Int = 0,
    val totalElapsedMs: Long = 0L,
    val operationalScore: Int = 0
) {
    val identity: String
        get() = uuid.ifEmpty { password }

    val failureReason: String
        get() = note

    /** Old persisted sessions have no verdict, so derive one from status/stage. */
    val effectiveVerdict: NodeVerdict
        get() = when {
            verdict != NodeVerdict.PENDING -> verdict
            status == NodeStatus.VERIFIED -> NodeVerdict.OPERATIONAL
            status == NodeStatus.SLOW -> NodeVerdict.UNSTABLE
            status == NodeStatus.DEAD -> NodeVerdict.DEAD
            status == NodeStatus.BRAINDEAD -> when (failureStage) {
                FailureStage.PAYLOAD_DOWNLOAD,
                FailureStage.PAYLOAD_UPLOAD,
                FailureStage.BROWSER_CHECK,
                FailureStage.PROXY_PING -> NodeVerdict.CHOKED
                else -> NodeVerdict.DEAD
            }
            else -> NodeVerdict.PENDING
        }

    /** 0..100 score from the spec, capped per verdict. */
    fun computeOperationalScore(): Int {
        if (effectiveVerdict == NodeVerdict.DEAD || effectiveVerdict == NodeVerdict.PENDING) return 0
        var score = 100.0
        val ping = latencyMs ?: 2000.0
        score -= ((ping - 150.0) / 15.0).coerceIn(0.0, 30.0)
        score -= ((jitterMs ?: 0.0) / 5.0).coerceIn(0.0, 25.0)
        val down = downloadKbps ?: 0.0
        if (down < 300.0) score -= ((300.0 - down) / 15.0).coerceIn(0.0, 20.0)
        val up = uploadKbps ?: 0.0
        if (up < 150.0) score -= ((150.0 - up) / 10.0).coerceIn(0.0, 15.0)
        val raw = score.roundToInt().coerceIn(0, 100)
        return when (effectiveVerdict) {
            NodeVerdict.OPERATIONAL -> raw.coerceIn(60, 100)
            NodeVerdict.UNSTABLE -> raw.coerceIn(35, 59)
            NodeVerdict.CHOKED -> raw.coerceIn(5, 34)
            NodeVerdict.DEAD -> 0
            NodeVerdict.PENDING -> raw
        }
    }

    fun withOperationalScore(): ProxyNode {
        val resolvedVerdict = effectiveVerdict
        val base = copy(verdict = resolvedVerdict)
        return base.copy(operationalScore = base.computeOperationalScore())
    }

    @kotlinx.serialization.Transient
    private var cachedSignature: String? = null

    val signature: String
        get() {
            cachedSignature?.let { return it }
            val payload = listOf(
                protocol,
                address.trim().lowercase().trimEnd('.'),
                port.toString(),
                identity,
                params["method"].orEmpty()
            ).joinToString("|")
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(payload.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }.take(16)
            cachedSignature = hex
            return hex
        }

    val security: String
        get() = (params["security"] ?: "none").lowercase()

    val network: String
        get() {
            val net = (params["network"] ?: params["type"] ?: "raw").lowercase()
            return when (net) {
                "tcp" -> "raw"
                "http" -> "h2"
                else -> net
            }
        }

    val displayTransport: String
        get() {
            val net = (params["network"] ?: params["type"] ?: "tcp").lowercase()
            return if (net == "raw") "tcp" else net
        }

    val displayAddress: String
        get() = if (":" in address && !address.startsWith("[")) {
            "[$address]:$port"
        } else {
            "$address:$port"
        }

    val qualityScore: Double
        get() {
            if (status != NodeStatus.VERIFIED) return -1.0
            if (operationalScore > 0) return operationalScore.toDouble()
            val down = downloadKbps ?: 0.0
            val up = uploadKbps ?: 0.0
            val ping = (latencyMs ?: 2000.0).coerceAtLeast(10.0)
            val jitter = jitterMs ?: 0.0
            return (down * 2.0 + up) - (ping * 0.15) - (jitter * 0.1)
        }

    fun exportUri(): String {
        if (raw.startsWith("vmess://", ignoreCase = true) ||
            raw.startsWith("vless://", ignoreCase = true) ||
            raw.startsWith("trojan://", ignoreCase = true) ||
            raw.startsWith("ss://", ignoreCase = true) ||
            raw.startsWith("hysteria2://", ignoreCase = true) ||
            raw.startsWith("hy2://", ignoreCase = true) ||
            raw.startsWith("hysteria://", ignoreCase = true)
        ) {
            return raw
        }
        return when (protocol) {
            "vmess" -> {
                val obj = JSONObject().apply {
                    put("v", "2")
                    put("ps", name)
                    put("add", address)
                    put("port", port.toString())
                    put("id", uuid)
                    put("aid", (params["aid"]?.toIntOrNull() ?: 0))
                    put("net", params["network"] ?: params["type"] ?: "raw")
                    put("type", params["header"] ?: "none")
                    put("host", params["host"] ?: "")
                    put("path", params["path"] ?: "")
                    val sec = params["security"]
                    put("tls", if (sec == "tls" || sec == "reality") sec else "")
                    params["sni"]?.takeIf { it.isNotBlank() }?.let { put("sni", it) }
                    params["scy"]?.takeIf { it.isNotBlank() }?.let { put("scy", it) }
                }
                val encoded = Base64.encodeToString(
                    obj.toString().toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP
                )
                "vmess://$encoded"
            }

            "vless", "trojan" -> {
                val userInfoRaw = if (protocol == "vless") uuid else password
                val userInfo = urlEncode(userInfoRaw)
                val keyMap = listOf(
                    "network" to "type",
                    "security" to "security",
                    "sni" to "sni",
                    "host" to "host",
                    "path" to "path",
                    "flow" to "flow",
                    "pbk" to "pbk",
                    "sid" to "sid",
                    "spx" to "spx",
                    "fp" to "fp",
                    "alpn" to "alpn",
                    "serviceName" to "serviceName",
                    "header" to "headerType"
                )
                val queryPairs = mutableListOf<String>()
                for ((src, dst) in keyMap) {
                    val v = params[src]
                    if (!v.isNullOrBlank() && v != "none" && v != "raw") {
                        queryPairs += "${urlEncode(dst)}=${urlEncode(v)}"
                    }
                }
                val host = if (":" in address && !address.startsWith("[")) "[$address]" else address
                val query = if (queryPairs.isNotEmpty()) "?" + queryPairs.joinToString("&") else ""
                val frag = if (name.isNotBlank()) "#" + urlEncode(name) else ""
                "$protocol://$userInfo@$host:$port$query$frag"
            }

            "shadowsocks", "ss" -> {
                val method = params["method"] ?: "aes-128-gcm"
                val cred = Base64.encodeToString(
                    "$method:$password".toByteArray(Charsets.UTF_8),
                    Base64.NO_WRAP
                )
                val host = if (":" in address && !address.startsWith("[")) "[$address]" else address
                val frag = if (name.isNotBlank()) "#" + urlEncode(name) else ""
                "ss://$cred@$host:$port$frag"
            }

            else -> raw
        }
    }

    companion object {
        val XRAY_SUPPORTED_PROTOCOLS = setOf("vmess", "vless", "trojan", "shadowsocks")

        private fun urlEncode(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }
}

fun Double?.formatMs(): String = if (this == null) "—" else "${this.roundToInt()}ms"

fun Double?.formatKbps(): String = if (this == null) "—" else "%.1fKB/s".format(this)
