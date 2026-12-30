package app.latch.data

import android.content.Context
import app.latch.engine.Action
import app.latch.engine.Policy
import app.latch.engine.QuietHours
import org.json.JSONObject

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("latch", Context.MODE_PRIVATE)

    private fun flag(key: String, default: Boolean) = sp.getBoolean(key, default)
    private fun set(key: String, value: Any) = sp.edit().apply {
        when (value) { is Boolean -> putBoolean(key, value); is Int -> putInt(key, value); is Long -> putLong(key, value); else -> putString(key, value.toString()) }
    }.apply()

    var setupDone get() = flag("setupDone", false); set(v) = set("setupDone", v)
    var popup get() = flag("popup", true); set(v) = set("popup", v)
    var popupContacts get() = flag("popupContacts", false); set(v) = set("popupContacts", v)
    var announce get() = flag("announce", false); set(v) = set("announce", v)
    var notifyBlocked get() = flag("notifyBlocked", true); set(v) = set("notifyBlocked", v)
    var askAfter get() = flag("askAfter", true); set(v) = set("askAfter", v)
    var smsAlerts get() = flag("smsAlerts", true); set(v) = set("smsAlerts", v)
    var region get() = sp.getString("region", "")!!; set(v) = set("region", v)
    /** 0 follow system, 1 light, 2 dark */
    var theme get() = sp.getInt("theme", 0); set(v) = set("theme", v)
    /** Unknown caller to ask about once the call ends. */
    var pendingAsk get() = sp.getString("pendingAsk", "")!!; set(v) = set("pendingAsk", v)

    /** Blocking is off until this moment, then comes back by itself. */
    var pausedUntil get() = sp.getLong("pausedUntil", 0); set(v) = set("pausedUntil", v)

    var policy: Policy
        get() = Policy(
            enabled = flag("p.enabled", true),
            spamAction = if (flag("p.silence", false)) Action.SILENCE else Action.BLOCK,
            blockListed = flag("p.listed", true),
            minReports = sp.getInt("p.minReports", 1),
            blockTelemarketing = flag("p.telemarketing", true),
            blockHidden = flag("p.hidden", false),
            blockFailedVerification = flag("p.verification", false),
            blockInvalid = flag("p.invalid", false),
            blockForeign = flag("p.foreign", false),
            blockNeighbour = flag("p.neighbour", false),
            blockPremiumRate = flag("p.premium", false),
            contactsOnly = flag("p.contactsOnly", false),
            allowRepeat = flag("p.repeat", true),
            quiet = QuietHours(flag("p.quiet", false), sp.getInt("p.quietStart", 22 * 60), sp.getInt("p.quietEnd", 7 * 60)),
            myNumber = sp.getString("p.mine", "")!!,
        )
        set(p) {
            sp.edit().putBoolean("p.enabled", p.enabled).putBoolean("p.silence", p.spamAction == Action.SILENCE)
                .putBoolean("p.listed", p.blockListed).putInt("p.minReports", p.minReports)
                .putBoolean("p.telemarketing", p.blockTelemarketing).putBoolean("p.hidden", p.blockHidden)
                .putBoolean("p.verification", p.blockFailedVerification).putBoolean("p.invalid", p.blockInvalid)
                .putBoolean("p.foreign", p.blockForeign).putBoolean("p.neighbour", p.blockNeighbour)
                .putBoolean("p.premium", p.blockPremiumRate).putBoolean("p.contactsOnly", p.contactsOnly)
                .putBoolean("p.repeat", p.allowRepeat).putBoolean("p.quiet", p.quiet.enabled)
                .putInt("p.quietStart", p.quiet.startMinute).putInt("p.quietEnd", p.quiet.endMinute)
                .putString("p.mine", p.myNumber).apply()
        }

    fun toJson() = JSONObject().also { o -> sp.all.filterKeys { it !in transient }.forEach { (k, v) -> o.put(k, v) } }

    fun fromJson(o: JSONObject) {
        val e = sp.edit()
        for (k in o.keys()) {
            if (k in transient) continue
            val v = o.get(k)
            // Reading a value of the wrong type later would crash, so a damaged backup may only fill the type we expect.
            when {
                k in ints -> if (v is Int) e.putInt(k, v)
                k in strings -> if (v is String) e.putString(k, v)
                v is Boolean -> e.putBoolean(k, v)
            }
        }
        e.apply()
    }

    private val ints = setOf("theme", "p.minReports", "p.quietStart", "p.quietEnd")
    private val strings = setOf("region", "p.mine")
    private val transient = setOf("setupDone", "pendingAsk", "pausedUntil")
}
