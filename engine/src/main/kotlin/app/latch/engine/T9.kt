package app.latch.engine

import java.text.Normalizer

/** Dial-pad search: "526" finds "Jan" and any number containing 526. */
object T9 {
    private const val MAP = "22233344455566677778889999"

    fun digits(name: String): String = buildString {
        val plain = if (name.all { it.code < 128 }) name else Normalizer.normalize(name, Normalizer.Form.NFD)
        for (ch in plain) {
            val c = ch.lowercaseChar()
            when {
                c in 'a'..'z' -> append(MAP[c - 'a'])
                c.isDigit() -> append(c)
                c.isWhitespace() || c == '-' -> append(' ')
            }
        }
    }

    /** A name and number translated to keys once, so that each key press only has to compare. */
    class Entry(name: String, number: String) {
        private val number = dialled(number)
        private val words = digits(name).split(' ').filter { it.isNotEmpty() }
        private val joined = words.joinToString("")
        private val initials = words.map { it.first() }.joinToString("")

        /** [q] must come from [dialled]. */
        fun matches(q: String): Boolean {
            if (q.isEmpty()) return false
            if (number.contains(q)) return true
            var at = 0
            for (w in words) { if (joined.startsWith(q, at)) return true; at += w.length }
            return q.length > 1 && initials.startsWith(q)
        }
    }

    fun dialled(s: String) = s.filter { it.isDigit() || it == '+' }
    fun matches(query: String, name: String, number: String): Boolean = Entry(name, number).matches(dialled(query))
}
