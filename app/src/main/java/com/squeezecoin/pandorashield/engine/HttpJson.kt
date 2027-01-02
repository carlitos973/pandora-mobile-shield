package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class HttpResult(
    val ok: Boolean,
    val status: Int? = null,
    val json: JSONObject? = null,
    val error: String? = null,
    val url: String,
)

object HttpJson {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
        .followRedirects(true)
        .build()

    suspend fun get(url: String, http: OkHttpClient = client, retries: Int = 2): HttpResult = withContext(Dispatchers.IO) {
        requestWithRetry(url, null, http, retries)
    }

    suspend fun post(url: String, body: String, http: OkHttpClient = client, retries: Int = 1): HttpResult = withContext(Dispatchers.IO) {
        requestWithRetry(url, body, http, retries)
    }

    suspend fun postCapped(url: String, body: String, maxBytes: Int, retries: Int = 1): HttpResult = withContext(Dispatchers.IO) {
        requestWithRetry(url, body, client, retries, maxBytes)
    }

    private fun requestWithRetry(url: String, body: String?, http: OkHttpClient, retries: Int, maxBytes: Int = Int.MAX_VALUE): HttpResult {
        var last = HttpResult(false, error = "no attempt", url = url)
        repeat(retries.coerceAtLeast(1)) { attempt ->
            last = request(url, body, http, maxBytes)
            if (last.ok) return last
            val retryable = last.status == null || last.status == 429 || last.status == 403 || (last.status ?: 0) >= 500
            if (!retryable || attempt == retries - 1) return last
            val base = if (last.status == 429 || last.status == 403) 800L else 400L
            val wait = base * (1L shl attempt) + (Math.random() * 350).toLong()
            ShieldLog.w("Retry ${attempt + 1}/$retries for $url after ${last.error}")
            try {
                Thread.sleep(wait)
            } catch (_: InterruptedException) {
                return last
            }
        }
        return last
    }

    private fun request(url: String, body: String?, http: OkHttpClient, maxBytes: Int = Int.MAX_VALUE): HttpResult {
        return try {
            val builder = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "PandoraMobileShield/1.1 (Android; +https://pandora.squeezecoinhq.com)")
            if (body != null) {
                builder.post(body.toRequestBody("application/json".toMediaType()))
            }
            val call = http.newCall(builder.build())
            val watchdog = Thread {
                try {
                    Thread.sleep(8_000)
                    call.cancel()
                } catch (_: InterruptedException) {
                }
            }
            watchdog.isDaemon = true
            watchdog.start()
            try {
                call.execute().use { resp ->
                    val text = readCapped(resp.body, maxBytes) ?: return HttpResult(
                        false,
                        resp.code,
                        error = "Response larger than $maxBytes bytes from $url",
                        url = url,
                    )
                    if (!resp.isSuccessful) {
                        val err = "HTTP ${resp.code} from ${url.substringBefore('?')}"
                        ShieldLog.w(err)
                        return HttpResult(false, resp.code, error = err, url = url)
                    }
                    val json = try {
                        JSONObject(text)
                    } catch (e: Exception) {
                        val err = "Bad JSON from ${url.substringBefore('?')} (${e.javaClass.simpleName})"
                        ShieldLog.e(err, e)
                        return HttpResult(false, resp.code, error = err, url = url)
                    }
                    HttpResult(true, resp.code, json, url = url)
                }
            } finally {
                watchdog.interrupt()
            }
        } catch (e: Exception) {
            val err = "${e.javaClass.simpleName}: ${e.message ?: "network error"} (${url.substringBefore('?')})"
            ShieldLog.e("Network failure $err", e)
            HttpResult(false, error = err, url = url)
        }
    }

    private fun readCapped(body: okhttp3.ResponseBody?, maxBytes: Int): String? {
        if (body == null) return ""
        if (maxBytes == Int.MAX_VALUE) return body.string()
        val source = body.source()
        val buffer = okio.Buffer()
        var total = 0L
        while (true) {
            val read = source.read(buffer, 8192)
            if (read == -1L) break
            total += read
            if (total > maxBytes) return null
        }
        return buffer.readUtf8()
    }
}
