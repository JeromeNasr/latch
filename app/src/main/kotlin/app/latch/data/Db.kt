package app.latch.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.latch.engine.*

/** What the user has recorded about a number. */
data class Person(val key: String, val name: String = "", val note: String = "", val mark: Mark = Mark.NONE)

enum class ListKind { SPAM, NAMES }
data class NumberList(val id: Long, val name: String, val kind: ListKind, val count: Int, val added: Long)
data class Seen(val id: Long, val key: String, val time: Long, val action: Action, val risk: Risk, val reason: String, val end: CallEnd, val out: Boolean)

/** How a call finished, as far as Android tells the call-screening app. */
enum class CallEnd(val about: String = "") { UNKNOWN, MISSED, DECLINED, SHORT("under a minute"), MEDIUM("1 to 2 min"), LONG("over 2 min") }

class Db(context: Context, name: String? = "latch.db") : SQLiteOpenHelper(context, name, null, 2) {
    override fun onConfigure(db: SQLiteDatabase) { db.enableWriteAheadLogging() }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE people(num TEXT PRIMARY KEY, name TEXT NOT NULL, note TEXT NOT NULL, mark INTEGER NOT NULL) WITHOUT ROWID")
        db.execSQL("CREATE TABLE rules(id INTEGER PRIMARY KEY, type TEXT NOT NULL, pattern TEXT NOT NULL, note TEXT NOT NULL, UNIQUE(type, pattern))")
        db.execSQL("CREATE TABLE lists(id INTEGER PRIMARY KEY, name TEXT NOT NULL, kind TEXT NOT NULL, count INTEGER NOT NULL, added INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE entries(num INTEGER, list INTEGER, label TEXT, reports INTEGER NOT NULL, PRIMARY KEY(num, list)) WITHOUT ROWID")
        db.execSQL("CREATE TABLE seen(id INTEGER PRIMARY KEY, num TEXT NOT NULL, time INTEGER NOT NULL, action TEXT NOT NULL, risk TEXT NOT NULL, reason TEXT NOT NULL)")
        db.execSQL("CREATE INDEX seen_time ON seen(time)")
        addCallEnds(db)
    }

    private fun addCallEnds(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE seen ADD COLUMN ending TEXT NOT NULL DEFAULT 'UNKNOWN'")
        db.execSQL("ALTER TABLE seen ADD COLUMN outgoing INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX seen_num ON seen(num, time)")
    }

    /** History older than a year is dropped, so the file never grows without end. */
    override fun onOpen(db: SQLiteDatabase) { if (!db.isReadOnly) db.delete("seen", "time<?", arrayOf("${System.currentTimeMillis() - 365 * Directory.DAY}")) }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) { if (old < 2) addCallEnds(db) }

    // People
    fun person(key: String): Person? = query("SELECT num,name,note,mark FROM people WHERE num=?", key) { it.person() }.firstOrNull()
    fun people(): List<Person> = query("SELECT num,name,note,mark FROM people ORDER BY name COLLATE NOCASE, num") { it.person() }
    private fun Cursor.person() = Person(getString(0), getString(1), getString(2), Mark.entries.getOrElse(getInt(3)) { Mark.NONE })

    fun save(p: Person) {
        if (p.name.isBlank() && p.note.isBlank() && p.mark == Mark.NONE) { writableDatabase.delete("people", "num=?", arrayOf(p.key)); return }
        writableDatabase.replace("people", null, ContentValues().apply {
            put("num", p.key); put("name", p.name.trim()); put("note", p.note.trim()); put("mark", p.mark.ordinal)
        })
    }
    fun mark(key: String, mark: Mark) = save((person(key) ?: Person(key)).copy(mark = mark))

    // Rules
    fun rules(): List<Rule> = query("SELECT id,type,pattern,note FROM rules ORDER BY id DESC") {
        Rule(it.getLong(0), RuleType.entries.find { t -> t.name == it.getString(1) } ?: RuleType.PREFIX, it.getString(2), it.getString(3))
    }
    fun addRule(type: RuleType, pattern: String, note: String = "") = writableDatabase.insertWithOnConflict("rules", null,
        ContentValues().apply { put("type", type.name); put("pattern", pattern.trim()); put("note", note.trim()) }, SQLiteDatabase.CONFLICT_REPLACE)
    fun deleteRule(id: Long) = writableDatabase.delete("rules", "id=?", arrayOf("$id"))

    // Imported lists
    fun lists(): List<NumberList> = query("SELECT id,name,kind,count,added FROM lists ORDER BY added DESC") {
        NumberList(it.getLong(0), it.getString(1), if (it.getString(2) == "NAMES") ListKind.NAMES else ListKind.SPAM, it.getInt(3), it.getLong(4))
    }

    /** Importing a file with the name of an earlier one replaces it, so a refreshed list never piles up. */
    fun importList(name: String, kind: ListKind, result: ListParser.Result): Int {
        val db = writableDatabase
        db.beginTransaction()
        try {
            query("SELECT id FROM lists WHERE name=? AND kind=?", name, kind.name) { it.getLong(0) }.forEach { deleteList(it) }
            val id = db.insertOrThrow("lists", null, ContentValues().apply {
                put("name", name); put("kind", kind.name); put("count", result.entries.size); put("added", System.currentTimeMillis())
            })
            db.compileStatement("INSERT OR REPLACE INTO entries(num,list,label,reports) VALUES(?,?,?,?)").use { st ->
                for (e in result.entries) {
                    st.bindLong(1, e.packed); st.bindLong(2, id)
                    if (e.label == null) st.bindNull(3) else st.bindString(3, e.label!!)
                    st.bindLong(4, e.reports.toLong()); st.executeInsert()
                }
            }
            if (kind == ListKind.SPAM) result.prefixes.forEach { (p, note) -> addRule(RuleType.PREFIX, p, note.orEmpty()) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        return result.entries.size
    }
    fun deleteList(id: Long) { writableDatabase.delete("entries", "list=?", arrayOf("$id")); writableDatabase.delete("lists", "id=?", arrayOf("$id")) }

    fun spamHit(packed: Long): ListHit? = query(
        "SELECT l.name, e.label, e.reports FROM entries e JOIN lists l ON l.id=e.list WHERE e.num=$packed AND l.kind='SPAM' ORDER BY e.reports DESC LIMIT 1"
    ) { ListHit(it.getString(0), it.getString(1), it.getInt(2)) }.firstOrNull()

    fun directoryName(packed: Long): String? = query(
        "SELECT e.label FROM entries e JOIN lists l ON l.id=e.list WHERE e.num=$packed AND l.kind='NAMES' AND e.label IS NOT NULL LIMIT 1"
    ) { it.getString(0) }.firstOrNull()

    // Screening history
    fun recordSeen(key: String, time: Long, v: Verdict, outgoing: Boolean = false) = writableDatabase.insert("seen", null, ContentValues().apply {
        put("num", key); put("time", time); put("action", v.action.name); put("risk", v.risk.name); put("reason", v.reason); put("outgoing", if (outgoing) 1 else 0)
    })
    /** Notes how the latest call with this number finished. */
    fun endCall(key: String, end: CallEnd, since: Long) = writableDatabase.execSQL(
        "UPDATE seen SET ending=? WHERE id=(SELECT id FROM seen WHERE num=? AND time>=? AND action<>'BLOCK' ORDER BY time DESC LIMIT 1) AND ending='UNKNOWN'", arrayOf(end.name, key, since))
    fun lastChecked(): Long? = query("SELECT time FROM seen WHERE outgoing=0 ORDER BY time DESC LIMIT 1") { it.getLong(0) }.firstOrNull()
    fun seenSince(key: String, since: Long) = count("SELECT COUNT(*) FROM seen WHERE num=? AND time>=? AND outgoing=0", key, "$since") > 0
    fun stopped(since: Long = 0) = count("SELECT COUNT(*) FROM seen WHERE action<>'ALLOW' AND time>=?", "$since")
    fun seen(limit: Int = 1000, since: Long = 0, key: String? = null): List<Seen> = query("SELECT id,num,time,action,risk,reason,ending,outgoing FROM seen WHERE time>=$since ${if (key != null) "AND num=?" else ""} ORDER BY time DESC LIMIT $limit", *listOfNotNull(key).toTypedArray()) {
        Seen(it.getLong(0), it.getString(1), it.getLong(2), Action.valueOf(it.getString(3)), Risk.valueOf(it.getString(4)), it.getString(5), CallEnd.entries.find { e -> e.name == it.getString(6) } ?: CallEnd.UNKNOWN, it.getInt(7) == 1)
    }

    private fun count(sql: String, vararg args: String) = readableDatabase.rawQuery(sql, args).use { if (it.moveToFirst()) it.getInt(0) else 0 }
    private fun <T> query(sql: String, vararg args: String, map: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { c -> buildList { while (c.moveToNext()) add(map(c)) } }
}
