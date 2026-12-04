package com.example.runtime

import com.example.logging.AppLogger
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.dnsoverhttps.DnsOverHttps

data class DnsResolutionOutcome(
  val hostname: String,
  val addresses: List<InetAddress>,
  val source: String,
  val durationMs: Long,
  val systemError: String? = null,
)

data class NetworkDiagnosticResult(
  val success: Boolean,
  val summary: String,
  val detail: String,
  val durationMs: Long,
)

/**
 * Custom OkHttp [Dns] that uses [systemDns] first and seamlessly falls back to DNS-over-HTTPS
 * (Cloudflare 1.1.1.1 and Google 8.8.8.8) if system DNS fails with [UnknownHostException] or
 * returns empty results.
 */
class ResilientDns(
  private val systemDns: Dns = Dns.SYSTEM,
  private val dohResolversProvider: () -> List<NamedDnsResolver> = { defaultDohResolvers() },
) : Dns {

  data class NamedDnsResolver(
    val label: String,
    val dns: Dns,
  )

  @Throws(UnknownHostException::class)
  override fun lookup(hostname: String): List<InetAddress> {
    return lookupDetailed(hostname).addresses
  }

  @Throws(UnknownHostException::class)
  fun lookupDetailed(hostname: String): DnsResolutionOutcome {
    val startMs = System.currentTimeMillis()
    var systemErrorMsg: String? = null

    try {
      val sysResult = systemDns.lookup(hostname)
      if (sysResult.isNotEmpty()) {
        return DnsResolutionOutcome(
          hostname = hostname,
          addresses = sysResult,
          source = "System DNS",
          durationMs = System.currentTimeMillis() - startMs,
        )
      }
      systemErrorMsg = "System DNS returned empty address list"
    } catch (t: Throwable) {
      systemErrorMsg = "${t::class.java.simpleName}: ${t.message ?: "lookup failed"}"
    }

    AppLogger.warn(
      "ResilientDns",
      "System DNS lookup failed for '$hostname' ($systemErrorMsg); attempting DoH fallback (1.1.1.1 / 8.8.8.8)",
    )

    val dohErrors = ArrayList<String>()
    val resolvers = dohResolversProvider()
    for (resolver in resolvers) {
      try {
        val ips = resolver.dns.lookup(hostname)
        if (ips.isNotEmpty()) {
          val elapsed = System.currentTimeMillis() - startMs
          AppLogger.info(
            "ResilientDns",
            "DoH [${resolver.label}] resolved '$hostname' -> ${ips.joinToString(",") { it.hostAddress.orEmpty() }} (${elapsed}ms)",
          )
          return DnsResolutionOutcome(
            hostname = hostname,
            addresses = ips,
            source = resolver.label,
            durationMs = elapsed,
            systemError = systemErrorMsg,
          )
        }
        dohErrors.add("${resolver.label}: empty result")
      } catch (t: Throwable) {
        dohErrors.add("${resolver.label}: ${t.message ?: t::class.java.simpleName}")
      }
    }

    val combined = "Unable to resolve host '$hostname' via System DNS ($systemErrorMsg) or DoH (${dohErrors.joinToString("; ")})"
    AppLogger.error("ResilientDns", combined)
    throw UnknownHostException(combined)
  }

  companion object {
    fun defaultDohResolvers(): List<NamedDnsResolver> {
      val bootstrapClient =
        OkHttpClient.Builder()
          .connectTimeout(10, TimeUnit.SECONDS)
          .readTimeout(10, TimeUnit.SECONDS)
          .callTimeout(15, TimeUnit.SECONDS)
          .build()

      val cloudflareDoh =
        DnsOverHttps.Builder()
          .client(bootstrapClient)
          .url("https://cloudflare-dns.com/dns-query".toHttpUrl())
          .bootstrapDnsHosts(
            InetAddress.getByName("1.1.1.1"),
            InetAddress.getByName("1.0.0.1"),
            InetAddress.getByName("2606:4700:4700::1111"),
            InetAddress.getByName("2606:4700:4700::1001"),
          )
          .build()

      val googleDoh =
        DnsOverHttps.Builder()
          .client(bootstrapClient)
          .url("https://dns.google/dns-query".toHttpUrl())
          .bootstrapDnsHosts(
            InetAddress.getByName("8.8.8.8"),
            InetAddress.getByName("8.8.4.4"),
            InetAddress.getByName("2001:4860:4860::8888"),
            InetAddress.getByName("2001:4860:4860::8844"),
          )
          .build()

      return listOf(
        NamedDnsResolver("Cloudflare DoH (1.1.1.1)", cloudflareDoh),
        NamedDnsResolver("Google DoH (8.8.8.8)", googleDoh),
      )
    }
  }
}

