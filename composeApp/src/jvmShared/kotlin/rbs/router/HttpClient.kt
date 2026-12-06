package rbs.router

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

internal object LanTls {
    val socketFactory: SSLSocketFactory by lazy {
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(trustAll), null) }.socketFactory
    }
}

data class HttpResponse(
    val code: Int,
    val headers: Map<String, List<String>>,
    val body: String,
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.firstOrNull()
}

class LanHttpClient(
    private val host: String,
    private val port: Int,
    private val connectTimeoutMs: Int = 2_500,
    private val readTimeoutMs: Int = 10_000,
    private val scheme: String = "http",
) {
    private val cookies = LinkedHashMap<String, String>()

    fun clearCookies() {
        synchronized(cookies) { cookies.clear() }
    }

    fun setCookie(name: String, value: String) {
        if (name.isBlank() || value.isBlank()) return
        synchronized(cookies) { cookies[name.trim()] = value.trim() }
    }

    suspend fun get(path: String, headers: Map<String, String> = emptyMap()): HttpResponse =
        request("GET", path, null, null, headers)

    suspend fun post(
        path: String,
        body: String,
        contentType: String = "application/x-www-form-urlencoded; charset=UTF-8",
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse = request("POST", path, body, contentType, headers)

    private suspend fun request(
        method: String,
        path: String,
        body: String?,
        contentType: String?,
        headers: Map<String, String>,
    ): HttpResponse = withContext(Dispatchers.IO) {
        if (port !in 1..65535) throw IOException("Invalid HTTP port")
        val resolved = LanAddress.resolvePrivateLanAddress(host)
        val cleanHost = resolved.hostAddress ?: host.trim()
        val authority = if (':' in cleanHost) "[$cleanHost]" else cleanHost
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        val url = URI("$scheme://$authority:$port$normalizedPath").toURL()
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            useCaches = false
            if (this is HttpsURLConnection) {
                sslSocketFactory = LanTls.socketFactory
                hostnameVerifier = HostnameVerifier { _, _ -> true }
            }
            setRequestProperty("Host", if (port == 80 || port == 443) host.trim() else "${host.trim()}:$port")
            setRequestProperty("Accept", "*/*")
            synchronized(cookies) {
                if (cookies.isNotEmpty()) {
                    setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
                }
            }
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            if (body != null) {
                doOutput = true
                if (contentType != null) setRequestProperty("Content-Type", contentType)
                val bytes = body.encodeToByteArray()
                setFixedLengthStreamingMode(bytes.size)
                outputStream.use { it.write(bytes) }
            }
        }
        try {
            val code = conn.responseCode
            val respHeaders = LinkedHashMap<String, List<String>>()
            conn.headerFields.forEach { (k, v) ->
                if (k != null && v != null) respHeaders[k] = v
            }
            respHeaders.entries
                .filter { it.key.equals("Set-Cookie", ignoreCase = true) }
                .flatMap { it.value }
                .forEach { rawCookie ->
                    val pair = rawCookie.substringBefore(';').trim()
                    val eq = pair.indexOf('=')
                    if (eq > 0) {
                        val name = pair.substring(0, eq).trim()
                        val value = pair.substring(eq + 1).trim()
                        synchronized(cookies) {
                            if (value.equals("deleted", ignoreCase = true) || value.isEmpty()) {
                                cookies.remove(name)
                            } else {
                                cookies[name] = value
                            }
                        }
                    }
                }
            val stream = if (code >= 400) conn.errorStream ?: conn.inputStream else conn.inputStream
            val text = stream?.use { readCapped(it) }.orEmpty()
            HttpResponse(code, respHeaders, text)
        } finally {
            conn.disconnect()
        }
    }

    private fun readCapped(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n > MAX_HTTP_BYTES - out.size()) {
                throw IOException("Router HTTP response exceeded $MAX_HTTP_BYTES bytes")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray().decodeToString()
    }

    companion object {
        private const val MAX_HTTP_BYTES = 1 * 1024 * 1024
    }
}
