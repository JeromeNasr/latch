package app.latch.engine

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class NumbersTest {
    private val fr = Numbers("FR")
    @Test fun `all spellings give one key`() {
        for (s in listOf("06 12 34 56 78", "+33612345678", "0033 6 12 34 56 78", "+33 (0)6 12 34 56 78")) assertEquals(s, "+33612345678", fr.key(s))
    }
    /** The quick ways must agree with working a number out in full, straight from the library. */
    @Test fun `quick keys match the full rules`() {
        val util = com.google.i18n.phonenumbers.PhoneNumberUtil.getInstance(); val e164 = com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat.E164
        val r = java.util.Random(7); val samples = LinkedHashSet<String>()
        for (region in util.supportedRegions) for (type in listOf("MOBILE", "FIXED_LINE")) util.getExampleNumberForType(region, com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberType.valueOf(type))?.let {
            samples += util.format(it, e164); samples += util.format(it, e164).drop(1); samples += util.format(it, com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat.NATIONAL)
        }
        repeat(1500) { samples += (1..7 + r.nextInt(8)).joinToString("") { r.nextInt(10).toString() } }
        for (home in listOf("US", "CA", "FR", "IN", "GB", "IT")) { val quick = Numbers(home); val full = Numbers(home); for (raw in samples) {
            val digits = raw.filter(Char::isDigit); if (digits.length <= 6) continue
            var p = try { util.parse(raw, home) } catch (_: com.google.i18n.phonenumbers.NumberParseException) { null }
            if (p != null && !util.isValidNumber(p) && digits.length >= 10 && digits[0] != '0' && '+' !in raw) try { util.parse("+$digits", null).takeIf(util::isValidNumber)?.let { p = it } } catch (_: com.google.i18n.phonenumbers.NumberParseException) {}
            val key = p?.let { util.format(it, e164) } ?: digits
            assertEquals("$home $raw", key, quick.key(raw)); val n = full.parse(raw)!!; assertEquals("$home $raw", key, n.key); assertEquals("$home $raw", p != null && util.isValidNumber(p), n.valid)
        } }
    }
    @Test fun `short codes survive`() { assertEquals("611", fr.key("611")); assertEquals("36105", fr.key("36105")) }
    @Test fun `blank and letters only are null`() { assertNull(fr.parse("")); assertNull(fr.parse(null)); assertNull(fr.parse("AMAZON")) }
    @Test fun `foreign number without plus is understood`() {
        val n = Numbers("US").parse("442079460123")!!; assertEquals("+442079460123", n.key); assertTrue(n.valid); assertEquals("GB", n.region)
        assertEquals("+16502530000", Numbers("US").key("6502530000")); assertEquals("+33612345678", fr.key("33612345678")); assertFalse(Numbers("US").parse("1234567890")!!.valid)
    }
    @Test fun `impossible number is flagged`() { assertFalse(Numbers("US").parse("+1 123 456 7890")!!.valid) }
    @Test fun `numbers and sites are found in a message`() {
        assertEquals(listOf("+18005550199", "+442079460123"), Numbers("US").findIn("Call 1-800-555-0199 or +44 20 7946 0123 before 12/30/2026.").map { it.key })
        assertEquals(listOf("usps-help.top", "bit.ly"), SmsClassifier.sites("Go to https://usps.com@USPS-help.top/track?x=1 or bit.ly/abc."))
    }
    @Test fun `place comes from offline tables`() {
        val n = Numbers("US"); val d = n.describe(n.parse("+16502530000")!!, Locale.US)
        assertTrue(d, d.contains("Mountain View") || d.contains("California"))
        val e = n.describe(n.parse("+447400123456")!!, Locale.US)
        assertTrue(e, e.contains("United Kingdom"))
    }
}

class DeciderTest {
    @Test fun `someone you called may call back`() {
        val abroad = Policy(contactsOnly = true, blockForeign = true); val london = nums.parse("+442079460123")
        assertEquals(Action.BLOCK, act(Facts(london), abroad)); assertEquals(Action.ALLOW, act(Facts(london, dialled = true), abroad))
        assertEquals(Action.BLOCK, act(Facts(london, dialled = true, listHit = ListHit("x", null, 3)), abroad)); assertEquals(Action.BLOCK, act(Facts(london, dialled = true, mark = Mark.BLOCKED), abroad))
    }
    private val nums = Numbers("US")
    private val d = Decider(nums)
    private val stranger = nums.parse("+14155552671")
    private val p = Policy()
    private fun act(f: Facts, pol: Policy = p) = d.decide(f, pol).action

