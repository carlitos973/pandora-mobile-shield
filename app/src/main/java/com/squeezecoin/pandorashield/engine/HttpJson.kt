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
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun get(url: String, http: OkHttpClient = client, retries: Int = 3): HttpResult = withContext(Dispatchers.IO) {
        requestWithRetry(url, null, http, retries)
    }

    suspend fun post(url: String, body: String, http: OkHttpClient = client, retries: Int = 3): HttpResult = withContext(Dispatchers.IO) {
        requestWithRetry(url, body, http, retries)
    }

    private fun requestWithRetry(url: String, body: String?, http: OkHttpClient, retries: Int): HttpResult {
        var last = HttpResult(false, error = "no attempt", url = url)
        repeat(retries.coerceAtLeast(1)) { attempt ->
            last = request(url, body, http)
            if (last.ok) return last
            val retryable = last.status == null || last.status == 429 || (last.status ?: 0) >= 500
            if (!retryable || attempt == retries - 1) return last
            val wait = if (last.status == 429) 1_500L * (attempt + 1) else 400L * (attempt + 1)
            ShieldLog.w("Retry ${attempt + 1}/$retries for $url after ${last.error}")
            try {
                Thread.sleep(wait)
            } catch (_: InterruptedException) {
                return last
            }
        }
        return last
    }

    private fun request(url: String, body: String?, http: OkHttpClient): HttpResult {
        return try {
            val builder = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "PandoraMobileShield/1.1 (Android; +https://pandora.squeezecoinhq.com)")
            if (body != null) {
                builder.post(body.toRequestBody("application/json".toMediaType()))
            }
            http.newCall(builder.build()).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = "HTTP ${resp.code} from $url"
                    ShieldLog.w(err)
                    return HttpResult(false, resp.code, error = err, url = url)
                }
                val json = try {
                    JSONObject(text)
                } catch (e: Exception) {
                    val err = "Bad JSON from $url (${e.javaClass.simpleName})"
                    ShieldLog.e(err, e)
                    return HttpResult(false, resp.code, error = err, url = url)
                }
                HttpResult(true, resp.code, json, url = url)
            }
        } catch (e: Exception) {
            val err = "${e.javaClass.simpleName}: ${e.message ?: "network error"} ($url)"
            ShieldLog.e("Network failure $err", e)
            HttpResult(false, error = err, url = url)
        }
    }
}
