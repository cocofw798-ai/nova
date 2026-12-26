package com.avenor.nova

/**
 * The lock on your money. The rule "ask before you buy" was only something her AIs were told, and in her big exam one of them
 * pressed "Order now" to see what was in the bag. So now it's in her finger: a button that pays or orders isn't pressed without
 * your yes, whatever the AI wants. When you said "don't order", it isn't pressed at all.
 */
object Wallet {
    private val PAYS = Regex("(?i)^\\W*(?:" +
        "(?:place|confirm|complete|submit|finish|send)(?: (?:your|my|the|this|and))* (?:order|purchase|payment|pay|booking|buy|subscription)\\b.*" +
        "|(?:order|buy|pay|purchase|donate|book|rent|reserve|bid|subscribe|upgrade)(?: (?:it|this|all))? (?:now|again|today)\\b.*" +
        "|(?:order|buy|pay|purchase|donate|checkout and pay|agree and pay|continue and pay|review and pay)" +
        "|(?:pay|buy|order|rent|purchase|subscribe|unlock|donate|get(?: it)?|start)\\b.{0,24}(?:[€$£]|eur|usd)\\s?\\d.*|(?:pay|buy|order|rent|purchase|subscribe|donate)\\b.{0,24}\\d\\s?(?:[€$£]|eur|usd).*" +
        "|(?:pay|buy|order) with .*|buy (?!and sell|or )[\\p{L}\\d ]{2,30}|(?:1|one)[- ](?:tap|click) (?:buy|order|pay).*|(?:swipe|slide|hold) to (?:pay|buy|order).*|send money.*" +
        "|(?:start|begin|try)(?: my| your| the)?(?: \\w+){0,2} trial.*" +
        "|nu (?:kopen|bestellen|betalen).*|koop(?: nu)?|bestel(?:len)?(?: nu)?|bestelling (?:plaatsen|bevestigen)|betaal(?: nu)?|betalen|bestellen en betalen|jetzt (?:kaufen|bestellen|bezahlen)|zahlungspflichtig bestellen|acheter|payer|commander|comprar(?: ahora)?|pagar" +
        ")\\W*$")
    fun pays(label: String): Boolean = label.replace('\n', ' ').trim().let { it.length in 3..60 && PAYS.matches(it) }

    private val NO = Regex("(?i)\\b(?:don['’]?t|do not|without|never|not|no)\\b[^.!?\\n]{0,25}\\b(?:order|buy|pay|purchas|check(?:ing)? ?out|spend)")
    fun forbids(task: String): Boolean = NO.containsMatchIn(task)

    /** The job she's on, in your words. ("Keep going" is about the job before it.) */
    @Volatile var task = ""
    /** You just said yes to spending: good for one press, for three minutes. */
    @Volatile private var yesUntil = 0L
    fun yes(question: String) { if (Regex("(?i)\\b(order|buy|pay|purchas|spend|subscri|donat|book|rent|checkout|bestel|koop|betaal)").containsMatchIn(question)) yesUntil = System.currentTimeMillis() + 180_000 }
    fun reset() { yesUntil = 0L }

    /** Null when she may press it; otherwise why not. */
    suspend fun check(svc: AgentService, labels: List<String>): String? {
        val l = labels.firstOrNull(::pays)?.replace('\n', ' ')?.trim() ?: return null
        if (forbids(task) || forbids(Agent.taskNow.value)) {
            ActivityLog.log("warn", "Not pressed: \"$l\" spends money, and you said not to")
            return "Not tapped: \"$l\" would spend the user's money, and they said NOT to. Never press it. To see what's in the basket, look for a basket, bag or cart page instead."
        }
        if (System.currentTimeMillis() < yesUntil) { yesUntil = 0L; return null }
        val r = Agent.confirm(svc, "“$l” spends money. Shall I press it?", "money"); yesUntil = 0L
        kotlinx.coroutines.delay(300)
        return if (r.startsWith("The user said YES") || r.startsWith("Approved")) null else "Not tapped: \"$l\" spends money. $r"
    }
}
