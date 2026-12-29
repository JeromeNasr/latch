package app.latch.engine

/**
 * Number ranges that regulators have set aside for sales calls. Every match is a telemarketer by definition,
 * so these need no reports and no server.
 */
object Telemarketing {
    data class Range(val prefix: String, val region: String, val label: String)

    val ranges: List<Range> = buildList {
        for (p in listOf("162", "163", "270", "271", "377", "378", "424", "425", "568", "569", "948", "949"))
            add(Range("+33$p", "FR", "Telemarketing range (France)"))
        add(Range("+34400", "ES", "Commercial call (Spain, 400)"))
        add(Range("+91140", "IN", "Telemarketing range (India, 140)"))
        add(Range("+390843", "IT", "Statistical survey (Italy, 0843)"))
        add(Range("+390844", "IT", "Market research call (Italy, 0844)"))
        add(Range("+55303", "BR", "Telemarketing range (Brazil, 0303)"))
    }

    /** India reserves these for banks, insurers, government, utilities and couriers. */
    private val service = listOf("+911600" to "Official service line (India, 1600)", "+911601" to "Utility or courier line (India, 1601)")

    fun match(number: CallerNumber): String? = ranges.firstOrNull { number.key.startsWith(it.prefix) }?.label
    fun serviceLine(number: CallerNumber): String? = service.firstOrNull { number.key.startsWith(it.first) }?.second
}