    @Test fun `stranger rings by default`() { val v = d.decide(Facts(stranger), p); assertEquals(Action.ALLOW, v.action); assertEquals(Risk.UNKNOWN, v.risk) }
    @Test fun `contact beats spam list and quiet hours`() =
        assertEquals(Action.ALLOW, act(Facts(stranger, isContact = true, listHit = ListHit("x", null, 9), minuteOfDay = 60), Policy(contactsOnly = true, quiet = QuietHours(true))))
    @Test fun `personal block beats contact`() = assertEquals(Action.BLOCK, act(Facts(stranger, isContact = true, mark = Mark.BLOCKED)))
    @Test fun `personal allow beats list`() = assertEquals(Action.ALLOW, act(Facts(stranger, mark = Mark.ALLOWED, listHit = ListHit("x", null, 9))))
    @Test fun `listed is blocked with threshold`() {
        assertEquals(Action.BLOCK, act(Facts(stranger, listHit = ListHit("FTC", "Robocall", 3))))
        val v = d.decide(Facts(stranger, listHit = ListHit("FTC", "Robocall", 3)), Policy(minReports = 5))
        assertEquals(Action.ALLOW, v.action); assertEquals(Risk.SPAM, v.risk)
    }
    @Test fun `master switch still labels`() { val v = d.decide(Facts(stranger, mark = Mark.BLOCKED), Policy(enabled = false)); assertEquals(Action.ALLOW, v.action); assertEquals(Risk.SPAM, v.risk) }
    @Test fun `emergency callback always rings`() = assertEquals(Action.ALLOW, act(Facts(null, emergencyRecent = true), Policy(blockHidden = true, contactsOnly = true)))
    @Test fun `hidden numbers`() { assertEquals(Action.ALLOW, act(Facts(null))); assertEquals(Action.BLOCK, act(Facts(null), Policy(blockHidden = true))) }
    @Test fun `telemarketing ranges`() {
        for ((region, raw) in listOf("FR" to "0162345678", "FR" to "+33 9 48 12 34 56", "ES" to "400123456", "IN" to "1401234567", "IT" to "08441234567", "BR" to "03031234567")) {
            val n = Numbers(region)
            assertEquals("$region $raw", Action.BLOCK, Decider(n).decide(Facts(n.parse(raw)), p).action)
        }
        val i = Numbers("IN"); assertEquals(Risk.KNOWN, Decider(i).decide(Facts(i.parse("1600123456")), p).risk)
    }
    @Test fun `foreign, neighbour, invalid`() {
        assertEquals(Action.BLOCK, act(Facts(nums.parse("+447400123456")), Policy(blockForeign = true)))
        assertEquals(Action.ALLOW, act(Facts(stranger), Policy(blockForeign = true)))
        assertEquals(Action.BLOCK, act(Facts(stranger), Policy(blockNeighbour = true, myNumber = "(415) 555-0000")))
        assertEquals(Action.ALLOW, act(Facts(nums.parse("+14165550000")), Policy(blockNeighbour = true, myNumber = "(415) 555-0000")))
        assertEquals(Action.BLOCK, act(Facts(nums.parse("+11234567890")), Policy(blockInvalid = true)))
    }
    @Test fun `quiet hours wrap midnight and silence only`() {
        val q = Policy(quiet = QuietHours(true, 22 * 60, 7 * 60))
        assertEquals(Action.SILENCE, act(Facts(stranger, minuteOfDay = 23 * 60), q)); assertEquals(Action.SILENCE, act(Facts(stranger, minuteOfDay = 60), q))
        assertEquals(Action.ALLOW, act(Facts(stranger, minuteOfDay = 7 * 60), q))
    }
    @Test fun `second try gets through but not for spam`() {
        assertEquals(Action.ALLOW, act(Facts(stranger, repeated = true), Policy(contactsOnly = true)))
        assertEquals(Action.BLOCK, act(Facts(stranger, repeated = true, listHit = ListHit("x", null, 1))))
        assertEquals(Action.BLOCK, act(Facts(stranger, repeated = true), Policy(contactsOnly = true, allowRepeat = false)))
    }
    @Test fun `named numbers count as known people`() {
        val v = d.decide(Facts(stranger, named = true, minuteOfDay = 60), Policy(contactsOnly = true, quiet = QuietHours(true)))
        assertEquals(Action.ALLOW, v.action); assertEquals(Risk.KNOWN, v.risk)
        assertEquals(Action.BLOCK, act(Facts(stranger, named = true, listHit = ListHit("x", null, 1))))
        assertEquals(Action.BLOCK, act(Facts(stranger, inDirectory = true), Policy(contactsOnly = true)))
    }
    @Test fun `rules in national and international form`() {
        val fr = Numbers("FR"); val n = fr.parse("+33185123456")!!
        assertTrue(Rule(1, RuleType.PREFIX, "0185").matches(n, fr)); assertTrue(Rule(1, RuleType.PREFIX, "+33 185").matches(n, fr))
        assertTrue(Rule(1, RuleType.PREFIX, "0033185").matches(n, fr)); assertFalse(Rule(1, RuleType.PREFIX, "0186").matches(n, fr))
        assertTrue(Rule(1, RuleType.WILDCARD, "018512####").matches(n, fr)); assertTrue(Rule(1, RuleType.CONTAINS, "5123").matches(n, fr))
        assertFalse(Rule(1, RuleType.PREFIX, "").matches(n, fr)); assertFalse(Rule(1, RuleType.WILDCARD, "*").matches(n, fr)); assertFalse(Rule(1, RuleType.PREFIX, "+").matches(n, fr))
    }
}

