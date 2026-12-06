package com.example.model

import android.util.Base64
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.math.roundToInt

enum class NodeStatus(val label: String) {
    PENDING("pending"),
    ALIVE("alive"),
    VERIFIED("verified"),
    SLOW("slow"),
    BRAINDEAD("braindead"),
    DEAD("dead"),
    UNVERIFIED("unverified"),
    ERROR("error")
}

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
    val note: String = ""
) {
    val identity: String
        get() = uuid.ifEmpty { password }

    val signature: String by lazy {
        val payload = listOf(
            protocol,
            address.trim().lowercase().trimEnd('.'),
            port.toString(),
            identity,
            params["method"].orEmpty()
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(Charsets.UTF_8))
        digest.joinToString("") { "%02x".format(it) }.take(16)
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
