package app.latch.engine

import java.text.Normalizer

/** Dial-pad search: "526" finds "Jan" and any number containing 526. */
object T9 {
    private const val MAP = "22233344455566677778889999"

    fun digits(name: String): String = buildString {
        for (c in Normalizer.normalize(name, Normalizer.Form.NFD).lowercase()) when {
            c in 'a'..'z' -> append(MAP[c - 'a'])
            c.isDigit() -> append(c)
            c.isWhitespace() || c == '-' -> append(' ')
        }
    }

    fun matches(query: String, name: String, number: String): Boolean {
        val q = query.filter { it.isDigit() || it == '+' }
        if (q.isEmpty()) return false
        if (number.filter { it.isDigit() || it == '+' }.contains(q)) return true
        val words = digits(name).split(' ').filter { it.isNotEmpty() }
        return words.indices.any { i -> words.drop(i).joinToString("").startsWith(q) } ||
            (q.length > 1 && words.map { it.first() }.joinToString("").startsWith(q))
    }
}
