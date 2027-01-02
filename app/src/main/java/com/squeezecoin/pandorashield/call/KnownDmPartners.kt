package com.squeezecoin.pandorashield.call

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * Local set of MessagingStyle DM partners seen per app.
 * A later call from the same app and person key, shortcut, or conversation title is a known partner.
 */
object KnownDmPartners {
    private const val PREFS = "pandora_known_dm_partners"
    private val partners = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var loaded = false

    fun partnerKey(packageName: String, person: String): String =
        packageName.trim() + "|" + VoipNameMatch.normalize(person)

    fun remember(context: Context?, packageName: String, vararg people: String?) {
        if (!isChatApp(packageName)) return
        load(context)
        var changed = false
        people.forEach { raw ->
            val person = raw?.trim().orEmpty()
            if (person.isEmpty() || VoipCallParser.weakCaller(person, VoipCallParser.appName(packageName))) return@forEach
            if (person.startsWith("ndid_")) return@forEach
            if (partners.add(partnerKey(packageName, person))) changed = true
        }
        if (changed) save(context)
    }

    fun known(context: Context?, packageName: String, vararg people: String?): Boolean {
        if (!isChatApp(packageName)) return false
        load(context)
        return people.any { raw ->
            val person = raw?.trim().orEmpty()
            person.isNotEmpty() && partners.contains(partnerKey(packageName, person))
        }
    }

    fun clear() {
        partners.clear()
        loaded = true
    }

    fun isChatApp(packageName: String): Boolean {
        val pkg = packageName.lowercase()
        return pkg.startsWith("org.telegram.messenger") ||
            pkg == "org.thunderdog.challegram" ||
            pkg == "tw.nekomimi.nekogram" ||
            pkg.startsWith("com.whatsapp")
    }

    private fun load(context: Context?) {
        if (loaded || context == null) return
        val stored = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet("partners", emptySet())
            .orEmpty()
        partners.addAll(stored)
        loaded = true
    }

    private fun save(context: Context?) {
        if (context == null) return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putStringSet("partners", partners.toSet())
            .apply()
    }
}
