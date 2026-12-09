package com.example.core.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import com.example.model.EffectiveScanProfile
import com.example.model.NetworkHealth
import com.example.model.PreflightReport
import com.example.model.ScanConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/**
 * Fast, best-effort network probe that runs before a scan. It never throws:
 * a failed probe degrades to the default (manual) scan profile instead of
 * blocking the user.
 */
class PreflightAnalyzer(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(1800, TimeUnit.MILLISECONDS)
        .readTimeout(1800, TimeUnit.MILLISECONDS)
        .writeTimeout(1800, TimeUnit.MILLISECONDS)
        .callTimeout(2200, TimeUnit.MILLISECONDS)
        .followRedirects(true)
        .build()

    suspend fun analyze(): PreflightReport = withContext(Dispatchers.IO) {
        val network = readNetwork()
        val (egress, dns, baseline) = coroutineScope {
            val egressJob = async { runCatching { fetchEgress() }.getOrDefault(EgressInfo()) }
            val dnsJob = async { runCatching { probeDns() }.getOrDefault(DnsInfo()) }
            val baselineJob = async { runCatching { probeBaseline() }.getOrDefault(BaselineInfo()) }
            Triple(egressJob.await(), dnsJob.await(), baselineJob.await())
        }

        val health = when {
            network.vpnActive -> NetworkHealth.VPN_ACTIVE
            dns.poisoned || baseline.blocked -> NetworkHealth.RESTRICTED
            (baseline.rttMs ?: 0L) > 500L -> NetworkHealth.HIGH_LATENCY
            else -> NetworkHealth.CLEAN
        }

        val notes = buildList {
            if (network.vpnActive) {
                add("Another VPN/TUN is active; measured latency is tunneled and may be skewed.")
            }
            if (dns.poisoned) {
                add("DNS returned a private/bogon address or no answer; possible poisoning.")
            }
            if (baseline.blocked) {
                add("Direct TLS baseline failed; possible captive portal or DPI block.")
            }
            if ((baseline.rttMs ?: 0L) > 500L) {
                add("Direct baseline RTT is high (${baseline.rttMs}ms).")
            }
            if (egress.ip.isBlank()) {
                add("Egress IP/edge lookup was unavailable.")
            }
        }.joinToString(" ")

        PreflightReport(
            timestampMs = System.currentTimeMillis(),
            transport = network.transport,
            operatorName = network.operatorName,
            metered = network.metered,
            ipv4 = network.ipv4,
            ipv6 = network.ipv6,
            vpnActive = network.vpnActive,
            publicIp = egress.ip,
            colo = egress.colo,
            loc = egress.loc,
            dnsMs = dns.ms,
            dnsPoisoned = dns.poisoned,
            baselineRttMs = baseline.rttMs,
            tlsBlocked = baseline.blocked,
            health = health,
            notes = notes
        )
    }

    private fun readNetwork(): NetworkInfo {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val network = cm?.activeNetwork
        val caps = network?.let { cm?.getNetworkCapabilities(it) }
        val link = network?.let { cm?.getLinkProperties(it) }

        val transport = when {
            caps == null -> "UNKNOWN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "WIFI"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "CELLULAR"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ETHERNET"
            else -> "OTHER"
        }
        val vpnActive = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val metered = cm?.isActiveNetworkMetered ?: false
        val ipv4 = link?.linkAddresses?.any { it.address is Inet4Address } == true
        val ipv6 = link?.linkAddresses?.any { it.address is Inet6Address } == true

        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val operatorName = runCatching {
            tm?.networkOperatorName?.takeIf { it.isNotBlank() }
                ?: tm?.simOperatorName?.takeIf { it.isNotBlank() }
                ?: ""
        }.getOrDefault("")

        return NetworkInfo(
            transport = transport,
            operatorName = operatorName,
            metered = metered,
            ipv4 = ipv4,
            ipv6 = ipv6,
            vpnActive = vpnActive
        )
    }

    private fun fetchEgress(): EgressInfo {
        val traceUrls = listOf(
            "https://1.1.1.1/cdn-cgi/trace",
            "https://cloudflare.com/cdn-cgi/trace"
        )
        for (url in traceUrls) {
            val body = httpGet(url) ?: continue
            val map = body.lineSequence().mapNotNull { line ->
                val idx = line.indexOf('=')
                if (idx > 0) line.substring(0, idx) to line.substring(idx + 1) else null
            }.toMap()
            val ip = map["ip"].orEmpty()
            if (ip.isNotBlank()) {
                return EgressInfo(ip, map["colo"].orEmpty(), map["loc"].orEmpty())
            }
        }

        val json = httpGet("https://api.ipify.org?format=json")
        if (json != null) {
            val ip = Regex("\"ip\"\\s*:\\s*\"([^\"]+)\"").find(json)?.groupValues?.get(1)
            if (!ip.isNullOrBlank()) return EgressInfo(ip, "", "")
        }
        return EgressInfo()
    }

    private fun httpGet(url: String): String? = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "HybridScanner/1.0 (Android preflight)")
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
    }.getOrNull()

    private fun probeDns(): DnsInfo {
        val started = System.nanoTime()
        val addresses = runCatching {
            InetAddress.getAllByName("www.cloudflare.com")
        }.getOrDefault(emptyArray<InetAddress>())
        val ms = (System.nanoTime() - started) / 1_000_000
        val poisoned = addresses.isEmpty() || addresses.all { address ->
            address.isAnyLocalAddress ||
                address.isLoopbackAddress ||
                address.isSiteLocalAddress ||
                address.hostAddress?.startsWith("0.") == true
        }
        return DnsInfo(ms = ms, poisoned = poisoned)
    }

    private fun probeBaseline(): BaselineInfo {
        val urls = listOf(
            "https://www.gstatic.com/generate_204",
            "https://cp.cloudflare.com/"
        )
        for (url in urls) {
            val result = runCatching {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "HybridScanner/1.0 (Android baseline)")
                    .header("Cache-Control", "no-cache")
                    .get()
                    .build()
                val started = System.nanoTime()
                client.newCall(request).execute().use { response ->
                    if (response.code in 200..399) {
                        BaselineInfo(
                            rttMs = (System.nanoTime() - started) / 1_000_000,
                            blocked = false
                        )
                    } else {
                        null
                    }
                }
            }.getOrNull()
            if (result != null) return result
        }
        return BaselineInfo(rttMs = null, blocked = true)
    }

    companion object {
        fun calibrate(report: PreflightReport, config: ScanConfig): EffectiveScanProfile {
            if (!config.autoCalibrate) return EffectiveScanProfile.fromConfig(config)

            val wifi = report.transport == "WIFI" && !report.metered
            val severe = report.health == NetworkHealth.RESTRICTED ||
                report.health == NetworkHealth.HIGH_LATENCY
            val dataSaver = config.dataSaver

            val downloadBytes = when {
                dataSaver -> 16384
                wifi && !severe -> 65536
                else -> 32768
            }
            val uploadBytes = when {
                dataSaver -> 8192
                wifi && !severe -> 32768
                else -> 16384
            }
            val mode = when {
                dataSaver -> "DATA_SAVER"
                wifi && !severe -> "FAST_WIFI"
                severe -> "DPI_SAFE"
                else -> "CELLULAR"
            }

            return EffectiveScanProfile(
                mode = mode,
                tcpConcurrency = 160,
                latencyConcurrency = if (severe) 16 else 32,
                payloadConcurrency = if (severe) 8 else 16,
                xrayBatchSize = if (severe) 32 else 64,
                tcpTimeoutMs = when {
                    severe -> 4500
                    wifi -> 2500
                    else -> 3500
                },
                proxyTimeoutMs = when {
                    severe -> 6500
                    wifi -> 4000
                    else -> 5000
                },
                payloadTimeoutMs = when {
                    severe -> 9000
                    wifi -> 6000
                    else -> 7000
                },
                downloadBytes = downloadBytes,
                uploadBytes = uploadBytes,
                latencySamples = if (severe) 3 else 2,
                minDownloadBytes = maxOf(8192, downloadBytes * 3 / 4),
                minUploadBytes = maxOf(4096, uploadBytes * 3 / 4)
            )
        }
    }

    private data class NetworkInfo(
        val transport: String,
        val operatorName: String,
        val metered: Boolean,
        val ipv4: Boolean,
        val ipv6: Boolean,
        val vpnActive: Boolean
    )

    private data class EgressInfo(
        val ip: String = "",
        val colo: String = "",
        val loc: String = ""
    )

    private data class DnsInfo(
        val ms: Long? = null,
        val poisoned: Boolean = false
    )

    private data class BaselineInfo(
        val rttMs: Long? = null,
        val blocked: Boolean = false
    )
}
