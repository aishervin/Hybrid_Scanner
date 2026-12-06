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

    /**
     * Reads one atomic snapshot. Falls back to the legacy individual keys so
     * existing installations keep their settings after the upgrade.
     */
    fun loadSession(): PersistedSession {
        val raw = prefs.getString(KEY_SESSION, null)
        if (raw != null) {
            return runCatching { json.decodeFromString<PersistedSession>(raw) }
                .getOrDefault(PersistedSession())
        }
        return PersistedSession(
            remark = prefs.getString(KEY_REMARK, DefaultSources.DEFAULT_REMARK)
                ?: DefaultSources.DEFAULT_REMARK,
            maxOutput = prefs.getInt(KEY_MAX_OUTPUT, DefaultSources.DEFAULT_MAX_OUTPUT),
            selectedProtocols = prefs.getStringSet(KEY_PROTOCOLS, setOf("vless"))?.toList()
                ?: listOf("vless"),
            selectedTransports = prefs.getStringSet(
                KEY_TRANSPORTS,
                setOf("ws", "grpc", "tcp", "tls")
            )?.toList() ?: listOf("ws", "grpc", "tcp", "tls"),
            scanConfig = runCatching {
                prefs.getString(KEY_SCAN_CONFIG, null)?.let {
                    json.decodeFromString<ScanConfig>(it)
                }
            }.getOrNull() ?: ScanConfig()
        )
    }

    /**
     * @param immediate true uses commit() so the data is on disk before the
     * process can be killed; false uses apply() for high frequency writes
     * (typing) and is flushed by [persistNow] on stop.
     */
    fun saveSession(session: PersistedSession, immediate: Boolean) {
        val editor = prefs.edit().putString(KEY_SESSION, json.encodeToString(session))
        if (immediate) editor.commit() else editor.apply()
    }

    // --- legacy accessors kept for compatibility / migration ----------------

    fun loadScanConfig(): ScanConfig = loadSession().scanConfig

    fun saveScanConfig(config: ScanConfig) {
        prefs.edit().putString(KEY_SCAN_CONFIG, json.encodeToString(config)).commit()
    }

    fun loadRemark(): String = loadSession().remark

    fun saveRemark(remark: String) {
        prefs.edit().putString(KEY_REMARK, remark).commit()
    }

    fun loadMaxOutput(): Int = loadSession().maxOutput

    fun saveMaxOutput(maxOutput: Int) {
        prefs.edit().putInt(KEY_MAX_OUTPUT, maxOutput).commit()
    }

    fun loadSelectedProtocols(): Set<String> = loadSession().selectedProtocols.toSet()

    fun saveSelectedProtocols(protocols: Set<String>) {
        prefs.edit().putStringSet(KEY_PROTOCOLS, protocols).commit()
    }

    fun loadSelectedTransports(): Set<String> = loadSession().selectedTransports.toSet()

    fun saveSelectedTransports(transports: Set<String>) {
        prefs.edit().putStringSet(KEY_TRANSPORTS, transports).commit()
    }

    fun saveLocalExport(content: String): String {
        val dir = File(context.filesDir, "subguard").apply { mkdirs() }
        val file = File(dir, "export.txt")
        file.writeText(content, Charsets.UTF_8)
        return file.absolutePath
    }

    companion object {
        private const val KEY_SESSION = "session_v2"
        private const val KEY_SCAN_CONFIG = "scan_config"
        private const val KEY_REMARK = "remark"
        private const val KEY_MAX_OUTPUT = "max_output"
        private const val KEY_PROTOCOLS = "protocols"
        private const val KEY_TRANSPORTS = "transports"
    }
}
