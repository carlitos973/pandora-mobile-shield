package com.squeezecoin.pandorashield.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

data class XMedia(
    val url: String,
    val altText: String?,
)

data class XAuthor(
    val handle: String,
    val displayName: String,
    val joined: String?,
    val ageDays: Int?,
    val followers: Int?,
    val following: Int?,
    val avatarUrl: String?,
    val bio: String,
)

data class XPost(
    val url: String,
    val id: String?,
    val text: String,
    val author: XAuthor,
    val media: List<XMedia>,
    val links: List<String>,
    val mentions: List<String>,
    val replyingTo: String?,
    val profileOnly: Boolean = false,
)

data class XFetch(
    val post: XPost?,
    val failed: Boolean,
    val detail: String,
    val source: String,
)

interface XPostClient {
    suspend fun fetchPost(handle: String?, statusId: String): XFetch
    suspend fun fetchProfile(handle: String): XFetch
}

object XUrl {
    private val STATUS = Regex(
        """(?i)https?://(?:www\.)?(?:x|twitter|mobile\.twitter)\.com/(?:([A-Za-z0-9_]{1,15})/status|i(?:/web)?/status)/(\d+)""",
    )
    private val PROFILE = Regex(
        """(?i)https?://(?:www\.)?(?:x|twitter|mobile\.twitter)\.com/([A-Za-z0-9_]{1,15})/?(?:[?#].*)?$""",
    )
    private val RESERVED = setOf("home", "explore", "search", "i", "intent", "share", "settings", "notifications", "messages", "compose")

    data class Target(val handle: String?, val statusId: String?, val profile: Boolean, val url: String)

    fun find(text: String): Target? {
        STATUS.find(text)?.let { match ->
            return Target(match.groupValues[1].ifBlank { null }, match.groupValues[2], false, match.value)
        }
        val trimmed = text.trim()
        PROFILE.find(trimmed)?.let { match ->
            val handle = match.groupValues[1]
            if (handle.lowercase() !in RESERVED) return Target(handle, null, true, match.value)
        }
        return null
    }
}

class FallbackXClient(
    private val primary: XPostClient,
    private val fallback: XPostClient,
) : XPostClient {
    override suspend fun fetchPost(handle: String?, statusId: String): XFetch {
        val first = primary.fetchPost(handle, statusId)
        if (!first.failed && first.post != null) return first
        val second = fallback.fetchPost(handle, statusId)
        if (!second.failed && second.post != null) return second
        return XFetch(null, true, "X fetch failed · ${first.detail} · ${second.detail}", "none")
    }

    override suspend fun fetchProfile(handle: String): XFetch {
        val first = primary.fetchProfile(handle)
        if (!first.failed && first.post != null) return first
        val second = fallback.fetchProfile(handle)
        if (!second.failed && second.post != null) return second
        return XFetch(null, true, "X fetch failed · ${first.detail} · ${second.detail}", "none")
    }
}

class FxTwitterClient(
    private val http: OkHttpClient = defaultHttp(),
) : XPostClient {
    override suspend fun fetchPost(handle: String?, statusId: String): XFetch = withContext(Dispatchers.IO) {
        val path = if (handle.isNullOrBlank()) "i/status/$statusId" else "$handle/status/$statusId"
        parseFx(get("https://api.fxtwitter.com/$path"), "api.fxtwitter.com")
    }

    override suspend fun fetchProfile(handle: String): XFetch = withContext(Dispatchers.IO) {
        parseFxProfile(get("https://api.fxtwitter.com/$handle"), handle)
    }

    private fun get(url: String): String? = httpGet(http, url)
}

class VxTwitterClient(
    private val http: OkHttpClient = defaultHttp(),
) : XPostClient {
    override suspend fun fetchPost(handle: String?, statusId: String): XFetch = withContext(Dispatchers.IO) {
        val path = if (handle.isNullOrBlank()) "i/status/$statusId" else "$handle/status/$statusId"
        parseVx(get("https://api.vxtwitter.com/$path"), "api.vxtwitter.com")
    }

    override suspend fun fetchProfile(handle: String): XFetch = withContext(Dispatchers.IO) {
        parseVx(get("https://api.vxtwitter.com/$handle"), "api.vxtwitter.com", profile = true, handle = handle)
    }

    private fun get(url: String): String? = httpGet(http, url)
}

internal fun defaultHttp(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(4, TimeUnit.SECONDS)
    .readTimeout(4, TimeUnit.SECONDS)
    .callTimeout(6, TimeUnit.SECONDS)
    .build()

internal fun httpGet(http: OkHttpClient, url: String): String? {
    return try {
        val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 PandoraMobileShield").get().build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) null else response.body?.string()
        }
    } catch (_: Exception) {
        null
    }
}

