package com.example.core

import com.example.model.ProxyNode
import org.json.JSONArray
import org.json.JSONObject

object XrayConfigBuilder {

    private val UUID_REGEX = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    private val HEX_REGEX = Regex("^[0-9a-fA-F]*$")
    private val SUPPORTED_SS_METHODS = setOf(
        "aes-128-gcm",
        "aes-256-gcm",
        "chacha20-poly1305",
        "chacha20-ietf-poly1305",
        "xchacha20-poly1305",
        "xchacha20-ietf-poly1305",
        "2022-blake3-aes-128-gcm",
        "2022-blake3-aes-256-gcm",
        "2022-blake3-chacha20-poly1305",
        "none",
        "plain"
    )
    private val REALITY_SUPPORTED_NETWORKS = setOf("raw", "h2", "grpc", "xhttp", "splithttp", "httpupgrade")

    /**
     * Pre-validates a node before handing a batch to Xray-core so malformed
     * scraped configs never force slow batch bisection restarts.
     */
    fun validateForXray(node: ProxyNode): String? {
        if (node.address.isBlank() || node.port !in 1..65535) {
            return "invalid host/port"
        }
        when (node.protocol) {
            "vless", "vmess" -> {
                if (!UUID_REGEX.matches(node.uuid.trim())) {
                    return "invalid UUID"
                }
            }
            "trojan" -> {
                if (node.password.isBlank()) {
                    return "empty trojan password"
                }
            }
            "shadowsocks" -> {
                if (node.password.isBlank()) {
                    return "empty shadowsocks password"
                }
                val method = (node.params["method"] ?: "aes-128-gcm").lowercase().trim()
                if (method !in SUPPORTED_SS_METHODS) {
                    return "unsupported SS cipher ($method)"
                }
            }
            else -> return "${node.protocol} unsupported by Xray"
        }

        if (node.security == "reality") {
            val pbk = node.params["pbk"]?.trim().orEmpty()
            if (pbk.isBlank()) {
                return "reality missing pbk"
            }
            val sid = node.params["sid"]?.trim().orEmpty()
            if (sid.length > 16 || sid.length % 2 != 0 || !HEX_REGEX.matches(sid)) {
                return "reality invalid shortId"
            }
            if (node.network !in REALITY_SUPPORTED_NETWORKS) {
                return "reality unsupported on ${node.displayTransport}"
            }
        }
        return null
    }

    fun streamSettings(node: ProxyNode, allowLegacyTlsInsecure: Boolean): JSONObject {
        val p = node.params
        val net = when (node.network) {
            "raw", "ws", "h2", "grpc", "quic", "kcp", "httpupgrade", "splithttp", "xhttp" -> node.network
            else -> "raw"
        }
        val sec = when (node.security) {
            "tls", "reality" -> node.security
            else -> "none"
        }
        val stream = JSONObject().apply {
            put("network", net)
            put("security", sec)
        }
        val sni = p["sni"]?.takeIf { it.isNotBlank() } ?: node.address
        val fp = p["fp"]?.takeIf { it.isNotBlank() } ?: ""
        val alpnList = (p["alpn"] ?: "").split(',').map { it.trim() }.filter { it.isNotEmpty() }

        if (sec == "tls") {
            val tls = JSONObject().apply {
                put("serverName", sni)
                if (allowLegacyTlsInsecure) {
                    put("allowInsecure", true)
                }
                if (fp.isNotEmpty()) put("fingerprint", fp)
                if (alpnList.isNotEmpty()) put("alpn", JSONArray(alpnList))
            }
            stream.put("tlsSettings", tls)
        } else if (sec == "reality") {
            val reality = JSONObject().apply {
                put("serverName", sni)
                put("publicKey", p["pbk"]?.trim() ?: "")
                put("shortId", p["sid"]?.trim() ?: "")
                put("spiderX", p["spx"]?.takeIf { it.isNotBlank() } ?: "/")
                put("fingerprint", fp.ifEmpty { "chrome" })
            }
            stream.put("realitySettings", reality)
        }

        val header = (p["header"] ?: "").lowercase()
        when (net) {
            "raw" -> {
                if (header.isNotEmpty() && header != "none") {
                    stream.put("tcpSettings", JSONObject().apply {
                        put("header", JSONObject().apply {
                            put("type", header)
                            put("request", JSONObject().apply {
                                put("version", "1.1")
                                put("method", "GET")
                                put("path", JSONArray(listOf("/")))
                                put("headers", JSONObject().apply {
                                    put("Host", JSONArray(listOf("www.cloudflare.com")))
                                    put("User-Agent", JSONArray(listOf("Mozilla/5.0 (Linux; Android)")))
                                    put("Accept", JSONArray(listOf("*/*")))
                                })
                            })
                        })
                    })
                }
            }

            "ws" -> {
                stream.put("wsSettings", JSONObject().apply {
                    put("path", p["path"]?.takeIf { it.isNotBlank() } ?: "/")
                    put("headers", JSONObject().apply {
                        put("Host", p["host"]?.takeIf { it.isNotBlank() } ?: sni)
                    })
                })
            }

            "httpupgrade" -> {
                stream.put("httpupgradeSettings", JSONObject().apply {
                    put("path", p["path"]?.takeIf { it.isNotBlank() } ?: "/")
                    put("host", p["host"]?.takeIf { it.isNotBlank() } ?: sni)
                })
            }

            "splithttp", "xhttp" -> {
                stream.put("xhttpSettings", JSONObject().apply {
                    put("path", p["path"]?.takeIf { it.isNotBlank() } ?: "/")
                    put("host", p["host"]?.takeIf { it.isNotBlank() } ?: sni)
                })
            }

            "h2" -> {
                stream.put("httpSettings", JSONObject().apply {
                    put("host", JSONArray(listOf(p["host"]?.takeIf { it.isNotBlank() } ?: sni)))
                    put("path", p["path"]?.takeIf { it.isNotBlank() } ?: "/")
                })
            }

            "grpc" -> {
                stream.put("grpcSettings", JSONObject().apply {
                    put("serviceName", p["serviceName"] ?: "")
                    put("multiMode", false)
                })
            }

            "quic" -> {
                stream.put("quicSettings", JSONObject().apply {
                    put("security", p["quicSecurity"]?.takeIf { it.isNotBlank() } ?: "none")
                    put("key", p["key"] ?: "")
                    put("header", JSONObject().apply {
                        put("type", header.ifEmpty { "none" })
                    })
                })
            }

            "kcp" -> {
                stream.put("kcpSettings", JSONObject().apply {
                    put("mtu", 1350)
                    put("tti", 50)
                    put("uplinkCapacity", 12)
                    put("downlinkCapacity", 100)
                    put("congestion", false)
                    put("readBufferSize", 1)
                    put("writeBufferSize", 1)
                    put("header", JSONObject().apply {
                        put("type", header.ifEmpty { "none" })
                    })
                })
            }
        }
        return stream
    }

