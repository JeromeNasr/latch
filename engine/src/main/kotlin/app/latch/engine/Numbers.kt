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

    fun parse(raw: String?, region: String = home): CallerNumber? {
        if (raw.isNullOrBlank()) return null
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return null
        if (digits.length <= 6 && !raw.trim().startsWith("+")) return CallerNumber(digits, null, true, digits)
        return try {
            var p = util.parse(raw, region)
            // Some carriers deliver foreign numbers without the "+". Try that reading before calling a number fake.
            if (!util.isValidNumber(p) && digits.length >= 10 && digits[0] != '0' && '+' !in raw) {
                try { util.parse("+$digits", null).takeIf(util::isValidNumber)?.let { p = it } } catch (_: NumberParseException) {}
            }
            val key = util.format(p, PhoneNumberFormat.E164)
            val valid = util.isValidNumber(p)
            val where = util.getRegionCodeForNumber(p) ?: util.getRegionCodeForCountryCode(p.countryCode).takeIf { it != "ZZ" && it != "001" }
            val format = if (where == home) PhoneNumberFormat.NATIONAL else PhoneNumberFormat.INTERNATIONAL
            CallerNumber(key, where, valid, util.format(p, format))
        } catch (_: NumberParseException) {
            CallerNumber(digits, null, false, raw.trim())
        }
    }

    fun key(raw: String?): String? = parse(raw)?.key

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

    fun isPremiumRate(number: CallerNumber): Boolean = number.isInternational && try {
        util.getNumberType(util.parse(number.key, null)) == PhoneNumberType.PREMIUM_RATE
    } catch (_: Exception) { false }
}
