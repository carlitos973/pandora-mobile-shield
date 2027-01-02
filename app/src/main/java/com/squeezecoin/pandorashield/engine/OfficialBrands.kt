package com.squeezecoin.pandorashield.engine

import org.json.JSONObject
import java.io.File

data class BrandDenial(
    val statement: String,
    val url: String,
)

data class BrandEntry(
    val brand: String,
    val token: String,
    val official: List<String>,
    val source: String,
    val handles: List<String> = emptyList(),
    val denials: List<BrandDenial> = emptyList(),
)

/** Versioned official-domain and official-handle registry. Bundled JSON, optionally replaced by a synced copy. */
object OfficialBrands {
    const val SYNC_FILE = "official-domains.json"
    @Volatile private var entries: List<BrandEntry> = emptyList()
    @Volatile var version: Int = 0
        private set

    fun ensureLoaded() {
        if (entries.isNotEmpty()) return
        val json = sequenceOf(
            java.io.File("src/main/assets/official-domains.json"),
            java.io.File("app/src/main/assets/official-domains.json"),
        ).firstOrNull { it.isFile }?.readText()
            ?: OfficialBrands::class.java.classLoader?.getResourceAsStream("official-domains.json")?.bufferedReader()?.readText()
        if (!json.isNullOrBlank()) load(json)
    }

    fun load(json: String) {
        val root = JSONObject(json)
        val brands = root.getJSONArray("brands")
        val parsed = mutableListOf<BrandEntry>()
        for (i in 0 until brands.length()) {
            val row = brands.getJSONObject(i)
            val official = row.getJSONArray("official")
            val handles = row.optJSONArray("handles")
            val denials = row.optJSONArray("denials")
            parsed += BrandEntry(
                brand = row.getString("brand"),
                token = row.getString("token").lowercase(),
                official = (0 until official.length()).map { official.getString(it).lowercase() },
                source = row.optString("source"),
                handles = if (handles == null) emptyList() else (0 until handles.length()).map { handles.getString(it).lowercase() },
                denials = if (denials == null) emptyList() else (0 until denials.length()).map { index ->
                    val denial = denials.getJSONObject(index)
                    BrandDenial(denial.getString("statement"), denial.getString("url"))
                },
            )
        }
        entries = parsed
        version = root.optInt("version", 1)
    }

    fun loadFrom(bundled: String, synced: File?) {
        val override = synced?.takeIf { it.isFile && it.length() > 0 }?.readText()
        load(override ?: bundled)
    }

    /** A failed sync keeps the registry already loaded. It never clears denials. */
    fun adoptSynced(json: String?): Boolean {
        if (json.isNullOrBlank()) return false
        return try {
            val previous = entries
            val previousVersion = version
            load(json)
            if (entries.isEmpty()) {
                entries = previous
                version = previousVersion
                false
            } else {
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun snapshot(): List<BrandEntry> = entries

    fun official(host: String): Boolean {
        val h = Extractor.normalizeHost(host)
        return entries.any { brand -> brand.official.any { h == it || h.endsWith(".$it") } }
    }

    fun officialHandle(handle: String): BrandEntry? {
        val folded = foldHandle(handle)
        if (folded.isBlank()) return null
        return entries.firstOrNull { brand -> brand.handles.any { foldHandle(it) == folded } }
    }

    fun handleImpersonation(handle: String): BrandEntry? {
        val raw = handle.trim().removePrefix("@")
        if (raw.isBlank() || officialHandle(raw) != null) return null
        val folded = foldHandle(raw)
        val stripped = folded.replace("_", "")
        entries.forEach { brand ->
            brand.handles.forEach { official ->
                val officialFold = foldHandle(official).replace("_", "")
                if (officialFold.length < 3) return@forEach
                val suffixHit = SUFFIXES.any { suffix ->
                    stripped == officialFold + suffix || stripped.endsWith(suffix) && stripped.removeSuffix(suffix).replace("_", "") == officialFold
                }
                val close = stripped == officialFold ||
                    DomainMatcher.levenshtein(stripped, officialFold) in 1..2 ||
                    (brand.token.length >= 4 && stripped.contains(brand.token) && stripped != officialFold)
                if (suffixHit || close) return brand
            }
            if (brand.token.length >= 4 && stripped.contains(brand.token) && officialHandle(raw) == null) {
                val officialFolded = brand.handles.map { foldHandle(it).replace("_", "") }
                if (officialFolded.none { it == stripped }) return brand
            }
        }
        return null
    }

    fun displayNameClaim(displayName: String, handle: String): BrandEntry? {
        if (officialHandle(handle) != null) return null
        val name = displayName.lowercase()
        return entries.firstOrNull { brand ->
            brand.brand.length >= 3 && (name.contains(brand.brand.lowercase()) || name.contains(brand.token))
        }
    }

    fun claimedBrand(text: String): BrandEntry? {
        val blob = text.lowercase()
        return entries.firstOrNull { brand ->
            brand.token.length >= 3 && (blob.contains(brand.token) || blob.contains(brand.brand.lowercase()))
        }
    }

    fun denialFor(brand: BrandEntry): BrandDenial? = brand.denials.firstOrNull()

    fun impersonation(host: String): String? {
        ensureLoaded()
        val h = Extractor.normalizeHost(host)
        if (h.isBlank() || h == "youtu.be" || h == "t.co" || official(h)) return null
        val folded = fold(h)
        val labels = folded.split('.', '-')
        entries.forEach { brand ->
            val token = fold(brand.token)
            if (token.length < 3) return@forEach
            val hostLabels = labels.filter { it.length >= 3 }
            val hit = if (token.length < 4) {
                hostLabels.any { it == token }
            } else {
                hostLabels.any { label -> label == token || (token.length >= 5 && label.contains(token)) } ||
                    hostLabels.any { label -> label.firstOrNull() == token.firstOrNull() && DomainMatcher.levenshtein(label, token) in 1..(if (token.length >= 8) 2 else 1) } ||
                    (folded.substringBefore('.').firstOrNull() == token.firstOrNull() && DomainMatcher.levenshtein(folded.substringBefore('.'), token) in 1..(if (token.length >= 8) 2 else 1))
            }
            if (hit) return brand.brand
        }
        return null
    }

    fun fold(host: String): String {
        val decoded = if (host.contains("xn--")) {
            runCatching { java.net.IDN.toUnicode(host) }.getOrDefault(host)
        } else {
            host
        }
        return decoded.lowercase()
            .replace('0', 'o')
            .replace('1', 'l')
            .replace('3', 'e')
            .replace('4', 'a')
            .replace('5', 's')
            .replace("@", "a")
    }

    fun foldHandle(handle: String): String {
        return handle.trim().removePrefix("@").lowercase()
            .replace('0', 'o')
            .replace('1', 'l')
            .replace('i', 'l')
            .replace("|", "l")
    }

    private val SUFFIXES = listOf("support", "claims", "claim", "airdrop", "official", "help", "rewards", "checker")
}
