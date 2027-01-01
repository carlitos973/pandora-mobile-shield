package com.squeezecoin.pandorashield.notify

import com.squeezecoin.pandorashield.engine.ReceiptCanonical

object NotificationDedupe {
    fun textHash(title: String?, text: String?): String =
        ReceiptCanonical.sha256Hex((title.orEmpty() + "\n" + text.orEmpty()).trim())

    fun key(packageName: String, tag: String?, id: Int, textHash: String): String =
        listOf(packageName, tag.orEmpty(), id.toString(), textHash).joinToString("|")

    fun linkKey(packageName: String, tag: String?, id: Int, url: String): String =
        listOf(packageName, tag.orEmpty(), id.toString(), url.lowercase()).joinToString("|")

    fun bindKey(notificationKey: String?, postTime: Long): String =
        listOf("bind", notificationKey.orEmpty(), postTime.toString()).joinToString("|")
}
