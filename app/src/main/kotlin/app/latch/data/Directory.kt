package app.latch.data

import app.latch.LatchApp
import app.latch.engine.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread

/** One caller, as shown anywhere in the app. */
data class Caller(
    val raw: String?,
    val number: CallerNumber?,
    val name: String?,
    val verdict: Verdict,
    val place: String,
    val person: Person?,
    val isContact: Boolean,
) {
    val key get() = number?.key ?: raw.orEmpty()
    val pretty get() = number?.pretty ?: raw?.takeIf { it.isNotBlank() } ?: "Hidden number"
    val title get() = name ?: pretty
    val risk get() = verdict.risk
}

class Directory(private val app: LatchApp) {
    private val db get() = app.db

    /** Everything that is the same for every caller, read once before going through a list of them. */
    class Known(val names: Map<String, String>?, val rules: List<Rule>, val people: Map<String, Person>, val policy: Policy, val spamLists: Boolean, val nameLists: Boolean)

    private val callers = Kept(app, "callers")
    @Volatile private var recalled: Numbers? = null
    private val about get() = "${app.numbers.home} ${Locale.getDefault()}"
    private var saved = emptySet<String>()

    /** Takes back what was worked out about recent callers before the last restart. */
    @Synchronized private fun recall() {
        val numbers = app.numbers; if (recalled === numbers) return
        val lines = callers.read(about); numbers.recall(lines)
        saved = lines.mapTo(HashSet()) { it.substringBefore('\t') }; recalled = numbers
    }
    @Synchronized fun keep(raws: Set<String>) {
        val numbers = app.numbers; val real = raws.filterTo(HashSet()) { numbers.parse(it) != null }
        if (saved == real) return
        callers.write(about, numbers.export(real)); saved = real
    }

    fun known(names: Map<String, String>? = app.phonebook.nameIndex()): Known {
        recall()
        val lists = db.lists()
        return Known(names, db.rules(), db.people().associateBy { it.key }, app.prefs.policy.copy(enabled = false), lists.any { it.kind == ListKind.SPAM }, lists.any { it.kind == ListKind.NAMES })
    }

    /** [placeAnyway] false skips looking up where a number is from when its owner's name is known. */
    fun identify(raw: String?, known: Known = known(null), cachedName: String? = null, placeAnyway: Boolean = true): Caller {
        val core = app.core(); val n = core.numbers.parse(raw)
        val person = n?.let { known.people[it.key] }
        val (f, found) = facts(raw, n, person, known.rules, known.spamLists, known.nameLists) { if (known.names != null) known.names[n!!.key] else contactName(raw) }
        val name = found ?: cachedName?.takeIf { it.isNotBlank() }
        val place = if (n != null && (name == null || placeAnyway)) core.numbers.describe(n) else ""
        return Caller(raw, n, name, core.decider.decide(f, known.policy), place, person, f.isContact)
    }

    private fun contactName(raw: String?) = if (raw == null) null else runCatching { app.phonebook.contactName(raw) }.getOrNull()

