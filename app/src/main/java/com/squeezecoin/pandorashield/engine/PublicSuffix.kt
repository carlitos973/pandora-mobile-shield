package com.squeezecoin.pandorashield.engine

/** Public-suffix check so bare domains are links and file names are not. */
object PublicSuffix {
    private val MULTI = setOf("co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "com.au", "net.au", "org.au", "co.nz", "org.nz", "co.jp", "or.jp", "ne.jp", "com.br", "com.mx", "co.in", "firm.in", "com.sg", "com.hk", "co.za", "com.tr", "com.ar", "com.tw", "co.kr", "com.cn", "com.my", "co.id", "com.ph", "com.vn", "com.pk", "com.ng", "com.eg", "co.il", "com.ua", "com.pl", "com.ru")
    private val RESERVED = setOf("test", "example", "invalid", "localhost")
    private val TLDS = setOf(
        "ac", "academy", "accountant", "ad", "ae", "aero", "af", "ag", "agency", "ai", "airdrop", "al", "am",
        "ao", "apartments", "app", "aq", "ar", "army", "arpa", "art", "as", "asia", "at", "attorney", "au",
        "auto", "aw", "ax", "az", "ba", "band", "bank", "bar", "bargains", "bb", "bd", "be", "beauty",
        "beer", "bet", "bf", "bg", "bh", "bi", "bible", "bike", "bio", "bitcoin", "biz", "bj", "blog", "bm",
        "bn", "bo", "boats", "br", "bs", "bt", "buzz", "bw", "by", "bz", "ca", "cafe", "camera", "camp",
        "capital", "car", "care", "cars", "cash", "casino", "cat", "cc", "cd", "center", "cf", "cg", "ch",
        "chat", "cheap", "church", "ci", "ck", "cl", "claims", "click", "clinic", "clothing", "cloud",
        "club", "cm", "cn", "co", "coach", "coffee", "college", "com", "community", "company",
        "construction", "consulting", "contractors", "coop", "country", "coupons", "courses", "cr", "credit",
        "cricket", "cruises", "crypto", "cu", "cv", "cw", "cx", "cy", "cz", "dao", "dating", "de", "deals",
        "degree", "dental", "design", "dev", "diet", "digital", "discount", "dj", "dk", "dm", "do", "dog",
        "dz", "earth", "ec", "eco", "edu", "education", "ee", "eg", "electric", "email", "energy",
        "equipment", "er", "es", "estate", "et", "eu", "events", "exchange", "faith", "farm", "fashion",
        "fi", "film", "finance", "fish", "fitness", "fj", "fk", "flights", "flowers", "fm", "fo", "food",
        "football", "forex", "fr", "fun", "ga", "game", "games", "garden", "gb", "gd", "ge", "geo", "gf",
        "gg", "gh", "gi", "gifts", "gl", "global", "gm", "gmail", "gn", "gold", "golf", "google", "gov",
        "gp", "gq", "gr", "green", "group", "gs", "gt", "gu", "gun", "guru", "gw", "gy", "hair", "health",
        "hike", "hk", "hm", "hn", "hockey", "homes", "horse", "hotel", "house", "hr", "ht", "hu", "hunt",
        "icu", "id", "ie", "il", "im", "in", "info", "institute", "insurance", "int", "invest", "io", "iq",
        "ir", "is", "islam", "it", "je", "jewelry", "jewish", "jm", "jo", "jobs", "jp", "ke", "kg", "kh",
        "ki", "kitchen", "km", "kn", "kp", "kr", "kw", "ky", "kz", "la", "land", "lawyer", "lb", "lc",
        "legal", "li", "life", "limo", "live", "lk", "loans", "lotto", "love", "lr", "ls", "lt", "lu", "lv",
        "ly", "ma", "market", "marketing", "mba", "mc", "md", "me", "media", "mf", "mg", "mh", "mil", "mk",
        "ml", "mm", "mn", "mo", "mobi", "money", "mortgage", "mov", "movie", "mp", "mq", "mr", "ms", "mt",
        "mu", "museum", "music", "mv", "mw", "mx", "my", "mz", "na", "name", "navy", "nc", "ne", "net",
        "network", "news", "nf", "nft", "ng", "ni", "nl", "no", "np", "nr", "nu", "nz", "om", "online",
        "org", "organic", "pa", "page", "partners", "parts", "pe", "pets", "pf", "pg", "ph", "pharmacy",
        "phd", "photography", "photos", "pizza", "pk", "pl", "play", "plumbing", "pm", "pn", "poker", "post",
        "pr", "pro", "properties", "ps", "pt", "pub", "pw", "py", "qa", "racing", "radio", "re", "realty",
        "recipes", "rentals", "repair", "rest", "restaurant", "ro", "rocks", "rs", "ru", "run", "rw", "sa",
        "sale", "salon", "sb", "sc", "school", "science", "sd", "se", "services", "sg", "sh", "shoes",
        "shop", "show", "si", "singles", "site", "sj", "sk", "ski", "sl", "sm", "sn", "so", "soccer",
        "social", "software", "solar", "solutions", "spa", "space", "sr", "ss", "st", "store", "studio",
        "style", "supply", "surf", "sv", "sx", "sy", "systems", "sz", "tax", "taxi", "tc", "td", "team",
        "tech", "technology", "tel", "tennis", "tf", "tg", "th", "theater", "tickets", "tj", "tk", "tl",
        "tm", "tn", "to", "today", "token", "tools", "top", "tours", "toys", "tr", "trade", "trading",
        "training", "travel", "tt", "tv", "tw", "tz", "ua", "ug", "uk", "university", "us", "uy", "uz", "va",
        "vacations", "vc", "ve", "ventures", "vg", "vi", "video", "vn", "vodka", "vu", "wallet", "watches",
        "website", "wedding", "wf", "win", "wine", "work", "world", "ws", "xxx", "xyz", "yachts", "ye",
        "yoga", "youtube", "yt", "za", "zip", "zm", "zone", "zw"
    )

    fun isIp(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { it.toIntOrNull() in 0..255 }
    }

    fun registrable(host: String): Boolean {
        val h = host.trim('.').lowercase()
        if (h.isEmpty() || !h.contains('.')) return false
        if (isIp(h)) return true
        val labels = h.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 }) return false
        val last2 = labels.takeLast(2).joinToString(".")
        if (last2 in MULTI && labels.size >= 3) return labels.dropLast(2).all { labelOk(it) }
        val tld = labels.last()
        if (tld.startsWith("xn--")) return labels.dropLast(1).all { labelOk(it) }
        if (tld !in TLDS && tld !in RESERVED) return false
        return labels.dropLast(1).all { labelOk(it) }
    }

    private fun labelOk(label: String): Boolean =
        label.isNotEmpty() && label.all { it.isLetterOrDigit() || it == '-' } && !label.startsWith('-') && !label.endsWith('-')
}
