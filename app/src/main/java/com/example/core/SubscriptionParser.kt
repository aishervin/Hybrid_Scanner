package com.example.core

import android.util.Base64
import com.example.model.ProxyNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

object SubscriptionParser {
    private val SCHEMES = listOf("vmess://", "vless://", "trojan://", "trojan-go://", "ss://", "ssr://", "hysteria2://", "hy2://", "hysteria://")
    private val B64_REGEX = Regex("^[A-Za-z0-9+/_=-]{16,}$")
    private val URI_EXTRACT_REGEX = Regex("""(vmess|vless|hysteria2|hy2|trojan|trojan-go|ss|hysteria)://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
    private val PROXIES_HEADER_REGEX = Regex("""(?m)^\s*proxies\s*:""")

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun fixB64(value: String): String {
        val clean = value.trim().replace('-', '+').replace('_', '/')
        val pad = (4 - (clean.length % 4)) % 4
        return clean + "=".repeat(pad)
    }

    fun b64Decode(value: String): String {
        val bytes = Base64.decode(fixB64(value), Base64.DEFAULT)
        return String(bytes, Charsets.UTF_8)
    }

    fun looksLikeB64(value: String): Boolean {
        val trimmed = value.trim()
        return B64_REGEX.matches(trimmed) && SCHEMES.none { trimmed.startsWith(it, ignoreCase = true) }
    }

    fun isUrl(value: String): Boolean {
        val t = value.trim().lowercase()
        return t.startsWith("http://") || t.startsWith("https://")
    }

    fun splitHostPort(value: String): Pair<String, Int>? {
        val s = value.trim()
        val host: String
        val rest: String
        if (s.startsWith("[")) {
            val end = s.indexOf(']')
            if (end == -1) return null
            host = s.substring(1, end)
            rest = s.substring(end + 1).removePrefix(":")
        } else {
            val colonCount = s.count { it == ':' }
            if (colonCount >= 2) {
                host = s
                rest = ""
            } else {
                val idx = s.indexOf(':')
                if (idx == -1) {
                    host = s
                    rest = ""
                } else {
                    host = s.substring(0, idx)
                    rest = s.substring(idx + 1)
                }
            }
        }
        if (host.isBlank()) return null
        val port = (rest.ifBlank { "80" }).toIntOrNull() ?: return null
        if (port !in 1..65535) return null
        return host to port
    }

    private fun decodeUrlPart(value: String): String {
        return try {
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")
        } catch (_: Exception) {
            value
        }
    }

    private fun parseQuery(query: String?): Map<String, String> {
        if (query.isNullOrBlank()) return emptyMap()
        val out = linkedMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isBlank()) continue
            val idx = pair.indexOf('=')
            val key = decodeUrlPart(if (idx >= 0) pair.substring(0, idx) else pair)
            val valStr = if (idx >= 0) decodeUrlPart(pair.substring(idx + 1)) else ""
            if (key.isNotEmpty() && !out.containsKey(key)) {
                out[key] = valStr
            }
        }
        return out
    }

    private fun streamParams(q: Map<String, String>): MutableMap<String, String> {
        var security = (q["security"] ?: q["tls"] ?: "none").lowercase()
        if (security in setOf("auto", "1", "true", "yes")) security = "tls"
        return mutableMapOf(
            "network" to (q["type"] ?: q["network"] ?: q["mode"] ?: "raw").lowercase(),
            "security" to security,
            "host" to (q["host"] ?: q["Host"] ?: ""),
            "path" to (q["path"] ?: ""),
            "sni" to (q["sni"] ?: q["serverName"] ?: q["servername"] ?: ""),
            "fp" to (q["fp"] ?: ""),
            "alpn" to (q["alpn"] ?: ""),
            "pbk" to (q["pbk"] ?: ""),
            "sid" to (q["sid"] ?: ""),
            "spx" to (q["spx"] ?: ""),
            "flow" to (q["flow"] ?: ""),
            "header" to (q["headerType"] ?: q["header"] ?: ""),
            "serviceName" to (q["serviceName"] ?: q["service-name"] ?: ""),
            "quicSecurity" to (q["quicSecurity"] ?: ""),
            "key" to (q["key"] ?: ""),
            "aid" to (q["aid"] ?: "0")
        )
    }

    fun parseUri(uriInput: String, source: String = ""): ProxyNode? {
        val uri = uriInput.trim()
        val low = uri.lowercase()
        return try {
            when {
                low.startsWith("vmess://") -> parseVmess(uri, source)
                low.startsWith("vless://") -> parseUserInfoUri(uri, "vless", source)
                low.startsWith("trojan://") -> parseUserInfoUri(uri, "trojan", source)
                low.startsWith("trojan-go://") -> parseUserInfoUri(
                    "trojan://" + uri.substringAfter("://"),
                    "trojan",
                    source
                )
                low.startsWith("ss://") -> parseShadowsocks(uri, source)
                low.startsWith("hysteria2://") || low.startsWith("hy2://") ->
                    parseGenericUri(uri, "hysteria2", source)
                low.startsWith("hysteria://") ->
                    parseGenericUri(uri, "hysteria", source)
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseVmess(uri: String, source: String): ProxyNode? {
        val payload = uri.substring("vmess://".length)
        val text = runCatching { b64Decode(payload).trim() }.getOrNull() ?: return null
        if (SCHEMES.any { text.startsWith(it, ignoreCase = true) }) {
            return parseUri(text, source)
        }
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return null
        val address = (obj.optString("add").ifBlank { obj.optString("address") }).trim()
        val port = obj.opt("port")?.toString()?.toIntOrNull()
            ?: obj.opt("p")?.toString()?.toIntOrNull() ?: 80
        if (address.isBlank() || port !in 1..65535) return null
        val uuid = obj.optString("id").ifBlank { obj.optString("uuid") }
        if (uuid.isBlank()) return null

        val tlsVal = obj.opt("tls")?.toString()?.lowercase() ?: ""
        val sec = when (tlsVal) {
            "reality" -> "reality"
            "tls", "1", "true" -> "tls"
            else -> "none"
        }
        val q = mapOf(
            "type" to (obj.optString("net").ifBlank { "raw" }),
            "security" to sec,
            "host" to obj.optString("host"),
            "path" to obj.optString("path"),
            "headerType" to obj.optString("type"),
            "sni" to obj.optString("sni"),
            "alpn" to obj.optString("alpn"),
            "fp" to obj.optString("fp"),
            "aid" to (obj.opt("aid")?.toString() ?: "0")
        )
        val params = streamParams(q)
        val scy = obj.optString("scy")
        if (scy.isNotBlank()) params["scy"] = scy

        val name = obj.optString("ps").ifBlank { obj.optString("name").ifBlank { "vmess-$address" } }
        val node = ProxyNode(
            protocol = "vmess",
            name = name,
            address = address,
            port = port,
            uuid = uuid,
            params = params,
            raw = uri,
            source = source
        )
        return node.copy(score = scoreNode(node))
    }

    private fun parseUserInfoUri(uri: String, protocol: String, source: String): ProxyNode? {
        val afterScheme = uri.substringAfter("://")
        val fragment = if ('#' in afterScheme) decodeUrlPart(afterScheme.substringAfter('#')) else ""
        val withoutFrag = afterScheme.substringBefore('#')
        val query = if ('?' in withoutFrag) withoutFrag.substringAfter('?') else ""
        val authority = withoutFrag.substringBefore('?')
        if ('@' !in authority) return null
        val userInfo = decodeUrlPart(authority.substringBeforeLast('@'))
        if (userInfo.isBlank()) return null
        val hostPortStr = authority.substringAfterLast('@').trimEnd('/')
        val (host, port) = splitHostPort(hostPortStr) ?: return null

        val q = parseQuery(query)
        val params = streamParams(q)
        if (protocol == "vless") {
            params["encryption"] = q["encryption"] ?: "none"
            if (!q["pbk"].isNullOrBlank()) params["security"] = "reality"
        } else if (protocol == "trojan") {
            if (params["security"] == "none" && !q.containsKey("security") && !q.containsKey("tls")) {
                params["security"] = "tls"
            }
        }
        val node = ProxyNode(
            protocol = protocol,
            name = fragment.ifBlank { "$protocol-$host" },
            address = host,
            port = port,
            uuid = if (protocol == "vless") userInfo else "",
            password = if (protocol == "trojan") userInfo else "",
            params = params,
            raw = uri,
            source = source
        )
        return node.copy(score = scoreNode(node))
    }

    private fun parseGenericUri(uri: String, protocol: String, source: String): ProxyNode? {
        val afterScheme = uri.substringAfter("://")
        val fragment = if ('#' in afterScheme) decodeUrlPart(afterScheme.substringAfter('#')) else ""
        val withoutFrag = afterScheme.substringBefore('#')
        val query = if ('?' in withoutFrag) withoutFrag.substringAfter('?') else ""
        val authority = withoutFrag.substringBefore('?')
        val userInfo = if ('@' in authority) decodeUrlPart(authority.substringBeforeLast('@')) else ""
        val hostPortStr = authority.substringAfterLast('@').trimEnd('/')
        val (host, port) = splitHostPort(hostPortStr) ?: return null
        val q = parseQuery(query)
        val params = streamParams(q)
        val node = ProxyNode(
            protocol = protocol,
            name = fragment.ifBlank { "$protocol-$host" },
            address = host,
            port = port,
            password = userInfo,
            params = params,
            raw = uri,
            source = source
        )
        return node.copy(score = scoreNode(node))
    }

    private fun parseShadowsocks(uri: String, source: String): ProxyNode? {
        var body = uri.substring("ss://".length)
        var fragment = ""
        if ('#' in body) {
            fragment = decodeUrlPart(body.substringAfter('#'))
            body = body.substringBefore('#')
        }
        var query = ""
        if ('?' in body) {
            query = body.substringAfter('?')
            body = body.substringBefore('?')
        }
        val cred: String
        val hostPort: String
        if ('@' in body) {
            val userInfo = body.substringBeforeLast('@')
            hostPort = body.substringAfterLast('@')
            cred = if (looksLikeB64(userInfo)) {
                runCatching { b64Decode(userInfo) }.getOrElse { decodeUrlPart(userInfo) }
            } else {
                decodeUrlPart(userInfo)
            }
        } else {
            val decoded = runCatching { b64Decode(body) }.getOrNull() ?: return null
            if ('@' !in decoded) return null
            cred = decoded.substringBeforeLast('@')
            hostPort = decoded.substringAfterLast('@')
        }
        if (':' !in cred) return null
        val method = cred.substringBefore(':').trim()
        val password = cred.substringAfter(':')
        val (host, port) = splitHostPort(hostPort.trimEnd('/')) ?: return null
        val params = streamParams(parseQuery(query))
        params["method"] = method
        if (query.isNotBlank()) params["plugin"] = query
        val node = ProxyNode(
            protocol = "shadowsocks",
            name = fragment.ifBlank { "ss-$host" },
            address = host,
            port = port,
            password = password,
            params = params,
            raw = uri,
            source = source
        )
        return node.copy(score = scoreNode(node))
    }

    fun scoreNode(node: ProxyNode): Int {
        var score = 50
        when (node.protocol) {
            "vless" -> score += 25
            "hysteria2" -> score += 20
            "trojan" -> score += 15
            "vmess" -> score += 10
        }
        when (node.security) {
            "reality" -> score += 30
            "tls", "xtls" -> score += 20
        }
        val net = node.displayTransport
        if (net in setOf("grpc", "xhttp", "splithttp", "ws")) score += 15
        if (node.port in setOf(443, 8443, 2053, 2083)) score += 15
        return score
    }

    fun applyRemark(uri: String, remarkTag: String): String {
        return try {
            if (uri.startsWith("vmess://", ignoreCase = true)) {
                val b64 = uri.substring(8)
                val obj = JSONObject(b64Decode(b64))
                obj.put("ps", remarkTag)
                val encoded = Base64.encodeToString(
                    obj.toString().toByteArray(Charsets.UTF_8),
                    Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
                )
                "vmess://$encoded"
            } else {
                val base = uri.substringBefore('#')
                val encodedRemark = URLEncoder.encode(remarkTag, "UTF-8").replace("+", "%20")
                "$base#$encodedRemark"
            }
        } catch (_: Exception) {
            uri
        }
    }

    private fun nodeFromJsonObject(obj: JSONObject, source: String): ProxyNode? {
        if (obj.has("settings") && obj.optJSONObject("settings") != null) {
            return nodeFromXrayOutbound(obj, source)
        }
        var proto = (obj.optString("type").ifBlank { obj.optString("protocol") }).lowercase()
        proto = when (proto) {
            "ss", "ssr" -> "shadowsocks"
            "trojan-go" -> "trojan"
            "hy2" -> "hysteria2"
            else -> proto
        }
        if (proto !in setOf("vmess", "vless", "trojan", "shadowsocks", "hysteria2", "hysteria")) return null
        val address = (obj.optString("server").ifBlank {
            obj.optString("address").ifBlank { obj.optString("add") }
        }).trim()
        val port = obj.opt("port")?.toString()?.toIntOrNull() ?: 80
        if (address.isBlank() || port !in 1..65535) return null
        val uuid = obj.optString("uuid").ifBlank { obj.optString("id") }
        val password = obj.optString("password")
        val tlsRaw = obj.opt("tls")?.toString()?.lowercase() ?: ""
        val sec = if (obj.optBoolean("reality", false)) {
            "reality"
        } else if (tlsRaw in setOf("true", "tls", "1")) {
            "tls"
        } else {
            "none"
        }
        val alpn = when (val a = obj.opt("alpn")) {
            is JSONArray -> (0 until a.length()).joinToString(",") { a.optString(it) }
            else -> a?.toString() ?: ""
        }
        val q = mapOf(
            "type" to (obj.optString("network").ifBlank { obj.optString("net").ifBlank { "raw" } }),
            "security" to sec,
            "host" to (obj.optString("host").ifBlank { obj.optString("obfs-host") }),
            "path" to obj.optString("path"),
            "headerType" to (obj.optString("header").ifBlank { obj.optString("obfs") }),
            "sni" to (obj.optString("servername").ifBlank { obj.optString("sni") }),
            "fp" to (obj.optString("fingerprint").ifBlank { obj.optString("fp") }),
            "alpn" to alpn,
            "pbk" to obj.optString("pbk"),
            "sid" to obj.optString("sid"),
            "spx" to (obj.optString("spider-x").ifBlank { obj.optString("spx") }),
            "flow" to obj.optString("flow"),
            "serviceName" to obj.optString("serviceName"),
            "aid" to (obj.opt("alterId")?.toString() ?: obj.opt("aid")?.toString() ?: "0")
        )
        val params = streamParams(q)
        if (proto == "trojan" && params["security"] == "none" && !obj.has("tls") && !obj.has("security")) {
            params["security"] = "tls"
        }
        if (proto == "shadowsocks") {
            params["method"] = obj.optString("cipher").ifBlank { obj.optString("method").ifBlank { "aes-128-gcm" } }
        }
        val name = obj.optString("name").ifBlank { obj.optString("ps").ifBlank { "$proto-$address" } }
        val node = ProxyNode(
            protocol = proto,
            name = name,
            address = address,
            port = port,
            uuid = uuid,
            password = password,
            params = params,
            source = source
        )
        return node.copy(score = scoreNode(node))
    }

    private fun nodeFromXrayOutbound(obj: JSONObject, source: String): ProxyNode? {
        val proto = obj.optString("protocol").lowercase()
        val settings = obj.optJSONObject("settings") ?: return null
        val stream = obj.optJSONObject("streamSettings") ?: JSONObject()
        val net = stream.optString("network", "raw")
        val sec = stream.optString("security", "none")
        val tag = obj.optString("tag")
        val map = JSONObject().apply {
            put("type", proto)
            put("network", net)
            put("tls", sec == "tls")
            put("reality", sec == "reality")
            put("name", tag.ifBlank { proto })
        }
        when (proto) {
            "vmess", "vless" -> {
                val vnext = settings.optJSONArray("vnext")?.optJSONObject(0) ?: return null
                val user = vnext.optJSONArray("users")?.optJSONObject(0) ?: return null
                map.put("server", vnext.optString("address"))
                map.put("port", vnext.optInt("port", 443))
                map.put("uuid", user.optString("id"))
                map.put("flow", user.optString("flow"))
            }
            "trojan" -> {
                val srv = settings.optJSONArray("servers")?.optJSONObject(0) ?: return null
                map.put("server", srv.optString("address"))
                map.put("port", srv.optInt("port", 443))
                map.put("password", srv.optString("password"))
                map.put("tls", true)
            }
            "shadowsocks" -> {
                val srv = settings.optJSONArray("servers")?.optJSONObject(0) ?: return null
                map.put("type", "ss")
                map.put("server", srv.optString("address"))
                map.put("port", srv.optInt("port", 443))
                map.put("password", srv.optString("password"))
                map.put("cipher", srv.optString("method"))
            }
            else -> return null
        }
        return nodeFromJsonObject(map, source)
    }

    private fun parseClashYaml(text: String, source: String): List<ProxyNode> {
        val proxies = mutableListOf<MutableMap<String, String>>()
        var current: MutableMap<String, String>? = null
        var inProxies = false
        for (rawLine in text.lines()) {
            val line = rawLine.trimEnd()
            val stripped = line.trim()
            if (stripped.isEmpty() || stripped.startsWith("#")) continue
            val indent = line.length - line.trimStart().length
            if (stripped.startsWith("proxies:")) {
                inProxies = true
                current = null
                continue
            }
            if (!inProxies) continue
            if (indent == 0 && !stripped.startsWith("-")) {
                current?.let { proxies.add(it) }
                current = null
                inProxies = false
                continue
            }
            if (stripped.startsWith("- ")) {
                current?.let { proxies.add(it) }
                current = mutableMapOf()
                val rest = stripped.substring(2).trim()
                if (':' in rest) {
                    val k = rest.substringBefore(':').trim()
                    val v = rest.substringAfter(':').trim().trim('"', '\'')
                    current[k] = v
                }
            } else if (current != null && ':' in stripped) {
                val k = stripped.substringBefore(':').trim()
                val v = stripped.substringAfter(':').trim().trim('"', '\'')
                current[k] = v
            }
        }
        current?.let { proxies.add(it) }

        return proxies.mapNotNull { map ->
            val obj = JSONObject()
            for ((k, v) in map) obj.put(k, v)
            nodeFromJsonObject(obj, source)
        }
    }

    fun parseSubscription(text: String, source: String = "", depth: Int = 0): List<ProxyNode> {
        if (depth > 4 || text.isBlank()) return emptyList()
        val trimmed = text.trim().trim('\uFEFF', ' ', '\t', '\r', '\n')

        if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
            val objects = mutableListOf<JSONObject>()
            if (trimmed.startsWith("[")) {
                runCatching { JSONArray(trimmed) }.getOrNull()?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { objects.add(it) }
                    }
                }
            } else {
                runCatching { JSONObject(trimmed) }.getOrNull()?.let { root ->
                    for (key in listOf("proxies", "outbounds", "nodes", "links")) {
                        val arr = root.optJSONArray(key) ?: continue
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.let { objects.add(it) }
                        }
                    }
                    if (objects.isEmpty() && root.has("protocol")) objects.add(root)
                }
            }
            val parsed = objects.mapNotNull { nodeFromJsonObject(it, source) }
            if (parsed.isNotEmpty()) return parsed
        }

        if (PROXIES_HEADER_REGEX.containsMatchIn(trimmed)) {
            val yamlNodes = parseClashYaml(trimmed, source)
            if (yamlNodes.isNotEmpty()) return yamlNodes
        }

        // Fast line-by-line URI parsing avoids costly multi-megabyte regex scans on Main/Default threads
        val lines = trimmed.lines()
        val fastUriNodes = ArrayList<ProxyNode>()
        val nonUriLines = ArrayList<String>()
        val seenRawUris = HashSet<String>()

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val low = line.lowercase()
            if (SCHEMES.any { low.startsWith(it) } && !line.contains(' ') && !line.contains('\t')) {
                if (seenRawUris.add(line)) {
                    parseUri(line, source)?.let { fastUriNodes.add(it) }
                }
            } else if ("://" in line) {
                var matchedInLine = false
                for (m in URI_EXTRACT_REGEX.findAll(line)) {
                    val uriVal = m.value.trim()
                    if (seenRawUris.add(uriVal)) {
                        parseUri(uriVal, source)?.let {
                            fastUriNodes.add(it)
                            matchedInLine = true
                        }
                    }
                }
                if (!matchedInLine) nonUriLines.add(line)
            } else {
                nonUriLines.add(line)
            }
        }
        val candidates = if (nonUriLines.size > 1) nonUriLines else listOf(trimmed)
        val decodedNodes = mutableListOf<ProxyNode>()
        for (line in candidates) {
            if (!looksLikeB64(line)) continue
            val decoded = runCatching { b64Decode(line) }.getOrNull() ?: continue
            if (decoded.isNotBlank() && decoded != line) {
                decodedNodes.addAll(parseSubscription(decoded, source, depth + 1))
            }
        }

        // Mixed subscriptions sometimes contain plain URIs followed by a
        // Base64 block. Keep both instead of returning early on the URIs.
        return (fastUriNodes + decodedNodes).distinctBy { it.signature }
    }

    suspend fun fetchUrl(url: String, timeoutSec: Double = 12.0): String = withContext(Dispatchers.IO) {
        val client = if (timeoutSec == 12.0) httpClient else httpClient.newBuilder()
            .callTimeout((timeoutSec * 1000).toLong(), TimeUnit.MILLISECONDS)
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SubGuard/1.0 (Android; HybridScanner)")
            .header("Accept", "*/*")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val body = resp.body ?: return@use ""
            // Guard against multi-dozen-megabyte anomalous payloads stalling mobile memory
            val bytes = body.source().use { src ->
                val buffer = okio.Buffer()
                var total = 0L
                val maxBytes = 6L * 1024L * 1024L
                while (total < maxBytes) {
                    val read = src.read(buffer, 16384L)
                    if (read == -1L) break
                    total += read
                }
                buffer.readUtf8()
            }
            bytes
        }
    }

    data class ExtractionSummary(
        val extractedUris: List<String>,
        val nodes: List<ProxyNode>,
        val rawDiscoveredCount: Int,
        val filterDrops: Int
    )

    suspend fun extractAndScore(
        rawInput: String,
        allowedProtocols: Set<String>,
        allowedTransports: Set<String>,
        remarkTag: String,
        maxOutput: Int,
        onLog: (String, com.example.model.LogLevel) -> Unit,
        onProgress: (Float, String) -> Unit
    ): ExtractionSummary = withContext(Dispatchers.Default) {
        val trimmed = rawInput.trim()
        val targetUrls: List<String>
        val inlineNodes = if (trimmed.isNotEmpty()) {
            val tokens = trimmed.split(Regex("[\\s\\n]+")).filter { it.isNotBlank() }
            targetUrls = tokens.filter { isUrl(it) }
            val rawNonUrlText = trimmed.lines()
                .filterNot { isUrl(it.trim()) }
                .joinToString("\n")
            if (rawNonUrlText.isNotBlank()) parseSubscription(rawNonUrlText, "raw-input") else emptyList()
        } else {
            onLog("No input detected. Injecting default high-tier pool (${DefaultSources.URLS.size} sources).", com.example.model.LogLevel.SCAN)
            targetUrls = DefaultSources.URLS
            emptyList()
        }

        val fetchedNodeLists: List<List<ProxyNode>> = if (targetUrls.isNotEmpty()) {
            onLog("Initiating parallel fetch for ${targetUrls.size} sources...", com.example.model.LogLevel.SCAN)
            val sem = Semaphore(24)
            val doneCount = AtomicInteger(0)
            coroutineScope {
                targetUrls.map { url ->
                    async(Dispatchers.IO) {
                        sem.withPermit {
                            coroutineContext.ensureActive()
                            try {
                                val body = fetchUrl(url, 4.5)
                                val nodesFromSource = parseSubscription(body, url)
                                val shortName = runCatching { URI(url).path.substringAfterLast('/').ifBlank { url } }
                                    .getOrDefault(url).take(24)
                                onLog(
                                    "Downloaded: $shortName (${"%.1f".format(body.length / 1024.0)}kb · ${nodesFromSource.size})",
                                    com.example.model.LogLevel.OK
                                )
                                nodesFromSource
                            } catch (_: Exception) {
                                onLog("Failed to route to: ${url.take(64)}", com.example.model.LogLevel.ERROR)
                                emptyList()
                            } finally {
                                val finished = doneCount.incrementAndGet()
                                val pct = 0.08f + (finished.toFloat() / targetUrls.size) * 0.54f
                                onProgress(pct, "GATHERING PAYLOADS ($finished/${targetUrls.size})")
                            }
                        }
                    }
                }.awaitAll()
            }
        } else {
            emptyList()
        }

        coroutineContext.ensureActive()
        onProgress(0.68f, "EXTRACTING MATRICES")
        onLog("Decrypting & indexing V2Ray URIs...", com.example.model.LogLevel.SCAN)

        val totalParsedCount = inlineNodes.size + fetchedNodeLists.sumOf { it.size }
        onLog("Discovered $totalParsedCount raw config sequences.", com.example.model.LogLevel.INFO)

        onProgress(0.82f, "ANALYZING & SCORING")
        val uniqueMap = LinkedHashMap<String, ProxyNode>()
        var filterDrops = 0
        var processed = 0

        suspend fun processChunk(list: List<ProxyNode>) {
            for (node in list) {
                processed++
                if ((processed and 2047) == 0) {
                    coroutineContext.ensureActive()
                }
                val protoKey = if (node.protocol == "shadowsocks") "ss" else node.protocol
                if (protoKey !in allowedProtocols && node.protocol !in allowedProtocols) {
                    filterDrops++
                    continue
                }
                val netKey = node.displayTransport
                val secKey = node.security
                val transportMatches = (netKey in allowedTransports) ||
                    (secKey == "tls" && "tls" in allowedTransports) ||
                    (secKey == "reality" && ("tls" in allowedTransports || "tcp" in allowedTransports))
                if (!transportMatches) {
                    filterDrops++
                    continue
                }
                val key = "${node.protocol}|${node.address}|${node.port}|${node.identity}"
                val existing = uniqueMap[key]
                if (existing == null || node.score > existing.score) {
                    uniqueMap[key] = node
                }
            }
        }

        processChunk(inlineNodes)
        for (list in fetchedNodeLists) {
            processChunk(list)
        }

        if (filterDrops > 0) {
            onLog("Dropped $filterDrops configs based on filter constraints.", com.example.model.LogLevel.INFO)
        }

        coroutineContext.ensureActive()
        onProgress(0.94f, "FINALIZING OUTPUT")
        val effectiveRemark = remarkTag.ifBlank { "☬SHΞN™" }
        val sorted = uniqueMap.values
            .sortedByDescending { it.score }
            .take(maxOutput.coerceIn(1, 20000))
            .map { node ->
                val rawUri = applyRemark(node.exportUri(), effectiveRemark)
                node.copy(name = effectiveRemark, raw = rawUri)
            }

        ExtractionSummary(
            extractedUris = sorted.map { it.raw },
            nodes = sorted,
            rawDiscoveredCount = totalParsedCount,
            filterDrops = filterDrops
        )
    }

    suspend fun ingestInputs(inputs: List<String>, httpTimeoutSec: Double): List<ProxyNode> = withContext(Dispatchers.Default) {
        coroutineScope {
            val results = inputs.map { item ->
                async(Dispatchers.IO) {
                    val trimmed = item.trim()
                    if (trimmed.isEmpty()) return@async emptyList()
                    val source = trimmed.take(120)
                    if (isUrl(trimmed)) {
                        runCatching {
                            val body = fetchUrl(trimmed, httpTimeoutSec)
                            parseSubscription(body, source)
                        }.getOrDefault(emptyList())
                    } else {
                        parseSubscription(trimmed, source)
                    }
                }
            }.awaitAll()
            results.flatten()
        }
    }
}
