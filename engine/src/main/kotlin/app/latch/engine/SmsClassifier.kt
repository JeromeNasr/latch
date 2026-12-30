package app.latch.engine

enum class SmsKind(val title: String) { PERSONAL("Personal"), SPAM("Spam"), CODE("Codes"), MONEY("Bills"), PROMO("Promos") }

data class SmsVerdict(val kind: SmsKind, val reasons: List<String> = emptyList(), val code: String? = null)

/** Sorts a text message on the phone itself, and says why it looks like a scam. */
object SmsClassifier {
    private val link = Regex("""(?i)\b(?:https?://|www\.)\S+|\b[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:com|net|org|info|top|xyz|ru|cn|cc|icu|shop|live|click|link|vip|online|site|club|ly|me|co|io|app)\b(?:/\S*)?""")
    private val shortener = Regex("""(?i)\b(bit\.ly|tinyurl\.com|t\.co|goo\.gl|is\.gd|cutt\.ly|rb\.gy|shorturl\.at|ow\.ly|rebrand\.ly|tiny\.cc|s\.id|t\.ly)\b""")
    private val oddHost = Regex("""(?i)(https?://)?(\d{1,3}(\.\d{1,3}){3}|[a-z0-9.-]+\.(top|xyz|icu|cc|vip|click|live|shop|club|online|site|link))\b""")
    private val codeWords = Regex("""(?i)\b(otp|passcode|one[- ]time|verification code|security code|login code|auth(entication)? code|confirmation code|code de (vérification|confirmation|sécurité)|votre code|c[oó]digo|Bestätigungscode|your .{0,24}code|code is|is your .{0,24}code)\b""")
    private val codeValue = Regex("""(?<![\d.,/$€£₹+-])(?:[A-Z]{1,3}-)?(\d{3}[ -]?\d{3}|\d{4,8})(?![\d/%]|[.,]\d)""")
    private val urgent = Regex("""(?i)\b(urgent|immediately|within \d+ ?(h|hours|hrs)|suspended|locked|final notice|last warning|expires? today|act now|avoid (penalt|legal|late)\w*|on hold|unusual (activity|sign)|suspendu|immédiatement|dernier rappel|urgente|bloquead[ao]|suspendid[ao]|deactivat\w*|will be (closed|terminated|disconnected))\b""")
    private val bait = Regex("""(?i)\b(you('ve| have)? won|winner|lottery|jackpot|claim your|free (gift|iphone|money|cash)|gagné|cadeau|ganaste|has ganado|premio|unclaimed|inheritance|selected to receive)\b""")
    private val easyMoney = Regex("""(?i)\b(part[- ]time (job|work)|work from home|earn (up to )?[$€£₹]?\d+|daily (pay|income|profit)|guaranteed (returns?|profit)|crypto (investment|signals?)|bitcoin investment|whatsapp (me|us|group)|telegram (group|channel)|pre-?approved loan|instant loan|remote job)\b""")
    private val impersonation = Regex("""(?i)\b(customs|parcel|package|delivery (fee|failed|attempt)|undeliver\w*|redeliver\w*|colis|livraison|paquete|entrega|toll|unpaid (fee|toll|fine)|tax refund|refund (is )?pending|irs|hmrc|social security|kyc|vignette|crit'?air|amende)\b""")
    private val credentials = Regex("""(?i)\b((verify|confirm|update|validate|unlock) (your )?(account|identity|details|payment|card|bank|kyc|info\w*|address)|(send|share|reply with|tell) (me |us )?(the |your )?(code|otp|pin|password)|log ?in (here|to)|mettez? à jour|vérifiez|actualice|verifique)\b""")
    private val family = Regex("""(?i)\b(hi|hey|hello|salut|coucou|hola|bonjour) (mum|mom|dad|maman|papa|mam[áa])\b.*\b(new (number|phone)|nouveau (num[ée]ro|t[ée]l)|nuevo n[úu]mero|broken?|cass[ée])\b""", RegexOption.DOT_MATCHES_ALL)
    private val money = Regex("""(?i)\b(debited|credited|transaction|balance|a/c|acct|statement|invoice|payment (of|received|due)|paid|purchase|withdrawn|deposit(ed)?|spent|emi|solde|facture|virement|paiement|saldo|factura|pago|transferencia)\b""")
    private val amount = Regex("""(?i)([$€£₹¥]|\b(usd|eur|gbp|inr|rs\.?|aed|brl|r\$|lbp)\b)\s?\d|\d\s?([$€£₹]|\b(usd|eur|gbp|inr|aed|brl|lbp)\b)""")
    private val promo = Regex("""(?i)(\b(sale|\d+ ?% ?(off|de r[ée]duction|de descuento)|discount|coupon|promo( ?code)?|offer|deal|shop now|limited time|unsubscribe|stop to (end|opt|cancel)|text stop|reply stop|soldes|stop (sms|au \d+)|oferta|descuento)\b)""")