internal fun parseFx(body: String?, source: String): XFetch {
    if (body.isNullOrBlank()) return XFetch(null, true, "$source fetch failed", source)
    return try {
        val root = JSONObject(body)
        val tweet = root.optJSONObject("tweet") ?: return XFetch(null, true, "$source returned no post", source)
        val authorJson = tweet.optJSONObject("author") ?: return XFetch(null, true, "$source returned no author", source)
        val author = authorFromFx(authorJson)
        val media = mutableListOf<XMedia>()
        val mediaJson = tweet.optJSONObject("media")
        val all = mediaJson?.optJSONArray("all") ?: mediaJson?.optJSONArray("photos")
        if (all != null) {
            for (i in 0 until all.length()) {
                val item = all.getJSONObject(i)
                val url = item.optString("url")
                if (url.isNotBlank()) media += XMedia(url, item.optString("altText").ifBlank { item.optString("alt").ifBlank { null } })
            }
        }
        val links = mutableListOf<String>()
        val mentions = mutableListOf<String>()
        val facets = tweet.optJSONObject("raw_text")?.optJSONArray("facets")
        if (facets != null) {
            for (i in 0 until facets.length()) {
                val facet = facets.getJSONObject(i)
                when (facet.optString("type")) {
                    "url" -> facet.optString("replacement").ifBlank { facet.optString("original") }.takeIf { it.isNotBlank() }?.let { links += it }
                    "mention" -> facet.optString("original").takeIf { it.isNotBlank() }?.let { mentions += it }
                }
            }
        }
        tweet.optJSONObject("card")?.optString("url")?.takeIf { it.isNotBlank() }?.let { links += it }
        val article = tweet.optJSONObject("article")
        val articleText = listOf(
            article?.optString("title").orEmpty(),
            article?.optString("preview_text").orEmpty(),
        ).filter { it.isNotBlank() }.joinToString("\n")
        val text = listOf(tweet.optString("text"), articleText).filter { it.isNotBlank() }.joinToString("\n")
        XFetch(
            XPost(
                url = tweet.optString("url"),
                id = tweet.optString("id").ifBlank { null },
                text = text,
                author = author,
                media = media,
                links = links.distinct(),
                mentions = mentions.distinct(),
                replyingTo = tweet.optString("replying_to").ifBlank { null },
            ),
            false,
            "$source ok",
            source,
        )
    } catch (error: Exception) {
        XFetch(null, true, "$source parse failed · ${error.javaClass.simpleName}", source)
    }
}

internal fun parseFxProfile(body: String?, handle: String): XFetch {
    if (body.isNullOrBlank()) return XFetch(null, true, "api.fxtwitter.com profile fetch failed", "api.fxtwitter.com")
    return try {
        val user = JSONObject(body).optJSONObject("user") ?: return XFetch(null, true, "api.fxtwitter.com returned no profile", "api.fxtwitter.com")
        val author = authorFromFx(user)
        XFetch(
            XPost(
                url = "https://x.com/$handle",
                id = null,
                text = author.bio,
                author = author,
                media = emptyList(),
                links = Extractor.urls(author.bio),
                mentions = emptyList(),
                replyingTo = null,
                profileOnly = true,
            ),
            false,
            "api.fxtwitter.com profile ok",
            "api.fxtwitter.com",
        )
    } catch (error: Exception) {
        XFetch(null, true, "api.fxtwitter.com profile parse failed · ${error.javaClass.simpleName}", "api.fxtwitter.com")
    }
}

internal fun parseVx(body: String?, source: String, profile: Boolean = false, handle: String? = null): XFetch {
    if (body.isNullOrBlank()) return XFetch(null, true, "$source fetch failed", source)
    return try {
        val json = JSONObject(body)
        val screen = json.optString("user_screen_name").ifBlank { handle.orEmpty() }
        if (screen.isBlank()) return XFetch(null, true, "$source returned no author", source)
        val author = XAuthor(
            handle = screen,
            displayName = json.optString("user_name"),
            joined = null,
            ageDays = null,
            followers = null,
            following = null,
            avatarUrl = json.optString("user_profile_image_url").ifBlank { null },
            bio = "",
        )
        val media = mutableListOf<XMedia>()
        val extended = json.optJSONArray("media_extended")
        if (extended != null) {
            for (i in 0 until extended.length()) {
                val item = extended.getJSONObject(i)
                val url = item.optString("url")
                if (url.isNotBlank()) media += XMedia(url, item.optString("altText").ifBlank { null })
            }
        }
        val text = json.optString("text")
        XFetch(
            XPost(
                url = json.optString("tweetURL").ifBlank { "https://x.com/$screen" },
                id = json.optString("tweetID").ifBlank { null },
                text = text,
                author = author,
                media = media,
                links = Extractor.urls(text),
                mentions = MENTION.findAll(text).map { it.groupValues[1] }.toList(),
                replyingTo = json.optString("replyingTo").ifBlank { null },
                profileOnly = profile,
            ),
            false,
            "$source ok",
            source,
        )
    } catch (error: Exception) {
        XFetch(null, true, "$source parse failed · ${error.javaClass.simpleName}", source)
    }
}

private fun authorFromFx(user: JSONObject): XAuthor {
    val joined = user.optString("joined").ifBlank { null }
    return XAuthor(
        handle = user.optString("screen_name"),
        displayName = user.optString("name"),
        joined = joined,
        ageDays = joined?.let { accountAgeDays(it) },
        followers = if (user.has("followers")) user.optInt("followers") else null,
        following = if (user.has("following")) user.optInt("following") else null,
        avatarUrl = user.optString("avatar_url").ifBlank { null },
        bio = user.optString("description"),
    )
}

internal fun accountAgeDays(joined: String, now: Instant = Instant.now()): Int? {
    val parsed = runCatching {
        ZonedDateTime.parse(joined, DateTimeFormatter.ofPattern("EEE MMM dd HH:mm:ss Z yyyy", Locale.US)).toInstant()
    }.getOrNull() ?: runCatching { Instant.parse(joined) }.getOrNull() ?: return null
    return java.time.temporal.ChronoUnit.DAYS.between(parsed, now).toInt()
}

private val MENTION = Regex("""@([A-Za-z0-9_]{1,15})""")
