package app.latch.engine

enum class Action { ALLOW, SILENCE, BLOCK }
enum class Risk { TRUSTED, KNOWN, UNKNOWN, SUSPICIOUS, SPAM }
enum class Mark { NONE, BLOCKED, ALLOWED }

enum class RuleType(val title: String) { PREFIX("Starts with"), CONTAINS("Contains"), WILDCARD("Matches pattern") }

data class Rule(val id: Long, val type: RuleType, val pattern: String, val note: String = "") {
    private val p by lazy(LazyThreadSafetyMode.PUBLICATION) { pattern.filter { it.isDigit() || it == '+' || it == '*' || it == '#' || it == '?' } }
    private val rx by lazy(LazyThreadSafetyMode.PUBLICATION) { Regex(p.map { c -> when (c) { '*' -> ".*"; '#', '?' -> "\\d"; '+' -> "\\+"; else -> c.toString() } }.joinToString("")) }

    /** Patterns are typed by hand, so a prefix may be written nationally ("0162") or internationally ("+33162"). */
    fun matches(number: CallerNumber, numbers: Numbers): Boolean {
        if (p.none { it.isDigit() }) return false
        val forms = forms(number, numbers)
        return when (type) {
            RuleType.PREFIX -> forms.any { it.startsWith(p) } || (p.startsWith("00") && number.key.startsWith("+" + p.drop(2)))
            RuleType.CONTAINS -> number.key.contains(p)
            RuleType.WILDCARD -> forms.any { rx.matches(it) }
        }
    }

    private fun forms(n: CallerNumber, numbers: Numbers): Set<String> = buildSet {
        add(n.key)
        if (n.region == numbers.home) add(n.pretty.filter { it.isDigit() })
    }
}

data class ListHit(val listName: String, val label: String?, val reports: Int)

data class QuietHours(val enabled: Boolean = false, val startMinute: Int = 22 * 60, val endMinute: Int = 7 * 60) {
    fun contains(minute: Int): Boolean = enabled && when {
        startMinute == endMinute -> true
        startMinute < endMinute -> minute in startMinute until endMinute
        else -> minute >= startMinute || minute < endMinute
    }
}

data class Policy(
    val enabled: Boolean = true,
    val spamAction: Action = Action.BLOCK,
    val blockListed: Boolean = true,
    val minReports: Int = 1,
    val blockTelemarketing: Boolean = true,
    val blockHidden: Boolean = false,
    val blockFailedVerification: Boolean = false,
    val blockInvalid: Boolean = false,
    val blockForeign: Boolean = false,
    val blockNeighbour: Boolean = false,
    val blockPremiumRate: Boolean = false,
    val contactsOnly: Boolean = false,
    val allowRepeat: Boolean = true,
    val quiet: QuietHours = QuietHours(),
    val myNumber: String = "",
)

/** Everything known about one incoming call. */
data class Facts(
    val number: CallerNumber?,
    val isContact: Boolean = false,
    /** The user gave this number a name inside the app. Treated like a contact by "contacts only" and quiet hours. */
    val named: Boolean = false,
    /** The number is in a directory of names the user imported. */
    val inDirectory: Boolean = false,
    val mark: Mark = Mark.NONE,
    val rule: Rule? = null,
    val listHit: ListHit? = null,
    val verificationFailed: Boolean = false,
    /** Same number already rang within the last few minutes. */
    val repeated: Boolean = false,
    /** An emergency number was dialled recently, so a dispatcher may be calling back. */
    val emergencyRecent: Boolean = false,
    /** You called this number in the last two days, so this is probably them calling back. */
    val dialled: Boolean = false,
    val minuteOfDay: Int = 12 * 60,
)

data class Verdict(val action: Action, val risk: Risk, val reason: String)

class Decider(private val numbers: Numbers) {
    private companion object { const val HIDDEN = "Caller withheld their number" }

