package app.latch.data

import android.Manifest.permission.*
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CallLog.Calls
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.PhoneLookup
import android.provider.Telephony.Sms
import android.telephony.TelephonyManager
import app.latch.engine.Action
import app.latch.latch
import app.latch.lite

fun Context.has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

data class Contact(val name: String, val number: String)
data class LoggedCall(val number: String?, val type: Int, val time: Long, val seconds: Long, val cachedName: String?)
data class Text(val sender: String, val body: String, val time: Long, val incoming: Boolean)

/** Read-only access to the phone's own contacts, call log and messages. Without permission, everything is just empty. */
class Phonebook(private val context: Context) {
    private val cr get() = context.contentResolver

    /** Fast single lookup for a ringing call. */
    fun contactName(number: String): String? {
        if (!context.has(READ_CONTACTS)) return null
        val uri = Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        return cr.query(uri, arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }

    fun contacts(): List<Contact> {
        if (!context.has(READ_CONTACTS)) return emptyList()
        return cr.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, Phone.SORT_KEY_PRIMARY)?.use { c ->
            buildList { while (c.moveToNext()) add(Contact(c.getString(0) ?: continue, c.getString(1) ?: continue)) }
        }.orEmpty()
    }

    fun calls(limit: Int = 1000, since: Long = 0): List<LoggedCall> {
        // Lite never opens the call log. It lists the incoming calls it checked itself.
        if (context.lite) return context.latch.db.seen(limit).filter { it.time >= since }.map {
            LoggedCall(it.key.ifEmpty { null }, if (it.action == Action.BLOCK) Calls.BLOCKED_TYPE else Calls.INCOMING_TYPE, it.time, 0, null)
        }
        if (!context.has(READ_CALL_LOG)) return emptyList()
        val cols = arrayOf(Calls.NUMBER, Calls.TYPE, Calls.DATE, Calls.DURATION, Calls.CACHED_NAME, Calls.NUMBER_PRESENTATION)
        return cr.query(Calls.CONTENT_URI, cols, "${Calls.DATE}>=?", arrayOf("$since"), "${Calls.DATE} DESC")?.use { c ->
            buildList {
                while (size < limit && c.moveToNext()) {
                    val shown = c.getInt(5) == Calls.PRESENTATION_ALLOWED
                    add(LoggedCall(c.getString(0)?.takeIf { shown && it.isNotBlank() }, c.getInt(1), c.getLong(2), c.getLong(3), c.getString(4)))
                }
            }
        }.orEmpty()
    }

    fun emergencyCallSince(since: Long): Boolean {
        val tm = context.getSystemService(TelephonyManager::class.java) ?: return false
        return calls(50, since).any { it.type == Calls.OUTGOING_TYPE && it.number != null && runCatching { tm.isEmergencyNumber(it.number) }.getOrDefault(false) }
    }

    fun texts(limit: Int = 1500): List<Text> {
        if (!context.has(READ_SMS)) return emptyList()
        return cr.query(Sms.CONTENT_URI, arrayOf(Sms.ADDRESS, Sms.BODY, Sms.DATE, Sms.TYPE), null, null, "${Sms.DATE} DESC")?.use { c ->
            buildList {
                while (size < limit && c.moveToNext()) add(Text(c.getString(0) ?: continue, c.getString(1).orEmpty(), c.getLong(2), c.getInt(3) == Sms.MESSAGE_TYPE_INBOX))
            }
        }.orEmpty()
    }

    /** Contact names keyed by canonical number, for labelling long lists without a lookup per row. */
    fun nameIndex(): Map<String, String> {
        val numbers = context.latch.numbers
        return contacts().mapNotNull { c -> numbers.key(c.number)?.let { it to c.name } }.toMap()
    }
}