object ResilientHttp {
  val resilientDns: ResilientDns by lazy { ResilientDns() }

  val client: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .dns(resilientDns)
      .connectTimeout(30, TimeUnit.SECONDS)
      .readTimeout(90, TimeUnit.SECONDS)
      .writeTimeout(60, TimeUnit.SECONDS)
      .pingInterval(20, TimeUnit.SECONDS)
      .retryOnConnectionFailure(true)
      .followRedirects(true)
      .followSslRedirects(true)
      .build()
  }

  /**
   * Logs DNS readiness whenever PRoot runtime starts (for diagnosing network/DNS inside guest).
   */
  fun logRuntimeDnsCheck(configuredDnsServers: List<String>, hostname: String = "dl-cdn.alpinelinux.org") {
    val startMs = System.currentTimeMillis()
    runCatching {
      val outcome = resilientDns.lookupDetailed(hostname)
      val ips = outcome.addresses.take(3).joinToString(",") { it.hostAddress.orEmpty() }
      AppLogger.info(
        "PRootDNS",
        "DNS check OK ($hostname -> $ips via ${outcome.source}, ${outcome.durationMs}ms; guest nameservers=${configuredDnsServers.joinToString(",")})",
      )
    }.onFailure { err ->
      val elapsed = System.currentTimeMillis() - startMs
      AppLogger.warn(
        "PRootDNS",
        "DNS check FAILED for $hostname after ${elapsed}ms: ${err.message}; guest nameservers=${configuredDnsServers.joinToString(",")}",
      )
    }
  }

  /**
   * Resolves a mirror host (testing System DNS + DoH fallback) and fetches one small file over
   * HTTPS so the user can verify connectivity from Settings.
   */
  fun runNetworkDiagnosticTest(): NetworkDiagnosticResult {
    val startedAt = System.currentTimeMillis()
    val testUrls =
      listOf(
        "https://dl-cdn.alpinelinux.org/alpine/v3.20/releases/aarch64/latest-releases.yaml",
        "https://mirrors.edge.kernel.org/alpine/v3.20/releases/aarch64/latest-releases.yaml",
        "https://mirror.leaseweb.com/alpine/v3.20/releases/aarch64/latest-releases.yaml",
      )

    val report = StringBuilder()
    val primaryHost = "dl-cdn.alpinelinux.org"

    val dnsOutcome =
      try {
        resilientDns.lookupDetailed(primaryHost).also { res ->
          val ips = res.addresses.take(3).joinToString(", ") { it.hostAddress.orEmpty() }
          report.appendLine("DNS [$primaryHost]: OK via ${res.source} -> $ips (${res.durationMs}ms)")
          if (res.systemError != null) {
            report.appendLine("System DNS note: ${res.systemError}")
          }
        }
      } catch (t: Throwable) {
        report.appendLine("DNS [$primaryHost]: FAILED (${t.message})")
        null
      }

    var fetchedUrl: String? = null
    var httpCode: Int = -1
    var bytesRead = 0
    var fetchError: String? = null

    for (url in testUrls) {
      val req =
        Request.Builder()
          .url(url)
          .header("User-Agent", "YAS-NetworkTest/1.0")
          .build()
      try {
        client.newCall(req).execute().use { resp ->
          httpCode = resp.code
          if (resp.isSuccessful) {
            val bodyBytes = resp.body?.bytes() ?: ByteArray(0)
            bytesRead = bodyBytes.size
            fetchedUrl = url
            report.appendLine("HTTPS GET [$url]: HTTP $httpCode ($bytesRead bytes)")
            break
          } else {
            report.appendLine("HTTPS GET [$url]: HTTP $httpCode")
          }
        }
      } catch (t: Throwable) {
        fetchError = "${t::class.java.simpleName}: ${t.message}"
        report.appendLine("HTTPS GET [$url]: ERROR $fetchError")
      }
    }

    val totalMs = System.currentTimeMillis() - startedAt
    val success = fetchedUrl != null && httpCode in 200..299
    val summary =
      if (success) {
        val dnsSource = dnsOutcome?.source ?: "DNS resolved"
        "Network OK • $dnsSource • HTTP $httpCode (${bytesRead}B in ${totalMs}ms)"
      } else {
        "Network Check Failed (${fetchError ?: "HTTP $httpCode"}) in ${totalMs}ms"
      }

    if (success) {
      AppLogger.info("NetworkTest", "$summary\n${report.toString().trim()}")
    } else {
      AppLogger.error("NetworkTest", "$summary\n${report.toString().trim()}")
    }

    return NetworkDiagnosticResult(
      success = success,
      summary = summary,
      detail = report.toString().trim(),
      durationMs = totalMs,
    )
  }
}
