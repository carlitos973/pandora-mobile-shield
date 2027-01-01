package com.squeezecoin.pandorashield.call

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import com.squeezecoin.pandorashield.PandoraApp
import kotlinx.coroutines.launch

/** In-memory contact names so a VoIP notification does not query contacts itself. */
object ContactNameCache {
    @Volatile private var records: List<ContactNameRecord> = emptyList()
    @Volatile private var started = false

    fun snapshot(): List<ContactNameRecord> = records

    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        refresh(app)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                PandoraApp.instance.appScope.launch { refresh(app) }
            }
        }
        try {
            app.contentResolver.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, observer)
        } catch (_: SecurityException) {
        }
    }

    fun refresh(context: Context) {
        val grouped = LinkedHashMap<Long, Pair<String, MutableList<String>>>()
        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                ),
                null,
                null,
                null,
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numberIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    if (idIdx < 0 || nameIdx < 0) continue
                    val id = cursor.getLong(idIdx)
                    val name = cursor.getString(nameIdx).orEmpty()
                    val number = if (numberIdx >= 0) cursor.getString(numberIdx).orEmpty() else ""
                    val row = grouped.getOrPut(id) { name to mutableListOf() }
                    if (number.isNotBlank()) row.second += number
                }
            }
        } catch (_: SecurityException) {
            records = emptyList()
            return
        }
        records = grouped.map { (id, row) -> ContactNameRecord(id, row.first, row.second) }
    }
}