    /**
     * The decision for a call that is ringing right now. [decided] hears it at once, before the slower work of
     * writing history and looking up the place, because the phone stays silent until then.
     */
    fun screen(raw: String?, verificationFailed: Boolean, now: Long = System.currentTimeMillis(), decided: (Action) -> Unit = {}): Caller {
        // The address book is another app that may have to start first, so ask it while the number is being worked out here.
        val contact = FutureTask { contactName(raw) }.also { thread(isDaemon = true, block = it::run) }
        val policy = app.prefs.policy.let { if (app.prefs.pausedUntil > now) it.copy(enabled = false) else it }
        val core = app.core(); val n = core.numbers.parse(raw); val key = n?.key.orEmpty()
        val person = n?.let { db.person(it.key) }
        val (known, name) = facts(raw, n, person, db.rules()) { contact.get() }
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val base = known.copy(verificationFailed = verificationFailed, minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE))
        // What follows can only let more calls through. One that may ring already needn't wait for it.
        val rings = core.decider.decide(base, policy).action == Action.ALLOW
        if (rings) decided(Action.ALLOW)
        val dialled = runCatching { app.phonebook.dialledSince(now - 2 * DAY) }.getOrDefault(emptyList()).distinctBy { it.first }
        val f = base.copy(
            repeated = key.isNotEmpty() && db.seenSince(key, now - REPEAT_WINDOW),
            emergencyRecent = dialled.any { (n, time) -> time >= now - DAY && app.phonebook.isEmergency(n) },
            dialled = key.isNotEmpty() && dialled.any { (n, _) -> n == key || core.numbers.key(n) == key },
        )
        val v = core.decider.decide(f, policy).let { if (rings) it.copy(action = Action.ALLOW) else it }
        if (!rings) decided(v.action)
        db.recordSeen(key, now, v)
        return Caller(raw, n, name, v, n?.let(core.numbers::describe).orEmpty(), person, f.isContact)
    }

    /** Android shows the call-screening app outgoing calls too. Lite has no other way to know about them. */
    fun recordOutgoing(raw: String, now: Long = System.currentTimeMillis()) {
        if ('*' in raw || '#' in raw) return
        db.recordSeen(app.numbers.key(raw) ?: return, now, Verdict(Action.ALLOW, Risk.KNOWN, ""), outgoing = true)
    }

    private fun facts(raw: String?, n: CallerNumber?, person: Person?, rules: List<Rule>, spamLists: Boolean = true, nameLists: Boolean = true, contactName: () -> String?): Pair<Facts, String?> {
        // Business senders such as "MYBANK" have no digits but are not hidden numbers.
        if (n == null) return Facts(null) to null
        val contact = contactName()
        val hit = if (spamLists) n.packed?.let(db::spamHit) else null
        val given = person?.name?.takeIf { it.isNotBlank() }
        val listed = if (contact == null && given == null && nameLists) n.packed?.let(db::directoryName) else null
        val name = contact ?: given ?: listed
        return Facts(n, contact != null, given != null, listed != null, person?.mark ?: Mark.NONE, rules.firstOrNull { it.matches(n, app.numbers) }, hit) to name
    }

    fun mark(key: String, mark: Mark) { db.mark(key, mark); app.changed() }

    // Backup: everything typed or chosen by hand. Imported lists stay out because the original files still exist.
    fun export(): String = JSONObject().apply {
        put("app", "latch"); put("version", 1); put("settings", app.prefs.toJson())
        put("people", JSONArray(db.people().map { JSONObject().put("number", it.key).put("name", it.name).put("note", it.note).put("mark", it.mark.name) }))
        put("rules", JSONArray(db.rules().map { JSONObject().put("type", it.type.name).put("pattern", it.pattern).put("note", it.note) }))
    }.toString(2)

    fun restore(text: String): Int {
        val o = JSONObject(text)
        require(o.optString("app") == "latch") { "Not a Latch backup" }
        val people = o.optJSONArray("people") ?: JSONArray()
        for (i in 0 until people.length()) people.getJSONObject(i).let { p ->
            db.save(Person(p.getString("number"), p.optString("name"), p.optString("note"), Mark.entries.find { it.name == p.optString("mark") } ?: Mark.NONE))
        }
        val rules = o.optJSONArray("rules") ?: JSONArray()
        for (i in 0 until rules.length()) rules.getJSONObject(i).let { r ->
            db.addRule(RuleType.entries.find { it.name == r.optString("type") } ?: RuleType.PREFIX, r.getString("pattern"), r.optString("note"))
        }
        o.optJSONObject("settings")?.let(app.prefs::fromJson)
        app.changed()
        return people.length() + rules.length()
    }

    /** Blocked numbers and prefixes as a CSV that another Latch user, or any spreadsheet, can open. */
    fun exportBlockList(): String = buildString {
        appendLine("number,label")
        fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""
        db.people().filter { it.mark == Mark.BLOCKED }.forEach { appendLine("${it.key},${q(it.name)}") }
        db.rules().filter { it.type == RuleType.PREFIX }.forEach { appendLine("${it.pattern}*,${q(it.note)}") }
    }

    companion object { const val REPEAT_WINDOW = 3 * 60_000L; const val DAY = 24 * 60 * 60_000L }
}