    fun buildOutbound(node: ProxyNode, tag: String, allowLegacyTlsInsecure: Boolean): JSONObject {
        val out = JSONObject().apply {
            put("tag", tag)
            put("protocol", node.protocol)
            put("streamSettings", streamSettings(node, allowLegacyTlsInsecure))
        }
        when (node.protocol) {
            "vmess" -> {
                val scy = node.params["scy"]?.takeIf { it.isNotBlank() } ?: "auto"
                out.put("settings", JSONObject().apply {
                    put("vnext", JSONArray().put(JSONObject().apply {
                        put("address", node.address)
                        put("port", node.port)
                        put("users", JSONArray().put(JSONObject().apply {
                            put("id", node.uuid.trim())
                            put("alterId", node.params["aid"]?.toIntOrNull() ?: 0)
                            put("security", scy)
                        }))
                    }))
                })
            }

            "vless" -> {
                val rawFlow = node.params["flow"] ?: ""
                val flow = if (rawFlow.startsWith("xtls-")) rawFlow else ""
                out.put("settings", JSONObject().apply {
                    put("vnext", JSONArray().put(JSONObject().apply {
                        put("address", node.address)
                        put("port", node.port)
                        put("users", JSONArray().put(JSONObject().apply {
                            put("id", node.uuid.trim())
                            put("encryption", node.params["encryption"]?.takeIf { it.isNotBlank() } ?: "none")
                            put("flow", flow)
                        }))
                    }))
                })
            }

            "trojan" -> {
                out.put("settings", JSONObject().apply {
                    put("servers", JSONArray().put(JSONObject().apply {
                        put("address", node.address)
                        put("port", node.port)
                        put("password", node.password)
                        put("email", "probe@subguard.local")
                    }))
                })
            }

            "shadowsocks" -> {
                out.put("settings", JSONObject().apply {
                    put("servers", JSONArray().put(JSONObject().apply {
                        put("address", node.address)
                        put("port", node.port)
                        put("method", node.params["method"]?.takeIf { it.isNotBlank() } ?: "aes-128-gcm")
                        put("password", node.password)
                    }))
                })
            }
        }
        return out
    }

    fun buildConfig(
        nodes: List<ProxyNode>,
        ports: List<Int>,
        allowLegacyTlsInsecure: Boolean
    ): String {
        val inbounds = JSONArray()
        val outbounds = JSONArray()
        val rules = JSONArray()
        for ((node, port) in nodes.zip(ports)) {
            val sig = node.signature
            inbounds.put(JSONObject().apply {
                put("tag", "in-$sig")
                put("listen", "127.0.0.1")
                put("port", port)
                put("protocol", "http")
                put("settings", JSONObject().apply {
                    put("auth", "noauth")
                    put("udp", false)
                    put("allowTransparent", false)
                })
            })
            outbounds.put(buildOutbound(node, "out-$sig", allowLegacyTlsInsecure))
            rules.put(JSONObject().apply {
                put("type", "field")
                put("inboundTag", JSONArray().put("in-$sig"))
                put("outboundTag", "out-$sig")
            })
        }
        outbounds.put(JSONObject().apply {
            put("tag", "direct")
            put("protocol", "freedom")
            put("settings", JSONObject())
        })
        outbounds.put(JSONObject().apply {
            put("tag", "block")
            put("protocol", "blackhole")
            put("settings", JSONObject())
        })
        return JSONObject().apply {
            put("log", JSONObject().apply { put("loglevel", "none") })
            put("inbounds", inbounds)
            put("outbounds", outbounds)
            put("routing", JSONObject().apply {
                put("domainStrategy", "AsIs")
                put("rules", rules)
            })
        }.toString()
    }
}
