package com.example.core

import android.util.Base64
import com.example.model.NodeStatus
import com.example.model.ProxyNode

object SubscriptionExporter {
    enum class Format { RAW, BASE64 }

    fun exportVerified(nodes: List<ProxyNode>, format: Format = Format.RAW): String {
        val uris = LinkedHashSet<String>()
        for (node in nodes) {
            if (node.status == NodeStatus.VERIFIED) {
                val uri = node.exportUri()
                if (uri.isNotBlank()) uris.add(uri)
            }
        }
        val text = uris.joinToString("\n")
        return when (format) {
            Format.RAW -> text
            Format.BASE64 -> Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
    }

    fun exportUris(uris: List<String>, format: Format = Format.RAW): String {
        val text = uris.filter { it.isNotBlank() }.distinct().joinToString("\n")
        return when (format) {
            Format.RAW -> text
            Format.BASE64 -> Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }
    }
}
