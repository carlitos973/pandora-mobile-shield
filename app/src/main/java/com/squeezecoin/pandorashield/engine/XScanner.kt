package com.squeezecoin.pandorashield.engine

data class XLinkVerdict(
    val url: String,
    val finalUrl: String,
    val gate: GateVerdict,
    val why: String,
)

data class XCaVerdict(
    val address: String,
    val gate: GateVerdict,
    val why: String,
)

data class XScanReport(
    val postUrl: String,
    val authorHandle: String,
    val authorAgeDays: Int?,
    val links: List<XLinkVerdict>,
    val cas: List<XCaVerdict>,
    val accountFlags: List<String>,
    val gate: GateVerdict,
    val headline: String,
    val why: String,
    val rulesetVersion: String,
    val listVersion: String,
    val registryVersion: Int,
) {
    fun receiptText(): String = buildString {
        append(headline)
        append(" · post ").append(postUrl)
        append(" · author @").append(authorHandle)
        append(" · age ").append(authorAgeDays?.let { "$it days" } ?: "unknown")
        links.forEach { link ->
            append(" · link ").append(link.url).append(" -> ").append(link.finalUrl).append(" ").append(link.gate.name)
        }
        cas.forEach { ca ->
            append(" · CA ").append(ca.address).append(" ").append(ca.gate.name)
        }
        accountFlags.forEach { flag -> append(" · ").append(flag) }
        append(" · ruleset ").append(rulesetVersion)
        append(" · lists ").append(listVersion)
        append(" · registry ").append(registryVersion)
    }
}

fun interface XImageOcr {
    suspend fun read(imageUrl: String): String
}

fun interface XCaJudge {
    suspend fun judge(address: String): XCaVerdict
}

/**
 * Judges an X post or profile. A failed fetch is HOLD, never clean.
 */
