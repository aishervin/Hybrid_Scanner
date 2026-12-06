package com.example.core

import com.example.model.ProxyNode

object NodeDeduplicator {
    data class DedupeResult(
        val unique: List<ProxyNode>,
        val duplicatesRemoved: Int
    )

    fun dedupe(nodes: List<ProxyNode>): DedupeResult {
        val seen = LinkedHashMap<String, ProxyNode>()
        var duplicates = 0
        for (node in nodes) {
            val sig = node.signature
            val existing = seen[sig]
            if (existing != null) {
                duplicates++
                val betterName = if (existing.name.isBlank() || existing.name.startsWith("node-")) {
                    node.name
                } else {
                    existing.name
                }
                val betterRaw = existing.raw.ifBlank { node.raw }
                val betterScore = maxOf(existing.score, node.score)
                if (betterName != existing.name || betterRaw != existing.raw || betterScore != existing.score) {
                    seen[sig] = existing.copy(
                        name = betterName,
                        raw = betterRaw,
                        score = betterScore
                    )
                }
            } else {
                seen[sig] = node
            }
        }
        return DedupeResult(seen.values.toList(), duplicates)
    }
}
