package com.example.data

import android.content.Context
import com.example.core.DefaultSources
import com.example.model.ScanConfig
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class ConfigPreferences(private val context: Context) {
    private val prefs = context.getSharedPreferences("subguard_prefs", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun loadScanConfig(): ScanConfig {
        val raw = prefs.getString(KEY_SCAN_CONFIG, null) ?: return ScanConfig()
        return runCatching { json.decodeFromString<ScanConfig>(raw) }.getOrDefault(ScanConfig())
    }

    fun saveScanConfig(config: ScanConfig) {
        prefs.edit().putString(KEY_SCAN_CONFIG, json.encodeToString(config)).apply()
    }

    fun loadRemark(): String = prefs.getString(KEY_REMARK, DefaultSources.DEFAULT_REMARK)
        ?: DefaultSources.DEFAULT_REMARK

    fun saveRemark(remark: String) {
        prefs.edit().putString(KEY_REMARK, remark).apply()
    }

    fun loadMaxOutput(): Int = prefs.getInt(KEY_MAX_OUTPUT, DefaultSources.DEFAULT_MAX_OUTPUT)

    fun saveMaxOutput(maxOutput: Int) {
        prefs.edit().putInt(KEY_MAX_OUTPUT, maxOutput).apply()
    }

    fun loadSelectedProtocols(): Set<String> =
        prefs.getStringSet(KEY_PROTOCOLS, setOf("vless")) ?: setOf("vless")

    fun saveSelectedProtocols(protocols: Set<String>) {
        prefs.edit().putStringSet(KEY_PROTOCOLS, protocols).apply()
    }

    fun loadSelectedTransports(): Set<String> =
        prefs.getStringSet(KEY_TRANSPORTS, setOf("ws", "grpc", "tcp", "tls"))
            ?: setOf("ws", "grpc", "tcp", "tls")

    fun saveSelectedTransports(transports: Set<String>) {
        prefs.edit().putStringSet(KEY_TRANSPORTS, transports).apply()
    }

    fun saveLocalExport(content: String): String {
        val dir = File(context.filesDir, "subguard").apply { mkdirs() }
        val file = File(dir, "export.txt")
        file.writeText(content, Charsets.UTF_8)
        return file.absolutePath
    }

    companion object {
        private const val KEY_SCAN_CONFIG = "scan_config"
        private const val KEY_REMARK = "remark"
        private const val KEY_MAX_OUTPUT = "max_output"
        private const val KEY_PROTOCOLS = "protocols"
        private const val KEY_TRANSPORTS = "transports"
    }
}