class XScanner(
    private val client: XPostClient,
    private val sites: SiteVerdictEngine,
    private val ocr: XImageOcr = XImageOcr { "" },
    private val caJudge: XCaJudge = XCaJudge { address ->
        XCaVerdict(address, GateVerdict.HOLD, "CA vitals unavailable")
    },
    private val listVersion: () -> String = { "none" },
) {
    suspend fun scan(input: String): XScanReport {
        val target = XUrl.find(input) ?: return hold(input, "no X post or profile URL")
        val fetched = if (target.profile) {
            client.fetchProfile(target.handle ?: return hold(target.url, "profile handle missing"))
        } else {
            client.fetchPost(target.handle, target.statusId ?: return hold(target.url, "status id missing"))
        }
        val post = fetched.post
        if (fetched.failed || post == null) {
            return hold(target.url, fetched.detail.ifBlank { "X fetch failed" })
        }
        return judge(post, fetched)
    }

    private suspend fun judge(post: XPost, fetched: XFetch): XScanReport {
        val ocrText = StringBuilder()
        val imageFailures = mutableListOf<String>()
        post.media.forEach { media ->
            media.altText?.takeIf { it.isNotBlank() }?.let { ocrText.append('\n').append(it) }
            val read = try {
                ocr.read(media.url)
            } catch (error: Exception) {
                imageFailures += "image OCR failed · ${error.javaClass.simpleName}"
                ""
            }
            if (read.isBlank() && media.altText.isNullOrBlank()) {
                // OCR returning empty is not treated as a clean image. The receipt records that the image was read.
                ocrText.append("\n[image read]")
            } else {
                ocrText.append('\n').append(read)
            }
        }
        val blob = listOf(post.text, post.author.bio, post.author.displayName, ocrText.toString(), post.links.joinToString(" ")).joinToString("\n")
        val extractedLinks = (post.links + Extractor.urls(blob)).distinct().filterNot { url ->
            val host = Extractor.coalesceHost(url)
            host == "x.com" || host == "twitter.com" || host.endsWith(".x.com") || host == "pic.x.com"
        }
        val linkVerdicts = extractedLinks.map { url ->
            val report = sites.verify(url)
            XLinkVerdict(url, report.finalUrl, report.gate(), report.why)
        }
        val addresses = (Extractor.solanaAddresses(blob) + evmAddresses(blob)).distinct()
        val caVerdicts = addresses.map { address ->
            try {
                caJudge.judge(address)
            } catch (error: Exception) {
                XCaVerdict(address, GateVerdict.HOLD, "CA vitals failed · ${error.javaClass.simpleName}")
            }
        }
        val mentions = (post.mentions + MENTION.findAll(blob).map { it.groupValues[1] }).distinct()
        val flags = accountFlags(post, blob, mentions)
        val official = OfficialBrands.officialHandle(post.author.handle)
        val claimed = OfficialBrands.claimedBrand(blob)
        val denial = claimed?.let { OfficialBrands.denialFor(it) }
        val offersClaim = CLAIM.containsMatchIn(blob)
        val denialHit = denial != null && offersClaim && official == null
        val replyPush = post.replyingTo != null &&
            OfficialBrands.officialHandle(post.replyingTo) != null &&
            offersClaim &&
            (extractedLinks.isNotEmpty() || CLAIM.containsMatchIn(post.text))
        val worstLink = linkVerdicts.maxByOrNull { rank(it.gate) }
        val worstCa = caVerdicts.maxByOrNull { rank(it.gate) }
        val gate = when {
            denialHit || replyPush -> GateVerdict.BLOCK
            worstLink?.gate == GateVerdict.BLOCK || worstCa?.gate == GateVerdict.BLOCK -> GateVerdict.BLOCK
            flags.any { it.startsWith("impersonat") } && offersClaim -> GateVerdict.BLOCK
            imageFailures.isNotEmpty() -> GateVerdict.HOLD
            post.author.ageDays == null || post.author.followers == null || post.author.following == null -> GateVerdict.HOLD
            flags.isNotEmpty() -> GateVerdict.HOLD
            worstLink?.gate == GateVerdict.HOLD || worstCa?.gate == GateVerdict.HOLD -> GateVerdict.HOLD
            worstLink?.gate == GateVerdict.INCOMPLETE -> GateVerdict.HOLD
            official == null && offersClaim -> GateVerdict.HOLD
            official != null -> GateVerdict.PASS
            linkVerdicts.isEmpty() && caVerdicts.isEmpty() && flags.isEmpty() -> GateVerdict.CLEAR
            else -> GateVerdict.CLEAR
        }
        val headline = when {
            gate == GateVerdict.BLOCK -> "Not trusted"
            official != null && gate == GateVerdict.PASS -> "Official"
            gate == GateVerdict.PASS || gate == GateVerdict.CLEAR -> "No red flags found"
            else -> "HOLD"
        }
        val why = buildString {
            append(headline)
            if (denialHit) {
                append(" · official denial: ").append(denial.statement)
                append(" · ").append(denial.url)
            }
            if (replyPush) append(" · reply under an official post pushes a claim link")
            if (official == null && offersClaim) append(" · non-official account offers a claim or checker")
            if (official != null) append(" · official @").append(post.author.handle)
            flags.forEach { append(" · ").append(it) }
            imageFailures.forEach { append(" · ").append(it) }
            if (post.author.ageDays == null) append(" · account age unknown")
            append(" · fetch ").append(fetched.source)
        }
        return XScanReport(
            postUrl = post.url.ifBlank { post.author.handle },
            authorHandle = post.author.handle,
            authorAgeDays = post.author.ageDays,
            links = linkVerdicts,
            cas = caVerdicts,
            accountFlags = flags,
            gate = gate,
            headline = headline,
            why = why,
            rulesetVersion = SiteVerdictEngine.RULESET_VERSION,
            listVersion = listVersion(),
            registryVersion = OfficialBrands.version,
        )
    }

    private fun accountFlags(post: XPost, blob: String, mentions: List<String>): List<String> {
        val flags = mutableListOf<String>()
        OfficialBrands.handleImpersonation(post.author.handle)?.let { brand ->
            flags += "impersonates @${brand.handles.firstOrNull() ?: brand.brand} (${brand.brand})"
        }
        OfficialBrands.displayNameClaim(post.author.displayName, post.author.handle)?.let { brand ->
            flags += "display name claims ${brand.brand} on a non-official handle"
        }
        val age = post.author.ageDays
        if (age != null && age < 30) flags += "account under 30 days"
        val followers = post.author.followers
        val following = post.author.following
        if (followers != null && following != null) {
            if (followers < 30 && following > followers * 3 && following >= 20) {
                flags += "follower/following ratio $followers/$following"
            }
            if (followers <= 10 && CLAIM.containsMatchIn(blob)) {
                flags += "low follower count $followers on a claim post"
            }
        }
        val avatar = post.author.avatarUrl.orEmpty()
        if (avatar.contains("default_profile")) flags += "default avatar"
        mentions.forEach { mention ->
            OfficialBrands.handleImpersonation(mention)?.let { brand ->
                flags += "mention @$mention impersonates ${brand.brand}"
            }
        }
        return flags.distinct()
    }

    private fun hold(url: String, reason: String) = XScanReport(
        postUrl = url,
        authorHandle = "",
        authorAgeDays = null,
        links = emptyList(),
        cas = emptyList(),
        accountFlags = listOf(reason),
        gate = GateVerdict.HOLD,
        headline = "HOLD",
        why = "HOLD · $reason",
        rulesetVersion = SiteVerdictEngine.RULESET_VERSION,
        listVersion = listVersion(),
        registryVersion = OfficialBrands.version,
    )

    private fun rank(gate: GateVerdict): Int = when (gate) {
        GateVerdict.BLOCK -> 4
        GateVerdict.HOLD -> 3
        GateVerdict.INCOMPLETE -> 3
        GateVerdict.ISSUER -> 2
        GateVerdict.CLEAR -> 1
        GateVerdict.PASS -> 0
    }

    companion object {
        private val CLAIM = Regex("(?i)airdrop|checker|claim|allocation|eligibility|rewards|connect (your )?wallet|genesis")
        private val MENTION = Regex("""@([A-Za-z0-9_]{1,15})""")
        private val EVM = Regex("""\b0x[a-fA-F0-9]{40}\b""")
        fun evmAddresses(text: String): List<String> = EVM.findAll(text).map { it.value }.toList()

        fun live(
            sites: SiteVerdictEngine,
            ocr: XImageOcr,
            caJudge: XCaJudge,
            listVersion: () -> String,
        ) = XScanner(
            client = FallbackXClient(FxTwitterClient(), VxTwitterClient()),
            sites = sites,
            ocr = ocr,
            caJudge = caJudge,
            listVersion = listVersion,
        )
    }
}
