package com.squeezecoin.pandorashield.notify

/**
 * Builds the text Pandora scans from a message notification, including
 * MessagingStyle lines used by Discord DMs and server messages.
 */
object NotificationScanText {
    fun collect(
        title: String?,
        text: String?,
        bigText: String? = null,
        subText: String? = null,
        textLines: List<String> = emptyList(),
        messagingTexts: List<String> = emptyList(),
        ticker: String? = null,
        actionUris: List<String> = emptyList(),
    ): String = buildString {
        listOfNotNull(title, text, bigText, subText, ticker).forEach { append(it).append('\n') }
        textLines.forEach { append(it).append('\n') }
        messagingTexts.forEach { append(it).append('\n') }
        actionUris.forEach { append(it).append('\n') }
    }.trim()

    fun shouldScan(packageName: String, ownPackage: String): Boolean =
        packageName.isNotBlank() && packageName != ownPackage

    fun isDiscordMessage(packageName: String, category: String?, callNotice: Boolean): Boolean =
        packageName == "com.discord" && !callNotice && !category.equals("call", true)
}