    fun decide(f: Facts, p: Policy): Verdict {
        val n = f.number
        val natural = assess(f, p)
        if (!p.enabled) return natural.allowed()
        if (f.emergencyRecent) return natural.allowed("Blocking paused after an emergency call")
        // What the user decided about this exact number always beats every general rule.
        if (f.mark == Mark.ALLOWED) return Verdict(Action.ALLOW, Risk.TRUSTED, "On your allowed list")
        if (f.mark == Mark.BLOCKED) return Verdict(p.spamAction, Risk.SPAM, "You blocked this number")
        if (f.isContact) return Verdict(Action.ALLOW, Risk.TRUSTED, "In your contacts")

        fun stop(reason: String, risk: Risk = natural.risk) = Verdict(p.spamAction, risk, reason)
        if (n == null) return when {
            p.blockHidden || p.contactsOnly -> stop(HIDDEN, Risk.SUSPICIOUS)
            p.quiet.contains(f.minuteOfDay) -> Verdict(Action.SILENCE, natural.risk, "Quiet hours")
            else -> natural
        }
        if (f.rule != null) return stop(natural.reason)
        if (p.blockListed && f.listHit != null && f.listHit.reports >= p.minReports) return stop(natural.reason)
        if (p.blockTelemarketing) Telemarketing.match(n)?.let { return stop(it) }
        if (p.blockFailedVerification && f.verificationFailed) return stop("Caller ID failed the carrier's check")
        if (p.blockInvalid && n.isInternational && !n.valid) return stop("Number cannot exist, likely faked")
        if (p.blockPremiumRate && numbers.isPremiumRate(n)) return stop("Premium-rate number")
        if (f.dialled && natural.risk <= Risk.UNKNOWN) return natural.allowed("You called them recently")
        if (p.blockForeign && n.region != null && n.region != numbers.home) return stop("International number")
        if (p.blockNeighbour && isNeighbour(n, p.myNumber)) return stop("Imitates your own number")

        // Below here the caller is merely unknown, not suspicious, so a second try is let through.
        if (p.allowRepeat && f.repeated && natural.risk <= Risk.UNKNOWN) return natural.allowed("Called twice in a row")
        if (f.named) return natural
        if (p.contactsOnly) return stop("Not in your contacts")
        if (p.quiet.contains(f.minuteOfDay)) return Verdict(Action.SILENCE, natural.risk, "Quiet hours")
        return natural
    }

    /** What to show the user when nothing blocks the call. */
    private fun assess(f: Facts, p: Policy): Verdict {
        fun v(r: Risk, why: String) = Verdict(Action.ALLOW, r, why)
        val n = f.number
        if (f.mark == Mark.BLOCKED) return v(Risk.SPAM, "You blocked this number")
        if (f.mark == Mark.ALLOWED) return v(Risk.TRUSTED, "On your allowed list")
        if (f.isContact) return v(Risk.TRUSTED, "In your contacts")
        if (n == null) return v(Risk.SUSPICIOUS, HIDDEN)
        f.rule?.let { return v(Risk.SPAM, it.note.ifBlank { "Your rule: ${it.type.title.lowercase()} ${it.pattern}" }) }
        f.listHit?.let {
            val times = if (it.reports > 1) ", ${it.reports} reports" else ""
            return v(Risk.SPAM, (it.label?.takeIf(String::isNotBlank) ?: "Reported number") + " (${it.listName}$times)")
        }
        Telemarketing.match(n)?.let { return v(Risk.SPAM, it) }
        if (f.named) return v(Risk.KNOWN, "You named this number")
        if (f.verificationFailed) return v(Risk.SUSPICIOUS, "Caller ID failed the carrier's check")
        if (n.isInternational && !n.valid) return v(Risk.SUSPICIOUS, "Number cannot exist, likely faked")
        if (numbers.isPremiumRate(n)) return v(Risk.SUSPICIOUS, "Premium-rate number, don't call back")
        if (isNeighbour(n, p.myNumber)) return v(Risk.SUSPICIOUS, "Looks like your own number")
        Telemarketing.serviceLine(n)?.let { return v(Risk.KNOWN, it) }
        if (f.inDirectory) return v(Risk.KNOWN, "From your imported names")
        return v(Risk.UNKNOWN, "Not in your contacts")
    }

    private fun Verdict.allowed(why: String = reason) = copy(action = Action.ALLOW, reason = why)

    /** Same leading digits as your own number, differing only in the last four. */
    private fun isNeighbour(n: CallerNumber, mine: String): Boolean {
        val me = numbers.parse(mine)?.takeIf { it.isInternational } ?: return false
        return n.key != me.key && n.key.length == me.key.length && n.key.dropLast(4) == me.key.dropLast(4)
    }
}
