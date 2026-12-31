package app.latch.engine

import com.google.i18n.phonenumbers.NumberParseException
import com.google.i18n.phonenumbers.PhoneNumberToCarrierMapper
import com.google.i18n.phonenumbers.PhoneNumberUtil
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberType
import com.google.i18n.phonenumbers.geocoding.PhoneNumberOfflineGeocoder
import java.util.Locale

/** A phone number in one canonical shape, so "0612…", "+33 6 12…" and "0033612…" all compare equal. */
data class CallerNumber(
    /** `+` and digits when the number is international, bare digits for short codes. Used as the storage key. */
    val key: String,
    /** Two-letter country, when known. */
    val region: String?,
    /** False when the number cannot exist in its country's numbering plan, a common sign of a faked caller ID. */
    val valid: Boolean,
    val pretty: String,
) {
    val isInternational get() = key.startsWith("+")

    /** Compact form used by imported lists. */
    val packed: Long? get() = if (isInternational) key.drop(1).toLongOrNull() else null
}

class Numbers(homeRegion: String) {
    val home: String = homeRegion.uppercase(Locale.ROOT).ifBlank { "US" }
    private val util = PhoneNumberUtil.getInstance()

    /** The same callers come up again and again in lists, and working a number out is slow. */
    private val parsed = java.util.concurrent.ConcurrentHashMap<String, CallerNumber>()

    /** Reads the rules for the home country ahead of time, so the first call doesn't have to wait for it. */
    fun warmUp() { util.getExampleNumber(home)?.let { parse(util.format(it, PhoneNumberFormat.E164)) } }

    fun parse(raw: String?, region: String = home): CallerNumber? {
        if (raw.isNullOrBlank()) return null
        if (region != home) return workOut(raw, region)
        parsed[raw]?.let { return it }
        if (parsed.size > 3000) parsed.clear()
        return workOut(raw, home)?.also { parsed[raw] = it }
    }

    /** Reads what was written as a number, without judging it. Null when it can't be one. */
    private fun read(raw: String, digits: String, region: String): com.google.i18n.phonenumbers.Phonenumber.PhoneNumber? = try {
        val p = util.parse(raw, region)
        // Some carriers deliver foreign numbers without the "+". Try that reading before calling a number fake.
        if (digits.length >= 10 && digits[0] != '0' && '+' !in raw && !util.isValidNumberForRegion(p, region) && !util.isValidNumber(p))
            try { util.parse("+$digits", null).takeIf(util::isValidNumber) ?: p } catch (_: NumberParseException) { p }
        else p
    } catch (_: NumberParseException) { null }

    private fun workOut(raw: String, region: String): CallerNumber? {
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return null
        if (digits.length <= 6 && !raw.trim().startsWith("+")) return CallerNumber(digits, null, true, digits)
        val p = read(raw, digits, region) ?: return CallerNumber(digits, null, false, raw.trim())
        val key = util.format(p, PhoneNumberFormat.E164)
        val found = util.getRegionCodeForNumber(p)
        val valid = found != null && util.isValidNumberForRegion(p, found)
        val where = found ?: util.getRegionCodeForCountryCode(p.countryCode).takeIf { it != "ZZ" && it != "001" }
        val format = if (where == home) PhoneNumberFormat.NATIONAL else PhoneNumberFormat.INTERNATIONAL
        return CallerNumber(key, where, valid, util.format(p, format))
    }

    /** Only the storage key. Much quicker than [parse], for going through a whole address book. */
    fun key(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        parsed[raw]?.let { return it.key }
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return null
        if (digits.length <= 6 && !raw.trim().startsWith("+")) return digits
        return read(raw, digits, home)?.let { util.format(it, PhoneNumberFormat.E164) } ?: digits
    }

    /** Phone numbers written anywhere in a message. */
    fun findIn(text: String): List<CallerNumber> = try {
        util.findNumbers(text, home).take(5).mapNotNull { parse(it.rawString()) }.distinctBy { it.key }
    } catch (_: Exception) { emptyList() }

    private val places = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** "Lyon, France (Orange)": looked up in tables shipped inside the app. Only the English tables are packaged, to keep the app small. */
    fun describe(number: CallerNumber, locale: Locale = Locale.getDefault()): String {
        if (places.size > 2000) places.clear()
        return places.getOrPut("$locale ${number.key}") { lookUp(number, locale) }
    }

    private fun lookUp(number: CallerNumber, locale: Locale): String {
        if (!number.isInternational) return if (number.key.length <= 6) "Short code" else ""
        return try {
            val p = util.parse(number.key, null)
            val place = PhoneNumberOfflineGeocoder.getInstance().getDescriptionForNumber(p, Locale.ENGLISH).orEmpty()
            val country = number.region?.let { Locale.Builder().setRegion(it).build().getDisplayCountry(locale) }.orEmpty()
            val carrier = PhoneNumberToCarrierMapper.getInstance().getNameForNumber(p, Locale.ENGLISH).orEmpty()
            val where = when {
                place.isBlank() -> country
                number.region == home -> place
                country.isBlank() || place.contains(country, ignoreCase = true) -> place
                else -> "$place, $country"
            }
            val line = carrier.ifBlank { lineType(p) }
            if (where.isBlank() || line.isBlank()) where + line else "$where ($line)"
        } catch (_: Exception) {
            ""
        }
    }

    private fun lineType(p: com.google.i18n.phonenumbers.Phonenumber.PhoneNumber) = when (util.getNumberType(p)) {
        PhoneNumberType.MOBILE -> "Mobile"
        PhoneNumberType.FIXED_LINE -> "Landline"
        PhoneNumberType.TOLL_FREE -> "Toll-free"
        PhoneNumberType.PREMIUM_RATE -> "Premium rate"
        PhoneNumberType.SHARED_COST -> "Shared cost"
        PhoneNumberType.VOIP -> "Internet phone"
        else -> ""
    }

    private val premium = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun isPremiumRate(number: CallerNumber): Boolean = number.isInternational && premium.getOrPut(number.key) {
        try { util.getNumberType(util.parse(number.key, null)) == PhoneNumberType.PREMIUM_RATE } catch (_: Exception) { false }
    }

    /** Everything worked out about these numbers, one per line, for [recall] to take back after a restart. */
    fun export(raws: Collection<String>, locale: Locale = Locale.getDefault()): List<String> = raws.mapNotNull { raw ->
        val n = parsed[raw] ?: return@mapNotNull null
        val fields = listOf(raw, n.key, n.region.orEmpty(), if (n.valid) "1" else "", n.pretty, premium[n.key]?.let { if (it) "1" else "0" }.orEmpty(), places["$locale ${n.key}"] ?: "?")
        if (fields.any { f -> f.any { it < ' ' } }) null else fields.joinToString("\t")
    }

    fun recall(lines: List<String>, locale: Locale = Locale.getDefault()) {
        for (l in lines) {
            val f = l.split('\t'); if (f.size != 7 || f[0].isBlank() || f[1].isBlank()) continue
            parsed.putIfAbsent(f[0], CallerNumber(f[1], f[2].ifEmpty { null }, f[3] == "1", f[4]))
            if (f[5].isNotEmpty()) premium.putIfAbsent(f[1], f[5] == "1")
            if (f[6] != "?") places.putIfAbsent("$locale ${f[1]}", f[6])
        }
    }
}
