package app.latch.data

import android.Manifest.permission.*
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CallLog.Calls
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.PhoneLookup
import android.provider.Telephony.Sms
import android.telephony.TelephonyManager
import app.latch.engine.Action
import app.latch.engine.Numbers
import app.latch.latch
import app.latch.lite

fun Context.has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

data class Contact(val name: String, val number: String)
data class LoggedCall(val number: String?, val type: Int, val time: Long, val seconds: Long, val cachedName: String?, val about: String = "")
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

    /** Kept until the phone reports a change, because reading and sorting out thousands of contacts is the slowest thing this app does. */
    @Volatile private var kept: List<Contact>? = null
    @Volatile private var keptNames: Pair<Numbers, Map<String, String>>? = null
    private val watcher by lazy {
        object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { kept = null; keptNames = null; context.latch.changed() }
        }.also { cr.registerContentObserver(ContactsContract.Contacts.CONTENT_URI, true, it) }
    }

    fun contacts(): List<Contact> {
        if (!context.has(READ_CONTACTS)) return emptyList()
        if (runCatching { watcher }.isFailure) return readContacts()
        return kept ?: readContacts().also { kept = it }
    }

    private fun readContacts(): List<Contact> {
        return cr.query(Phone.CONTENT_URI, arrayOf(Phone.DISPLAY_NAME, Phone.NUMBER), null, null, Phone.SORT_KEY_PRIMARY)?.use { c ->
            buildList { while (c.moveToNext()) add(Contact(c.getString(0) ?: continue, c.getString(1) ?: continue)) }
        }.orEmpty()
    }

    fun calls(limit: Int = 1000, since: Long = 0, key: String? = null): List<LoggedCall> {
        // Lite never opens the call log. It lists the calls Android showed it.
        if (context.lite) return context.latch.db.seen(limit, since, key).map {
            val type = when {
                it.out -> Calls.OUTGOING_TYPE
                it.action == Action.BLOCK -> Calls.BLOCKED_TYPE
                it.end == CallEnd.MISSED -> Calls.MISSED_TYPE
                it.end == CallEnd.DECLINED -> Calls.REJECTED_TYPE
                else -> Calls.INCOMING_TYPE
            }
            LoggedCall(it.key.ifEmpty { null }, type, it.time, 0, null, it.end.about)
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

    fun dialledSince(since: Long): List<Pair<String, Long>> = calls(1000, since).filter { it.type == Calls.OUTGOING_TYPE && it.number != null }.map { it.number!! to it.time }

    fun isEmergency(number: String): Boolean = number in EMERGENCY ||
        runCatching { context.getSystemService(TelephonyManager::class.java).isEmergencyNumber(number) }.getOrDefault(false)

    fun texts(limit: Int = 1500): List<Text> {
        if (!context.has(READ_SMS)) return emptyList()
        return cr.query(Sms.CONTENT_URI, arrayOf(Sms.ADDRESS, Sms.BODY, Sms.DATE, Sms.TYPE), null, null, "${Sms.DATE} DESC")?.use { c ->
            buildList {
                while (size < limit && c.moveToNext()) add(Text(c.getString(0) ?: continue, c.getString(1).orEmpty(), c.getLong(2), c.getInt(3) == Sms.MESSAGE_TYPE_INBOX))
            }
        }.orEmpty()
    }

    /** Contact names keyed by canonical number, for labelling long lists without a lookup per row. */
    @Synchronized fun nameIndex(): Map<String, String> {
        val numbers = context.latch.numbers; val people = contacts()
        keptNames?.let { (n, map) -> if (n === numbers && kept != null) return map }
        val known = HashMap<String, String>(people.size * 2)
        for (l in keys.read(numbers.home)) { val at = l.lastIndexOf('\t'); if (at > 0) known[l.substring(0, at)] = l.substring(at + 1) }
        val now = HashMap<String, String>(people.size * 2); val names = HashMap<String, String>(people.size * 2)
        for (c in people) {
            val key = now.getOrPut(c.number) { known[c.number] ?: numbers.key(c.number).orEmpty() }
            if (key.isNotEmpty()) names[key] = c.name
        }
        if (now != known) keys.write(numbers.home, now.map { (raw, key) -> "$raw\t$key" })
        keptNames = numbers to names
        return names
    }

    /** False until the address book has been worked through once, which takes a while the very first time. */
    val indexed get() = keptNames != null || keys.exists

    /** How each number in the address book reads in its canonical form. */
    private val keys = Kept(context, "numbers")

    /** Emergency numbers used in many countries, in case the phone can't say. The phone's own list covers the rest. */
    private companion object { val EMERGENCY = setOf("112", "911", "999", "000") }
}
