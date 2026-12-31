package app.latch

import android.Manifest.permission.*
import android.app.Application
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.provider.CallLog.Calls
import android.telephony.TelephonyManager
import android.view.View
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.latch.call.*
import app.latch.data.*
import app.latch.engine.*
import app.latch.ui.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Stands in for the phone's contacts, call log and messages. */
class FakePhone : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, s: String?, a: Array<out String>?, o: String?): MatrixCursor {
        val cols = projection!!
        val c = MatrixCursor(cols)
        fun add(m: Map<String, Any?>) = c.addRow(cols.map { m[it] })
        when {
            uri.authority == "call_log" -> { val since = a?.firstOrNull()?.toLong() ?: 0; calls.filter { it["date"] as Long >= since }.forEach(::add) }
            uri.authority == "sms" -> texts.forEach(::add)
            uri.toString().contains("phone_lookup") -> contacts.filter { Numbers("US").key(it.second) == Numbers("US").key(uri.lastPathSegment) }.forEach { add(mapOf("display_name" to it.first)) }
            else -> contacts.forEach { add(mapOf("display_name" to it.first, "data1" to it.second)) }
        }
        return c
    }
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, v: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        var contacts = listOf<Pair<String, String>>(); var calls = listOf<Map<String, Any?>>(); var texts = listOf<Map<String, Any?>>()
        fun call(n: String?, type: Int, minutesAgo: Int, secs: Int = 0) = mapOf("number" to n.orEmpty(), "type" to type, "date" to System.currentTimeMillis() - minutesAgo * 60_000L, "duration" to secs, "name" to null, "presentation" to if (n == null) 2 else 1)
        fun text(n: String, body: String, minutesAgo: Int, type: Int = 1) = mapOf("address" to n, "body" to body, "date" to System.currentTimeMillis() - minutesAgo * 60_000L, "type" to type)
    }
}

const val SPAMMER = "+18005550199"
const val STRANGER = "+16502530000"
const val FRIEND = "+14155552671"

fun seed(app: LatchApp) {
    shadowOf(app as Application).grantPermissions(READ_CONTACTS, READ_CALL_LOG, READ_PHONE_STATE, CALL_PHONE, POST_NOTIFICATIONS, READ_SMS, RECEIVE_SMS)
    shadowOf(app.getSystemService(TelephonyManager::class.java)).setSimCountryIso("us")
    shadowOf(app.getSystemService(RoleManager::class.java)).apply { addAvailableRole(RoleManager.ROLE_CALL_SCREENING); addHeldRole(RoleManager.ROLE_CALL_SCREENING) }
    for (authority in listOf("com.android.contacts", "call_log", "sms"))
        Robolectric.buildContentProvider(FakePhone::class.java).create(ProviderInfo().apply { this.authority = authority })
    FakePhone.contacts = listOf("Maya Okafor" to "(415) 555-2671", "Dentist" to "+1 212 555 0142", "Theo Lindqvist" to "+46 70 123 45 67")
    FakePhone.calls = listOf(FakePhone.call(FRIEND, Calls.INCOMING_TYPE, 12, 340), FakePhone.call(SPAMMER, Calls.MISSED_TYPE, 55), FakePhone.call(STRANGER, Calls.MISSED_TYPE, 90), FakePhone.call(STRANGER, Calls.MISSED_TYPE, 95),
        FakePhone.call("+12125550142", Calls.OUTGOING_TYPE, 300, 65), FakePhone.call(null, Calls.INCOMING_TYPE, 1500, 8), FakePhone.call("+442079460123", Calls.INCOMING_TYPE, 3000, 75), FakePhone.call("+46701234567", Calls.OUTGOING_TYPE, 9000, 1900))
    FakePhone.texts = listOf(FakePhone.text(FRIEND, "Running ten minutes late, order me a coffee?", 5), FakePhone.text("+13125550177", "USPS: your package is on hold, unpaid fee. Update your address: https://usps-help.top/x", 30),
        FakePhone.text("Google", "G-482910 is your Google verification code.", 40), FakePhone.text("MYBANK", "Your payment of $42.10 was received. Balance $310.00", 400))
    app.db.importList("FTC reports", ListKind.SPAM, ListParser(app.numbers).parse("number,label,count\n$SPAMMER,Warranty robocall,14\n".reader().buffered()))
    app.prefs.setupDone = true
}

@RunWith(RobolectricTestRunner::class)
@Config(application = LatchApp::class, sdk = [36])
class LogicTest {
    private val app get() = RuntimeEnvironment.getApplication() as LatchApp
    @Before fun setUp() = seed(app)
    private fun notes() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.map { it.extras.getString("android.title").orEmpty() }

