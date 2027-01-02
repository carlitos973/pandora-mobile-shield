package com.squeezecoin.pandorashield.call

import android.content.Context
import android.provider.ContactsContract

/** Maps a Telegram or WhatsApp caller onto the aggregate contact synced by that app. */
object SyncedAppContacts {
    fun accountTypes(packageName: String): Set<String> {
        val pkg = packageName.lowercase()
        return when {
            pkg.startsWith("org.telegram.messenger") || pkg == "org.thunderdog.challegram" || pkg == "tw.nekomimi.nekogram" ->
                setOf("org.telegram.messenger", "org.telegram.messenger.web")
            pkg.startsWith("com.whatsapp") -> setOf("com.whatsapp", "com.whatsapp.w4b")
            else -> emptySet()
        }
    }

    fun match(context: Context, packageName: String, caller: String): String? {
        val accounts = accountTypes(packageName)
        if (accounts.isEmpty() || caller.isBlank()) return null
        if (!ContactNameCache.granted(context)) return null
        val wanted = VoipNameMatch.normalize(caller)
        if (wanted.isEmpty()) return null
        return try {
            context.contentResolver.query(
                ContactsContract.RawContacts.CONTENT_URI,
                arrayOf(
                    ContactsContract.RawContacts.CONTACT_ID,
                    ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY,
                    ContactsContract.RawContacts.ACCOUNT_TYPE,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.RawContacts.CONTACT_ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.RawContacts.DISPLAY_NAME_PRIMARY)
                val typeIdx = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)
                while (cursor.moveToNext()) {
                    val account = if (typeIdx >= 0) cursor.getString(typeIdx).orEmpty() else ""
                    if (account !in accounts) continue
                    val rawName = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                    if (VoipNameMatch.normalize(rawName) != wanted) continue
                    val contactId = if (idIdx >= 0) cursor.getLong(idIdx) else continue
                    aggregateName(context, contactId)?.let { return it }
                    if (rawName.isNotBlank()) return rawName
                }
                null
            }
        } catch (_: SecurityException) {
            null
        }
    }

    fun lookupUri(context: Context, uri: String?): String? {
        val value = uri?.trim().orEmpty()
        if (value.isEmpty() || !ContactNameCache.granted(context)) return null
        return when {
            value.startsWith("tel:") -> phoneLookup(context, value.removePrefix("tel:"))
            value.startsWith("mailto:") -> emailLookup(context, value.removePrefix("mailto:"))
            else -> null
        }
    }

    private fun phoneLookup(context: Context, number: String): String? {
        if (number.isBlank()) return null
        return try {
            val lookup = android.net.Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                android.net.Uri.encode(number),
            )
            context.contentResolver.query(
                lookup,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        } catch (_: SecurityException) {
            null
        }
    }

    private fun emailLookup(context: Context, email: String): String? {
        if (email.isBlank()) return null
        return try {
            val lookup = android.net.Uri.withAppendedPath(
                ContactsContract.CommonDataKinds.Email.CONTENT_LOOKUP_URI,
                android.net.Uri.encode(email),
            )
            context.contentResolver.query(
                lookup,
                arrayOf(ContactsContract.Contacts.DISPLAY_NAME),
                null,
                null,
                null,
            )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
        } catch (_: SecurityException) {
            null
        }
    }

    private fun aggregateName(context: Context, contactId: Long): String? {
        return context.contentResolver.query(
            ContactsContract.Contacts.CONTENT_URI,
            arrayOf(ContactsContract.Contacts.DISPLAY_NAME),
            "${ContactsContract.Contacts._ID}=?",
            arrayOf(contactId.toString()),
            null,
        )?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }
}