    /** The websites a message's links really lead to, without the path that often hides them. */
    fun sites(body: String): List<String> = link.findAll(body).map { it.value.replace(Regex("(?i)^https?://"), "").substringBefore('/').substringAfter('@').trimEnd('.', ',', ')').lowercase() }.distinct().take(5).toList()

    fun classify(body: String, isContact: Boolean, isPhoneNumber: Boolean, senderBlocked: Boolean = false): SmsVerdict {
        if (senderBlocked) return SmsVerdict(SmsKind.SPAM, listOf("Sender is on your block list"))
        if (isContact) return SmsVerdict(SmsKind.PERSONAL)

        val hasLink = link.containsMatchIn(body)
        val asksForCode = Regex("""(?i)\b(send|share|reply with|tell|forward)( me| us)?( the| your)? (code|otp|pin|password)\b""").containsMatchIn(body) &&
            !Regex("""(?i)\b(do not|don'?t|never|ne .{0,20}pas|no) .{0,20}(send|share|tell|forward|communiqu|partag|compart)""").containsMatchIn(body)

        var score = 0
        val why = ArrayList<String>()
        fun hit(points: Int, reason: String) { score += points; why += reason }
        if (family.containsMatchIn(body)) hit(6, "“Hi Mum, new number” scam wording")
        if (asksForCode) hit(5, "Asks you to share a code or password")
        if (shortener.containsMatchIn(body)) hit(2, "Shortened link that hides where it goes")
        if (hasLink && oddHost.containsMatchIn(body)) hit(3, "Link to an unusual web address")
        // One bait phrase can be innocent; several in one message rarely are.
        fun phrases(rx: Regex) = rx.findAll(body).map { it.value.lowercase() }.distinct().count()
        phrases(bait).let { if (it > 0) hit(1 + 2 * it, "Promises a prize or free money") }
        phrases(easyMoney).let { if (it > 0) hit(1 + 2 * it, "Job, loan or investment bait") }
        if (hasLink && impersonation.containsMatchIn(body)) hit(3, "Delivery, toll or tax message with a link")
        if (hasLink && credentials.containsMatchIn(body)) hit(3, "Asks for account details through a link")
        if (urgent.containsMatchIn(body)) hit(if (hasLink) 2 else 1, "Pressures you to act quickly")
        if (hasLink && isPhoneNumber) hit(1, "Link from an unknown phone number")
        if (score >= 5) return SmsVerdict(SmsKind.SPAM, why)

        if (codeWords.containsMatchIn(body)) {
            codeValue.find(body)?.let { return SmsVerdict(SmsKind.CODE, code = it.groupValues[1].filter(Char::isDigit)) }
        }
        val promoHit = promo.containsMatchIn(body)
        if (money.containsMatchIn(body) && amount.containsMatchIn(body) && !promoHit) return SmsVerdict(SmsKind.MONEY)
        if (promoHit || score >= 3) return SmsVerdict(SmsKind.PROMO, why)
        if (money.containsMatchIn(body) && !isPhoneNumber) return SmsVerdict(SmsKind.MONEY)
        return SmsVerdict(if (isPhoneNumber) SmsKind.PERSONAL else SmsKind.PROMO)
    }
}