    @Test fun `ringing calls are judged with real data`() {
        val spam = app.directory.screen(SPAMMER, false)
        assertEquals(Action.BLOCK, spam.verdict.action); assertTrue(spam.verdict.reason, spam.verdict.reason.contains("Warranty robocall"))
        val friend = app.directory.screen("4155552671", false); assertEquals("Maya Okafor", friend.name); assertEquals(Action.ALLOW, friend.verdict.action)
        assertEquals(Action.ALLOW, app.directory.screen(STRANGER, false).verdict.action)
        assertEquals(Action.ALLOW, app.directory.screen(null, false).verdict.action)
        assertEquals(1, app.db.stopped())
    }
    @Test fun `contacts only, then second try`() {
        app.prefs.policy = Policy(contactsOnly = true)
        assertEquals(Action.BLOCK, app.directory.screen(STRANGER, false, 1_000_000_000_000).verdict.action)
        assertEquals(Action.ALLOW, app.directory.screen(STRANGER, false, 1_000_000_060_000).verdict.action)
        assertEquals(Action.BLOCK, app.directory.screen(STRANGER, false, 1_000_009_000_000).verdict.action)
    }
    @Test fun `marks, notes and names persist and clear`() {
        app.db.save(Person(STRANGER, "Plumber", "Fixes boilers")); app.directory.mark(STRANGER, Mark.BLOCKED)
        assertEquals("Plumber", app.db.person(STRANGER)!!.name); assertEquals(Action.BLOCK, app.directory.screen(STRANGER, false).verdict.action)
        app.db.save(Person(STRANGER)); assertNull(app.db.person(STRANGER))
    }
    @Test fun `backup round trip`() {
        app.db.save(Person(STRANGER, "Plumber", "note, with \"quotes\"", Mark.BLOCKED)); app.db.addRule(RuleType.PREFIX, "0899", "Premium")
        app.prefs.policy = Policy(blockHidden = true, minReports = 4); app.prefs.region = "FR"; app.prefs.theme = 2
        val json = app.directory.export()
        app.db.save(Person(STRANGER)); app.db.rules().forEach { app.db.deleteRule(it.id) }; app.prefs.policy = Policy(); app.prefs.region = ""; app.prefs.theme = 0
        app.directory.restore(json)
        assertEquals(Mark.BLOCKED, app.db.person(STRANGER)!!.mark); assertEquals("0899", app.db.rules().single().pattern)
        assertTrue(app.prefs.policy.blockHidden); assertEquals(4, app.prefs.policy.minReports); assertEquals("FR", app.prefs.region); assertEquals(2, app.prefs.theme)
        app.directory.restore("""{"app":"latch","settings":{"p.minReports":"x","theme":true,"region":5,"popup":"no"}}"""); app.prefs.policy; app.prefs.theme; app.prefs.region; app.prefs.popup
        assertThrows(IllegalArgumentException::class.java) { app.directory.restore("{}") }
    }
    @Test fun `shared block list imports again`() {
        app.directory.mark(STRANGER, Mark.BLOCKED); app.db.addRule(RuleType.PREFIX, "+1900", "Premium")
        val r = ListParser(app.numbers).parse(app.directory.exportBlockList().reader().buffered())
        assertEquals(16502530000, r.entries.single().packed); assertEquals("+1900", r.prefixes.single().first)
    }
    @Test fun `reimport replaces and delete removes`() {
        val again = ListParser(app.numbers).parse("+16502530000\n".reader().buffered())
        app.db.importList("FTC reports", ListKind.SPAM, again)
        assertEquals(1, app.db.lists().size); assertNull(app.db.spamHit(18005550199)); assertNotNull(app.db.spamHit(16502530000))
        app.db.deleteList(app.db.lists().single().id); assertNull(app.db.spamHit(16502530000))
    }
    @Test fun `big list imports quickly`() {
        val text = buildString { appendLine("Company_Phone_Number,Subject"); for (i in 0 until 100_000) appendLine("${2_120_000_000L + i},Robocall") }
        val t = System.nanoTime(); val r = ListParser(app.numbers).parse(text.reader().buffered()); app.db.importList("big", ListKind.SPAM, r)
        val ms = (System.nanoTime() - t) / 1_000_000; println("100k import: $ms ms"); assertEquals(100_000, r.entries.size); assertTrue("$ms ms", ms < 30_000)
    }
    @Test fun `imported names identify callers without blocking`() {
        app.db.importList("Town", ListKind.NAMES, ListParser(app.numbers).parse("name,phone\nCity Library,$STRANGER\n".reader().buffered()))
        val c = app.directory.screen(STRANGER, false); assertEquals("City Library", c.name); assertEquals(Action.ALLOW, c.verdict.action)
    }
    @Test fun `asks after an unknown call and block button works`() {
        app.prefs.pendingAsk = STRANGER
        CallStateReceiver().onReceive(app, Intent(TelephonyManager.ACTION_PHONE_STATE_CHANGED).putExtra(TelephonyManager.EXTRA_STATE, TelephonyManager.EXTRA_STATE_IDLE)) // must not crash
        assertEquals("", app.prefs.pendingAsk)
        Notifier.whoWasThat(app, app.directory.identify(STRANGER)); assertTrue(notes().toString(), notes().any { it.startsWith("Who was") })
        Notifier.stopped(app, app.directory.screen(SPAMMER, false)); assertTrue(notes().any { it.startsWith("Blocked:") })
    }
    @Test fun `a name you gave gets past contacts only`() {
        app.prefs.policy = Policy(contactsOnly = true); app.db.save(Person(STRANGER, "Plumber"))
        val c = app.directory.screen(STRANGER, false); assertEquals(Action.ALLOW, c.verdict.action); assertEquals(Risk.KNOWN, c.risk)
    }
    @Test fun `spoken phrases`() {
        assertEquals("Call from Maya Okafor", Announcer.phrase(app.directory.identify(FRIEND)))
        assertEquals("Likely spam call", Announcer.phrase(app.directory.identify(SPAMMER)))
        assertTrue(Announcer.phrase(app.directory.identify("+442079460123")).contains("London"))
    }
    @Test fun `texts are sorted`() {
        val t = loadThreads(app).associate { it.sender to it.verdict.kind }
        assertEquals(mapOf(FRIEND to SmsKind.PERSONAL, "+13125550177" to SmsKind.SPAM, "Google" to SmsKind.CODE, "MYBANK" to SmsKind.MONEY), t)
    }
    private fun ended(number: String?, cause: Int, duration: Int = -1) = CallEndedActivity.ended(app, Intent(android.telecom.TelecomManager.ACTION_POST_CALL)
        .putExtra(android.telecom.TelecomManager.EXTRA_HANDLE, number?.let { Uri.fromParts("tel", it, null) }).putExtra(android.telecom.TelecomManager.EXTRA_DISCONNECT_CAUSE, cause).putExtra(android.telecom.TelecomManager.EXTRA_CALL_DURATION, duration))
    @Test fun `lite learns how calls end`() {
        assumeTrue(app.lite)
        assertEquals("ring", ring(STRANGER)); ended(STRANGER, android.telecom.DisconnectCause.MISSED)
        assertTrue(notes().toString(), notes().any { it.startsWith("Who was") }); assertEquals("", app.prefs.pendingAsk)
        assertEquals(Calls.MISSED_TYPE, app.phonebook.calls().first().type)
        assertEquals("ring", ring(FRIEND)); ended(FRIEND, android.telecom.DisconnectCause.REMOTE, android.telecom.TelecomManager.DURATION_LONG)
        assertEquals("over 2 min", app.phonebook.calls().first().about); assertEquals(1, notes().count { it.startsWith("Who was") })
        assertEquals("ring", ring(null)); ended(null, android.telecom.DisconnectCause.REJECTED); assertEquals(Calls.REJECTED_TYPE, app.phonebook.calls().first().type)
        // With the question switched off, the caller notification goes away with the call. A "Silenced" note stays.
        app.prefs.askAfter = false; ring("+12125550188"); assertTrue(notes().any { "555-0188" in it }); ended("+12125550188", android.telecom.DisconnectCause.REMOTE); assertFalse(notes().any { "555-0188" in it })
        app.prefs.policy = Policy(spamAction = Action.SILENCE); ring(SPAMMER); ended(SPAMMER, android.telecom.DisconnectCause.MISSED); assertTrue(notes().any { it.startsWith("Silenced") })
        ended("garbage", 99); CallEndedActivity.ended(app, Intent()) // must not crash
    }
    @Test fun `lite notes calls you make and expects calls back`() {
        assumeTrue(app.lite)
        app.prefs.policy = Policy(contactsOnly = true, blockForeign = true)
        assertEquals("block", ring("+442079460123"))
        ring("+442079460123", android.telecom.Call.Details.DIRECTION_OUTGOING); repeat(50) { if (app.phonebook.calls().first().type != Calls.OUTGOING_TYPE) java.lang.Thread.sleep(20) }
        assertEquals("+442079460123" to Calls.OUTGOING_TYPE, app.phonebook.calls().first().let { it.number to it.type })
        assertEquals("ring", ring("+442079460123")); assertEquals("block", ring(STRANGER))
        shadowOf(android.os.Looper.getMainLooper()).idleFor(1, java.util.concurrent.TimeUnit.SECONDS); assertEquals("You called them recently. London, United Kingdom (Landline)", org.robolectric.shadows.ShadowToast.getTextOfLatestToast().removePrefix("Unknown caller. "))
        app.directory.recordOutgoing("*100#"); assertEquals(Calls.BLOCKED_TYPE, app.phonebook.calls().first().type)
        app.directory.recordOutgoing("112"); assertEquals("ring", ring(STRANGER))
        assertEquals("ring", ring(SPAMMER)) // a responder may call from any number
    }
    @Test fun `the caller notification never covers the answer button`() {
        fun channel() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.first { "253-0000" in it.extras.getString("android.title").orEmpty() }.channelId
        val keyguard = shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)); val power = shadowOf(app.getSystemService(android.os.PowerManager::class.java))
        val caller = app.directory.identify(STRANGER)
        keyguard.setKeyguardLocked(false); power.turnScreenOn(true); Notifier.incoming(app, caller); assertEquals("incoming_quiet", channel())
        keyguard.setKeyguardLocked(true); Notifier.incoming(app, caller); assertEquals("incoming", channel())
        keyguard.setKeyguardLocked(false); power.turnScreenOn(false); Notifier.incoming(app, caller); assertEquals("incoming", channel())
    }
    @Test fun `pausing lets calls through and ends by itself`() {
        app.prefs.pausedUntil = System.currentTimeMillis() + PAUSE; assertEquals("ring", ring(SPAMMER)); assertTrue(PauseTile.status(app).startsWith("Paused"))
        app.prefs.pausedUntil = System.currentTimeMillis() - 1; assertEquals("block", ring(SPAMMER)); assertEquals("On", PauseTile.status(app))
        assertFalse("pausedUntil" in app.directory.export())
    }
    @Test fun `contacts are read again only after they change`() {
        assertEquals("Maya Okafor", app.phonebook.nameIndex()[FRIEND]); assertSame(app.phonebook.nameIndex(), app.phonebook.nameIndex())
        FakePhone.contacts = listOf("Maya Lind" to "(415) 555-2671"); assertEquals("Maya Okafor", app.phonebook.nameIndex()[FRIEND])
        app.contentResolver.notifyChange(android.provider.ContactsContract.Contacts.CONTENT_URI, null); shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("Maya Lind", app.phonebook.nameIndex()[FRIEND])
    }
    @Test fun `address book is worked through once and kept for the next start`() {
        val file = File(app.cacheDir, "numbers"); file.delete()
        val fresh = Phonebook(app); assertFalse(fresh.indexed); assertNotNull(loadNewest(app)); assertEquals("Maya Okafor", fresh.nameIndex()[FRIEND]); assertTrue(fresh.indexed); assertNull(loadNewest(app))
        file.writeText(file.readText().replace(FRIEND, "+14155550000")) // proves that the kept answer is used
        assertEquals("Maya Okafor", Phonebook(app).nameIndex()["+14155550000"])
        app.prefs.region = "FR"; assertNull(Phonebook(app).nameIndex()["+14155550000"]); app.prefs.region = "" // another home country starts over
        file.writeText("junk\u0000\n\t"); assertEquals("Maya Okafor", Phonebook(app).nameIndex()[FRIEND])
        FakePhone.contacts = FakePhone.contacts + ("Odd" to "\n+1 415 555 2672"); assertEquals("Odd", Phonebook(app).nameIndex()["+14155552672"]); assertEquals("Odd", Phonebook(app).nameIndex()["+14155552672"])
    }
    @Test fun `a country guessed before the SIM is ready is soon replaced`() {
        val tm = shadowOf(app.getSystemService(TelephonyManager::class.java))
        fun later(ms: Long) = org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(ms))
        later(61_000); tm.setSimCountryIso(""); tm.setNetworkCountryIso(""); assertEquals("US", app.homeRegion())
        tm.setSimCountryIso("fr"); later(2_001); assertEquals("FR", app.homeRegion())
        tm.setSimCountryIso("de"); later(30_000); assertEquals("FR", app.homeRegion()); later(31_000); assertEquals("DE", app.homeRegion())
    }
    @Test fun `what was worked out about callers survives a restart`() {
        for (n in listOf(SPAMMER, STRANGER, "+442079460123")) app.db.recordSeen(n, System.currentTimeMillis(), Verdict(Action.ALLOW, Risk.UNKNOWN, ""))
        fun row() = loadCalls(app).first { it.caller.key == "+442079460123" }.caller
        val before = row(); assertTrue(before.place.contains("London"))
        val file = File(app.cacheDir, "callers"); val kept = file.readText(); assertTrue(kept, "London" in kept); file.writeText(kept.replace("London", "Paddington"))
        app.prefs.region = "FR"; assertTrue(row().place.contains("London")) // another home country starts over
        file.writeText(kept.replace("London", "Paddington")); app.prefs.region = ""; val after = row()
        assertTrue(after.place.contains("Paddington")); assertEquals(before.number, after.number); assertEquals(before.verdict, after.verdict)
        file.writeText("junk"); app.prefs.region = "GB"; assertTrue(row().place.contains("London"))
    }
    @Test fun `a call that may ring is let through before history is read`() {
        val heard = mutableListOf<Action>()
        app.directory.screen(STRANGER, false) { heard += it; assertEquals(0, app.db.seen().size) }; app.directory.screen(SPAMMER, false) { heard += it }
        assertEquals(listOf(Action.ALLOW, Action.BLOCK), heard)
        // Something that history excuses is still excused.
        app.prefs.policy = Policy(contactsOnly = true); app.directory.recordOutgoing("+12125550199"); FakePhone.calls = FakePhone.calls + FakePhone.call("+12125550199", Calls.OUTGOING_TYPE, 60, 5)
        assertEquals(Action.ALLOW, app.directory.screen("+12125550199", false).verdict.action); assertEquals(Action.BLOCK, app.directory.screen("+12125550198", false).verdict.action)
    }
    @Test fun `lists and single look-ups agree`() {
        app.directory.mark(STRANGER, Mark.BLOCKED); val known = app.directory.known()
        for (n in listOf(FRIEND, STRANGER, SPAMMER, "+442079460123", "MYBANK", null, "911")) assertEquals(app.directory.identify(n), app.directory.identify(n, known))
        assertEquals("", app.directory.identify(FRIEND, known, placeAnyway = false).place); assertTrue(app.directory.identify("+442079460123", known, placeAnyway = false).place.contains("London"))
    }
    @Test fun `data from version 1 is kept and old history goes`() {
        app.db.close(); app.deleteDatabase("latch.db")
        app.openOrCreateDatabase("latch.db", 0, null).use { d ->
            d.execSQL("CREATE TABLE people(num TEXT PRIMARY KEY, name TEXT NOT NULL, note TEXT NOT NULL, mark INTEGER NOT NULL) WITHOUT ROWID")
            d.execSQL("CREATE TABLE rules(id INTEGER PRIMARY KEY, type TEXT NOT NULL, pattern TEXT NOT NULL, note TEXT NOT NULL, UNIQUE(type, pattern))")
            d.execSQL("CREATE TABLE lists(id INTEGER PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL, count INTEGER NOT NULL, added INTEGER NOT NULL)")
            d.execSQL("CREATE TABLE entries(num INTEGER, list INTEGER, label TEXT, reports INTEGER NOT NULL, PRIMARY KEY(num, list)) WITHOUT ROWID")
            d.execSQL("CREATE TABLE seen(id INTEGER PRIMARY KEY, num TEXT NOT NULL, time INTEGER NOT NULL, action TEXT NOT NULL, risk TEXT NOT NULL, reason TEXT NOT NULL)")
            d.execSQL("CREATE INDEX seen_time ON seen(time)")
            d.execSQL("INSERT INTO people VALUES('$STRANGER','Plumber','',1)")
            for (days in listOf(1, 500)) d.execSQL("INSERT INTO seen(num,time,action,risk,reason) VALUES('$STRANGER',${System.currentTimeMillis() - days * Directory.DAY},'BLOCK','SPAM','x')")
            d.version = 1
        }
        val db = Db(app); assertEquals("Plumber", db.person(STRANGER)!!.name); assertEquals(CallEnd.UNKNOWN, db.seen().single().end); db.close()
    }
    @Test fun `a fake end of call from another app is refused`() {
        assumeTrue(app.lite)
        val a = app.packageManager.resolveActivity(Intent(android.telecom.TelecomManager.ACTION_POST_CALL).setPackage(app.packageName), 0)!!.activityInfo
        assertEquals("android.permission.MODIFY_PHONE_STATE", a.permission)
    }
    /** Drives the real service the way Android does and captures what it answers. */
    private fun ring(number: String?, direction: Int = android.telecom.Call.Details.DIRECTION_INCOMING): String {
        val answers = java.util.concurrent.LinkedBlockingQueue<Any>()
        val type = Class.forName("com.android.internal.telecom.ICallScreeningAdapter")
        val adapter = java.lang.reflect.Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, m, args -> if (m.name == "onScreeningResponse") answers.add(args.last()); null }
        val service = Robolectric.setupService(ScreeningService::class.java)
        org.robolectric.util.ReflectionHelpers.setField(android.telecom.CallScreeningService::class.java, service, "mCallScreeningAdapter", adapter)
        val d = org.robolectric.shadow.api.Shadow.newInstanceOf(android.telecom.Call.Details::class.java)
        org.robolectric.util.ReflectionHelpers.setField(d, "mHandle", number?.let { Uri.fromParts("tel", it, null) })
        org.robolectric.util.ReflectionHelpers.setField(d, "mCallDirection", direction)
        service.onScreenCall(d)
        val r = answers.poll(3, java.util.concurrent.TimeUnit.SECONDS) ?: error("no answer")
        java.lang.Thread.sleep(100); shadowOf(android.os.Looper.getMainLooper()).idle(); assertTrue("answered twice", answers.isEmpty())
        fun flag(n: String) = org.robolectric.util.ReflectionHelpers.callInstanceMethod<Boolean>(r, n)
        return if (flag("shouldDisallowCall")) "block" else if (flag("shouldSilenceCall")) "silence" else "ring"
    }
    @Test fun `service answers android`() {
        assertEquals("block", ring(SPAMMER)); assertTrue(notes().toString(), notes().any { it.startsWith("Blocked:") })
        assertEquals("ring", ring(FRIEND)); assertEquals("ring", ring(STRANGER)); assertEquals(STRANGER, app.prefs.pendingAsk); assertEquals("ring", ring(null))
        app.prefs.policy = Policy(spamAction = Action.SILENCE); assertEquals("silence", ring(SPAMMER))
    }
    @Test fun `a broken database still lets calls ring`() {
        app.db.writableDatabase.execSQL("DROP TABLE people"); assertEquals("ring", ring(SPAMMER))
    }
    @Test fun `opening a file imports it and blocks its numbers`() {
        app.db.lists().forEach { app.db.deleteList(it.id) }
        val uri = Uri.parse("content://downloads/spam.csv")
        shadowOf(app.contentResolver).registerInputStream(uri, "number,label,count\n$SPAMMER,Warranty robocall,14\n".byteInputStream())
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        MainActivity::class.java.getDeclaredMethod("import", Uri::class.java, ListKind::class.java).apply { isAccessible = true }.invoke(activity, uri, ListKind.SPAM)
        repeat(50) { if (app.db.lists().isEmpty()) java.lang.Thread.sleep(50) }
        assertEquals(1, app.db.lists().single().count); assertEquals("block", ring("8005550199"))
    }
    @Test fun `app has no network permission`() {
        val p = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions!!.toList()
        assertFalse(p.toString(), INTERNET in p); assertFalse(ACCESS_NETWORK_STATE in p)
    }
    @Test fun `lite asks only for contacts and notifications`() {
        assumeTrue(app.lite)
        val p = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions!!.filter { it.startsWith("android.permission.") }
        assertEquals(setOf(READ_CONTACTS, POST_NOTIFICATIONS), p.toSet() - "android.permission.REORDER_TASKS")
        shadowOf(app as Application).denyPermissions(READ_CALL_LOG, READ_PHONE_STATE, CALL_PHONE)
        assertEquals("ring", ring(STRANGER)); assertEquals("block", ring(SPAMMER))
        assertTrue(notes().toString(), notes().any { "253-0000" in it }); assertTrue(notes().any { it.startsWith("Blocked:") })
        assertEquals(listOf(SPAMMER to Calls.BLOCKED_TYPE, STRANGER to Calls.INCOMING_TYPE), app.phonebook.calls().map { it.number to it.type })
    }
    @Test fun `only the full build touches texts`() {
        val info = app.packageManager.getPackageInfo(app.packageName, android.content.pm.PackageManager.GET_PERMISSIONS or android.content.pm.PackageManager.GET_RECEIVERS)
        assertEquals(app.readsTexts, info.requestedPermissions!!.any { "SMS" in it })
        assertEquals(app.readsTexts, info.receivers!!.any { it.name.endsWith("SmsReceiver") })
    }
}

