package com.example.data

import android.content.Context
import com.example.core.DefaultSources
import com.example.model.ScanConfig
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class ConfigPreferences(private val context: Context) {

    private val prefs = context.getSharedPreferences("subguard_prefs", Context.MODE_PRIVATE)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }
    private val fileLock = Any()

    private val sessionFile: File
        get() = File(File(context.filesDir, "subguard").apply { mkdirs() }, "session_v3.json")

    fun loadSession(): PersistedSession {
        synchronized(fileLock) {
            val file = sessionFile
            if (file.exists()) {
                runCatching {
                    return json.decodeFromString<PersistedSession>(file.readText(Charsets.UTF_8))
                }
            }
        }

        // Fallback / one-time migration from SharedPreferences session_v2
        val raw = prefs.getString(KEY_SESSION_V2, null)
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
     * Atomically writes the full session snapshot to disk via temp file + rename
     * so large node lists never bloat SharedPreferences or corrupt on kill.
     */
    fun saveSession(session: PersistedSession, immediate: Boolean) {
        val encoded = json.encodeToString(session)
        synchronized(fileLock) {
            runCatching {
                val target = sessionFile
                val tmp = File(target.parentFile, "session_v3.tmp")
                tmp.writeText(encoded, Charsets.UTF_8)
                if (!tmp.renameTo(target)) {
                    target.writeText(encoded, Charsets.UTF_8)
                    tmp.delete()
                }
            }
        }
        // Keep lightweight user preferences mirrored in SharedPreferences too.
        val editor = prefs.edit()
            .putString(KEY_REMARK, session.remark)
            .putInt(KEY_MAX_OUTPUT, session.maxOutput)
            .putStringSet(KEY_PROTOCOLS, session.selectedProtocols.toSet())
            .putStringSet(KEY_TRANSPORTS, session.selectedTransports.toSet())
            .putString(KEY_SCAN_CONFIG, json.encodeToString(session.scanConfig))
        if (immediate) editor.commit() else editor.apply()
    }

    fun clearSessionFile() {
        synchronized(fileLock) {
            runCatching {
                if (sessionFile.exists()) sessionFile.delete()
            }
        }
    }

    fun saveLocalExport(content: String): String {
        val dir = File(context.filesDir, "subguard").apply { mkdirs() }
        val file = File(dir, "export.txt")
        file.writeText(content, Charsets.UTF_8)
        return file.absolutePath
    }

    companion object {
        private const val KEY_SESSION_V2 = "session_v2"
        private const val KEY_SCAN_CONFIG = "scan_config"
        private const val KEY_REMARK = "remark"
        private const val KEY_MAX_OUTPUT = "max_output"
        private const val KEY_PROTOCOLS = "protocols"
        private const val KEY_TRANSPORTS = "transports"
    }
}
