package com.squeezecoin.pandorashield.engine

/**
 * Pre-verified genesis signatures for major mints. Launch dates never change.
 * Each signature is the oldest metadata-account transaction, confirmed on archival RPC.
 */
object KnownGenesis {
    data class Entry(
        val symbol: String,
        val mint: String,
        val launchDate: String,
        val signature: String,
        val blockTimeSec: Long,
    )

    val entries: List<Entry> = listOf(
        Entry(
            "JUP",
            "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN",
            "2024-01-25",
            "4h5iBF43gC88BKrjkuC8RytGtKeMzj7Z93go9tPa3GCgnjgw1sQUsV4N44LCTxDuQ9KL8Sut88Jt1EunXNqptzbZ",
            1706172863L,
        ),
        Entry(
            "WIF",
            "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm",
            "2023-11-20",
            "4VAGET7z5g7ogVGmbmZ6KBtF6DS8ftLWzD65BXZWQJjwASUqLod7LhGB6mqThcqo97QcC7r7uNmBY8GwsnLAA52n",
            1700508163L,
        ),
        Entry(
            "USDC",
            "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
            "2021-09-16",
            "5nnmJs4562TTVXxQyXr6R873nZ4wYDDyia3AN7zMRtgDWzk3XKHNCQX57L9w7VNhiTWy2z7mNmsxcukvgeKhzcHR",
            1631769863L,
        ),
        Entry(
            "BONK",
            "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263",
            "2022-12-08",
            "2K5X6HT9QZ8dcApbWL6mzYw6WBDvL5vWndTpGrFkQuMfuStGTP5LxPNQnnn5v5KR2T6UD1zEXnfCdajzUfuCPZgS",
            1670531612L,
        ),
        Entry(
            "SQUEEZE",
            "AmSLebuF5rPu1GeWswy9TV5baQtQzKVsGGrK5raEbunt",
            "2025-07-29",
            "61fKStF1Sm4VbpsnHupwa39yGWHSRZF5RmF4jM3uucNzkGHRMJdaBieWZhYhxV34eqey1ZcrwBW7C9aNa4BZtpJN",
            1753749773L,
        ),
        Entry(
            "WSOL",
            "So11111111111111111111111111111111111111112",
            "2021-09-18",
            "eSNPAjsCzBS3pH6QRmJoW8PGh8ZjcBKqYDjdCctAsqyMAtait4TrR8Tt4UVQ2VYr1qbPUsFSShiq78yHmT1y8zT",
            1631963855L,
        ),
        Entry(
            "USDT",
            "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB",
            "2021-09-17",
            "37Lmf1A6rWVubHJSGUB5tKacdUZGaBTLXMJbyC8FkRPsAPxREi49Xri9ekbBmzCfaQ2wAku3nhyTVJViFSiGiDK7",
            1631912133L,
        ),
        Entry(
            "PYUSD",
            "2b1kV6DkPAnxd5ixfnxCpjxmKwqjjaYmCZfHsFu24GXo",
            "2025-02-26",
            "CPBQp5GFmmghe6f1rCCuNvkgYrvv1qB2udMvKUNUKqUhkJgvtaMz9mdWvREbvArqu1sCL83GUAZLRifnUABzxXK",
            1740573071L,
        ),
        Entry(
            "RAY",
            "4k3Dyjzvzp8eMZWUXbBCjEvwSkkk59S5iCNLY3QrkX6R",
            "2021-09-18",
            "4LPXAe1vgZgqo2GNvP5g8ZPfe2u9NDGY7AnrcaPgt6RYRgajy1yFRpn9M3kBR1wKZVDMW1zC2GuDUzDTYn9zeNXs",
            1631923369L,
        ),
        Entry(
            "JTO",
            "jtojtomepa8beP8AuQc6eXt5FriJwfFMwQx2v2f9mCL",
            "2023-11-27",
            "3K5QJX2NbTFE7wA42TL1z8kKe4uQLcAvjfc2JhdERCv89R6nyKdmzeVwWJvdYXugZHZ7RLAtdhaXz6hU2RwACvJz",
            1701120821L,
        ),
        Entry(
            "PYTH",
            "HZ1JovNiVvGrGNiiYvEozEVgZ58xaU3RKwX8eACQBCt3",
            "2023-08-17",
            "3nKETD2f7NJSNSpcHHNDWoTcoiZw19P6JuNpKwLwsSTSmvjjErJEYYZxLsPj1edtmJKDaFKQdmchJPGq7EJiSyu6",
            1692293221L,
        ),
    )

    private val byMint = entries.associateBy { it.mint }

    fun lookup(mint: String): GenesisRecord? {
        val entry = byMint[mint] ?: return null
        return GenesisRecord(entry.mint, entry.signature, entry.blockTimeSec, entry.launchDate, "Genesis Block (cached)")
    }
}