private const val SCREEN = "w400dp-h860dp-xhdpi"

abstract class ScreenBase {
    @get:Rule val ui = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    protected val app get() = RuntimeEnvironment.getApplication() as LatchApp
    @Before fun setUp() {
        seed(app)
        // Lite has no call log to read, so give it calls it checked itself.
        if (app.lite) listOf(FRIEND to 12, SPAMMER to 55, STRANGER to 90, "+442079460123" to 3000).forEach { (n, minutes) -> app.db.recordSeen(n, System.currentTimeMillis() - minutes * 60_000L, Verdict(Action.ALLOW, Risk.UNKNOWN, "")) }
    }

    protected fun shot(name: String) {
        repeat(6) { ui.waitForIdle(); java.lang.Thread.sleep(40) }
        val v = ui.activity.window.decorView
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); ui.runOnUiThread { v.draw(Canvas(b)) }
        File("build/shots").apply { mkdirs() }; File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    /** Menus are windows of their own, so draw every window. */
    protected fun shotScreen(name: String) {
        repeat(6) { ui.waitForIdle(); java.lang.Thread.sleep(40) }
        val b = Bitmap.createBitmap(ui.activity.window.decorView.width, ui.activity.window.decorView.height, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        ui.runOnUiThread { android.view.inspector.WindowInspector.getGlobalWindowViews().forEach { v -> val at = IntArray(2); v.getLocationOnScreen(at); c.save(); c.translate(at[0].toFloat(), at[1].toFloat()); v.draw(c); c.restore() } }
        File("build/shots").apply { mkdirs() }; File("build/shots/$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    protected fun wait(text: String) = ui.waitUntil(8000) { ui.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty() }
    protected fun start(theme: Int = 1, route: String = "calls") = ui.setContent { val t = app.changes; LatchTheme(theme) { t.hashCode(); Root(null, {}, { _, _ -> }, route) } }

}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = LatchApp::class, sdk = [36], qualifiers = SCREEN)
class ScreenTest : ScreenBase() {
    @Test fun `calls, details and blocking`() {
        start(); wait("Maya Okafor"); wait("Warranty robocall"); shot("calls")
        ui.onNodeWithText("(650) 253-0000", substring = true).performClick(); wait("Block this number"); shot("number")
        ui.onNodeWithText("Block this number").performClick(); wait("Unblock"); assertEquals(Mark.BLOCKED, app.db.person(STRANGER)!!.mark)
        ui.onNodeWithText("Add a name or note").performClick(); wait("Name and note"); shot("edit"); ui.onNodeWithText("Name").performTextInput("Garage"); ui.onNodeWithText("Save").performClick(); wait("Garage")
        ui.onNodeWithContentDescription("Back").performClick(); wait("Garage")
    }
    @Test fun `holding a call offers actions`() {
        start(); wait("Maya Okafor"); ui.onNodeWithText("(650) 253-0000", substring = true).performTouchInput { longClick() }; wait("Copy number"); shotScreen("quick")
        ui.onNodeWithText("Block this number").performClick(); ui.waitUntil(8000) { app.db.person(STRANGER)?.mark == Mark.BLOCKED }; ui.waitForIdle(); assertTrue(ui.onAllNodesWithText("Copy number").fetchSemanticsNodes().isEmpty())
    }
    @Test fun `shortcuts open only their own pages`() {
        val at = mutableStateOf<Intent?>(Intent().putExtra("open", "settings")); ui.setContent { LatchTheme(1) { Root(at.value, { at.value = null }, { _, _ -> }) } }
        wait("Maya Okafor"); assertTrue(ui.onAllNodesWithText("Permissions").fetchSemanticsNodes().isEmpty())
        at.value = Intent().putExtra("open", "keypad"); wait("Who is it?"); at.value = Intent().putExtra("open", "check"); wait("message")
    }
    @Test fun `shortcut icons draw`() {
        val b = Bitmap.createBitmap(330, 110, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        listOf(R.drawable.ic_sc_keypad, R.drawable.ic_sc_check, R.drawable.ic_sc_protection).forEachIndexed { i, id -> app.getDrawable(id)!!.apply { setBounds(5 + i * 110, 5, 105 + i * 110, 105); draw(c) } }
        assertNotEquals(0, b.getPixel(55, 10)); File("build/shots").mkdirs(); File("build/shots/shortcuts.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun `search finds and looks up`() {
        start(); wait("Maya Okafor"); ui.onNode(hasSetTextAction()).performTextInput("theo"); wait("Theo Lindqvist")
        ui.onNodeWithContentDescription("Clear search").performClick(); ui.onNode(hasSetTextAction()).performTextInput("+81 3 1234 5678"); wait("Japan"); shot("search")
    }
    @Test fun `keypad finds by letters`() {
        start(); wait("Maya"); ui.onNodeWithText("Keypad").performClick(); listOf("6", "2", "9", "2").forEach { ui.onNodeWithText(it).performClick() }; wait("Maya Okafor"); shot("keypad")
        ui.onNodeWithContentDescription("Delete").performClick(); wait("629")
    }
    @Test fun `texts and thread`() {
        assumeTrue(app.readsTexts)
        start(); wait("Maya"); ui.onNodeWithText("Texts").performClick(); wait("Running ten"); ui.onNodeWithText("Spam", substring = true).performScrollTo().performClick(); wait("unusual web"); shot("texts")
        ui.onNodeWithText("unusual web", substring = true).performClick(); wait("Looks like a scam"); shot("thread")
    }
    @Test fun `protection switches save`() {
        app.directory.screen(SPAMMER, false)
        start(); wait("Maya"); ui.onNodeWithText("Protection").performClick(); wait("Latched"); wait("1 unwanted call"); shot("protection")
        ui.onNodeWithText("Hidden numbers").performScrollTo().performClick(); ui.waitForIdle(); assertTrue(app.prefs.policy.blockHidden)
        ui.onNodeWithText("Quiet hours").performScrollTo().performClick(); wait("From"); shot("protection2"); assertTrue(app.prefs.policy.quiet.enabled)
        ui.onNodeWithContentDescription("Call blocking").performScrollTo().performClick(); wait("Unlatched"); assertFalse(app.prefs.policy.enabled); shot("unlatched")
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = LatchApp::class, sdk = [36], qualifiers = SCREEN)
class MoreScreensTest : ScreenBase() {
    @Test fun `patterns, people and lists`() {
        start(); wait("Maya"); ui.onNodeWithText("Protection").performClick(); wait("Number patterns"); ui.onNodeWithText("Number patterns").performScrollTo().performClick()
        wait("Block a whole range"); ui.onAllNodesWithText("Add pattern")[0].performClick(); ui.onNodeWithText("Digits").performTextInput("0899"); shot("addrule"); ui.onNodeWithText("Add").performClick(); wait("0899")
        assertEquals("0899", app.db.rules().single().pattern)
        ui.onNodeWithContentDescription("Back").performClick(); ui.onNodeWithText("Spam lists and caller names").performScrollTo().performClick(); wait("FTC reports"); shot("lists")
        ui.onNodeWithContentDescription("Back").performClick(); app.directory.mark(STRANGER, Mark.BLOCKED); ui.onNodeWithText("Blocked and allowed numbers").performScrollTo().performClick(); wait("253-0000")
        ui.onNodeWithText("Block number").performClick(); wait("Block a number"); ui.onNodeWithText("Phone number").performTextInput("2125550188"); wait("+12125550188"); ui.onNodeWithText("Block").performClick(); wait("(212) 555-0188")
    }
    @Test fun `settings, fake call and setup`() {
        start(); wait("Maya"); ui.onNodeWithContentDescription("Settings").performClick(); wait("Show who is calling"); shot("settings")
        ui.onNodeWithText("Permissions").performScrollTo().performClick(); wait("Restricted setting"); shot("setup")
    }
    @Test fun `lite offers nothing it cannot do`() {
        assumeTrue(app.lite)
        start(); wait("Maya"); ui.onNodeWithText("Missed").assertDoesNotExist(); shot("lite_calls")
        ui.onNodeWithText("Protection").performClick(); wait("Latched"); ui.onNodeWithText("reports that call to Latch", substring = true).performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Calls").performClick(); wait("Maya"); ui.onNodeWithContentDescription("Settings").performClick(); wait("Show who is calling"); shot("lite_settings")
        listOf("Fake a call", "Say the caller's name", "Ask who an unknown caller was").forEach { ui.onNodeWithText(it).assertExists() }
        ui.onNodeWithText("Permissions").performScrollTo().performClick(); wait("Restricted setting"); ui.onNodeWithText("Show over other apps").assertDoesNotExist(); ui.onNodeWithText("Keep Latch running").performScrollTo(); shot("lite_setup")
        ui.onNodeWithText("Show me an example").performScrollTo().performClick()
        ui.waitUntil(3000) { shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.any { "Example caller" == it.extras.getString("android.title") } }
    }
    @Test fun `pause button`() {
        start(route = "protection"); wait("Pause for 1 hour"); ui.onNodeWithText("Pause for 1 hour").performClick(); wait("Every call rings until"); shot("paused"); assertTrue(app.prefs.pausedUntil > System.currentTimeMillis())
        ui.onNodeWithText("Resume now").performClick(); wait("Latched"); assertEquals(0, app.prefs.pausedUntil)
    }
    @Test fun `check a message`() {
        val scam = "USPS: your package is on hold. Verify your address: https://usps-help.top/x or call 1-800-555-0199"
        ui.setContent { LatchTheme(1) { Root(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, scam), {}, { _, _ -> }) } }
        wait("Looks like a scam"); wait("usps-help.top"); wait("(800) 555-0199"); shot("check")
        ui.onNodeWithText("Clear").performClick(); ui.onNode(hasSetTextAction()).performTextInput("Lunch at noon?"); wait("No warning signs found"); shot("check_ok")
    }
    @Test fun `a shared number opens its page`() {
        ui.setContent { LatchTheme(1) { Root(Intent(Intent.ACTION_PROCESS_TEXT).putExtra(Intent.EXTRA_PROCESS_TEXT, " (650) 253-0000 "), {}, { _, _ -> }) } }
        wait("Block this number")
    }
    @Test fun `fake call waits in the dark`() {
        var due = false; val dark = ArrayList<Boolean>()
        ui.mainClock.autoAdvance = false
        ui.setContent { FakeCallWait(android.os.SystemClock.elapsedRealtime() + 6000, { dark += it }, {}, { due = true }) }
        ui.mainClock.advanceTimeBy(100); ui.onNodeWithText("Your phone will ring soon").assertExists()
        ui.mainClock.advanceTimeBy(4100); ui.onNodeWithText("Your phone will ring soon").assertDoesNotExist(); assertEquals(true, dark.last()); assertFalse(due)
        ui.mainClock.advanceTimeBy(2500); assertTrue(due)
    }
    @Test fun `caller pictures`() {
        val b = Bitmap.createBitmap(500, 120, Bitmap.Config.ARGB_8888); val c = Canvas(b); c.drawColor(-1)
        listOf(FRIEND, STRANGER, SPAMMER).forEachIndexed { i, n -> c.drawBitmap(Notifier.avatar(app, app.directory.identify(n)), 10f + i * 120, 10f, null) }
        File("build/shots").mkdirs(); File("build/shots/avatars.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun `calls-only build never mentions texts`() {
        assumeTrue(!app.readsTexts)
        start(); wait("Maya"); ui.onNodeWithText("Texts").assertDoesNotExist(); shot("calls_only")
        ui.onNodeWithContentDescription("Settings").performClick(); wait("Show who is calling"); ui.onNodeWithText("Warn about scam texts").assertDoesNotExist()
        ui.onNodeWithText("Permissions").performScrollTo().performClick(); wait("Restricted setting"); ui.onNodeWithText("Texts (optional)").assertDoesNotExist(); shot("calls_only_setup")
    }
    @Test fun `first start`() { app.prefs.setupDone = false; start(); wait("Start using Latch"); shot("welcome"); ui.onNodeWithText("Start using Latch").performClick(); wait("Maya Okafor") }
    @Test fun `fake call answers`() { ui.setContent { FakeCallScreen("Home", {}, {}) }; shot("fake"); ui.onNodeWithContentDescription("Answer").performClick(); wait("0:0") }
    @Test fun `dark theme`() { start(2); wait("Maya Okafor"); shot("dark_calls"); ui.onNodeWithText("Protection").performClick(); wait("atched"); shot("dark_protection") }

    @Test fun `caller popup`() {
        for ((name, n) in listOf("spam" to SPAMMER, "unknown" to STRANGER, "contact" to FRIEND)) {
            val v = CallerPopup.build(ui.activity, app.directory.identify(n))
            v.measure(View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED); v.layout(0, 0, 800, v.measuredHeight)
            val b = Bitmap.createBitmap(800, v.measuredHeight, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
            File("build/shots").mkdirs(); File("build/shots/popup_$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
