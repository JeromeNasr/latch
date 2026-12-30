package app.latch.data

import app.latch.LatchApp
import app.latch.engine.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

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

    fun identify(raw: String?, contactNames: Map<String, String>? = null, rules: List<Rule> = db.rules(), cachedName: String? = null): Caller {
        val (f, name) = facts(raw, contactNames, rules)
        val v = app.core().decider.decide(f, app.prefs.policy.copy(enabled = false))
        return Caller(raw, f.number, name ?: cachedName?.takeIf { it.isNotBlank() }, v, f.number?.let(app.numbers::describe).orEmpty(),
            f.number?.let { db.person(it.key) }, f.isContact)
    }

    /**
     * The decision for a call that is ringing right now. [decided] hears it at once, before the slower work of
     * writing history and looking up the place, because the phone stays silent until then.
     */
    fun screen(raw: String?, verificationFailed: Boolean, now: Long = System.currentTimeMillis(), decided: (Action) -> Unit = {}): Caller {
        val policy = app.prefs.policy.let { if (app.prefs.pausedUntil > now) it.copy(enabled = false) else it }
        val (base, name) = facts(raw, null, db.rules())
        val key = base.number?.key.orEmpty()
        val dialled = runCatching { app.phonebook.dialledSince(now - 2 * DAY) }.getOrDefault(emptyList())
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val f = base.copy(
            verificationFailed = verificationFailed,
            repeated = key.isNotEmpty() && db.seenSince(key, now - REPEAT_WINDOW),
            emergencyRecent = dialled.any { (n, time) -> time >= now - DAY && app.phonebook.isEmergency(n) },
            dialled = key.isNotEmpty() && dialled.any { (n, _) -> n == key || app.numbers.key(n) == key },
            minuteOfDay = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE),
        )
        val v = app.core().decider.decide(f, policy)
        decided(v.action)
        db.recordSeen(key, now, v)
        return Caller(raw, f.number, name, v, f.number?.let(app.numbers::describe).orEmpty(), f.number?.let { db.person(it.key) }, f.isContact)
    }

    /** Android shows the call-screening app outgoing calls too. Lite has no other way to know about them. */
    fun recordOutgoing(raw: String, now: Long = System.currentTimeMillis()) {
        if ('*' in raw || '#' in raw) return
        db.recordSeen(app.numbers.key(raw) ?: return, now, Verdict(Action.ALLOW, Risk.KNOWN, ""), outgoing = true)
    }

    private fun facts(raw: String?, contactNames: Map<String, String>?, rules: List<Rule>): Pair<Facts, String?> {
        val numbers = app.numbers
        val n = numbers.parse(raw)
        // Business senders such as "MYBANK" have no digits but are not hidden numbers.
        if (n == null) return Facts(null) to null
        val contact = if (contactNames != null) contactNames[n.key] else runCatching { app.phonebook.contactName(raw!!) }.getOrNull()
        val person = db.person(n.key)
        val hit = n.packed?.let(db::spamHit)
        val given = person?.name?.takeIf { it.isNotBlank() }
        val listed = if (contact == null && given == null) n.packed?.let(db::directoryName) else null
        val name = contact ?: given ?: listed
        return Facts(n, contact != null, given != null, listed != null, person?.mark ?: Mark.NONE, rules.firstOrNull { it.matches(n, numbers) }, hit) to name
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