class ListParserTest {
    private fun parse(s: String, r: String = "FR") = ListParser(Numbers(r)).parse(s.reader().buffered())
    @Test fun `ftc file is read as US anywhere and duplicates are counted`() {
        val r = parse("Company_Phone_Number,Created_Date,Violation_Date,Consumer_City,Consumer_State,Consumer_Area_Code,Subject,Recorded_Message_Or_Robocall\n4155552671,2026-01-01 00:00:00,2026-01-01,Reno,Nevada,775,\"Warranties, protection plans\",Y\n4155552671,2026-01-01,,,,,Other,N\n,2026-01-01,,,,,Other,N\n")
        val e = r.entries.single(); assertEquals(14155552671, e.packed); assertEquals(2, e.reports); assertEquals("Warranties, protection plans", e.label); assertEquals(1, r.skipped)
    }
    @Test fun `plain list with comments, prefixes and names`() {
        val r = parse("# mine\n+33612345678\n06 11 22 33 44\n+33162*\n")
        assertEquals(listOf(33612345678, 33611223344), r.entries.map { it.packed }); assertEquals("+33162", r.prefixes.single().first)
    }
    @Test fun `semicolon directory`() {
        val r = parse("nom;telephone\nPlombier Martin;0612345678\n"); assertEquals("Plombier Martin", r.entries.single().label)
        assertEquals("Bob", parse("0612345678,Bob\n").entries.single().label)
    }
    @Test fun `vcard`() {
        val r = parse("BEGIN:VCARD\nVERSION:3.0\nFN:Spam Co\nTEL;TYPE=CELL:+33 6 12 34 56 78\nitem1.TEL:0611223344\nEND:VCARD\n")
        assertEquals(2, r.entries.size); assertTrue(r.entries.all { it.label == "Spam Co" })
    }
    @Test fun `junk does not crash`() { assertEquals(0, parse("").entries.size); assertEquals(0, parse("hello world\n\u0000\u0001,,,\n").entries.size) }
}

class SmsTest {
    private fun k(b: String, contact: Boolean = false, phone: Boolean = true) = SmsClassifier.classify(b, contact, phone).kind
    @Test fun scams() {
        for (b in listOf(
            "USPS: your package is on hold, unpaid fee. Update your address: https://usps-help.top/x",
            "Hi mum, my phone broke, this is my new number, text me back",
            "Congratulations you have won a $1000 gift! Claim your prize http://bit.ly/abc",
            "Votre colis est en attente. Dernier rappel: https://livraison-suivi.xyz",
            "Your account is suspended. Verify your account at www.secure-login.click",
            "Earn $500 daily income, part-time job, whatsapp me +1 555",
        )) assertEquals(b, SmsKind.SPAM, k(b))
    }
    @Test fun codes() {
        for ((b, c) in listOf("G-482910 is your Google verification code. Don't share this code." to "482910", "Votre code de vérification est 1234" to "1234",
            "Your OTP is 99 81 22 or 998122" to "998122", "WhatsApp code: 123-456. Your verification code, do not share it" to "123456")) {
            val v = SmsClassifier.classify(b, false, false); assertEquals(b, SmsKind.CODE, v.kind); assertEquals(b, c, v.code)
        }
    }
    @Test fun ordinary() {
        assertEquals(SmsKind.PERSONAL, k("Hey are you free for lunch tomorrow?"))
        assertEquals(SmsKind.PERSONAL, k("Win free cash http://bit.ly/x", contact = true))
        assertEquals(SmsKind.MONEY, k("Your a/c XX123 is debited for Rs. 500 on 12-10", phone = false))
        assertEquals(SmsKind.PROMO, k("Mega sale! 40% off all shoes. Reply STOP to opt out", phone = false))
        assertEquals(SmsKind.PERSONAL, k("Your package arrived, I left it at the door"))
    }
}

class T9Test {
    @Test fun matching() {
        assertTrue(T9.matches("526", "Jan Kowalski", "")); assertTrue(T9.matches("569", "Jan Kowalski", ""))
        assertFalse(T9.matches("365", "Zoé Émilie", "")); assertTrue(T9.matches("3645", "Zoé Émilie", ""))
        assertTrue(T9.matches("555", "", "+1 415 555")); assertFalse(T9.matches("", "Jan", "5")); assertTrue(T9.matches("55", "Jan Kowalski", ""))
    }
}
