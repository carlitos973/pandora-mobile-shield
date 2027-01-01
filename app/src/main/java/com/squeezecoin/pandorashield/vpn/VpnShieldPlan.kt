package com.squeezecoin.pandorashield.vpn

/**
 * Pure description of the DNS VPN so unit tests can assert the shield
 * excludes the app's own traffic. The service applies this plan to
 * [android.net.VpnService.Builder].
 */
data class VpnShieldPlan(
    val session: String = "Pandora DNS Shield",
    val dns4: String = DnsShieldVpnService.VPN_DNS4,
    val dns6: String = DnsShieldVpnService.VPN_DNS6,
    val routeDnsOnly: Boolean = true,
    val mediaRouted: Boolean = false,
    val disallowOwnPackage: Boolean = true,
    val ownPackage: String,
) {
    fun excludesOwnTraffic(): Boolean = disallowOwnPackage && ownPackage.isNotBlank()

    companion object {
        fun forPackage(packageName: String) = VpnShieldPlan(ownPackage = packageName)
    }
}
