package app.latch.engine

import java.io.BufferedReader

/** Reads spam lists and caller directories in whatever shape they come: CSV, plain text or vCard. */
class ListParser(private val numbers: Numbers) {
    data class Entry(val packed: Long, val label: String?, val reports: Int)
    data class Result(val entries: Collection<Entry>, val prefixes: List<Pair<String, String?>>, val skipped: Int)

    private class Acc(var label: String?, var reports: Int)

    fun parse(reader: BufferedReader): Result {
        val found = LinkedHashMap<Long, Acc>()
        val prefixes = LinkedHashMap<String, String?>()
        var skipped = 0
        var region = numbers.home

        fun add(raw: String, label: String?, count: Int = 1) {
            val t = raw.trim().trim('"')
            val clean = label?.trim()?.trim('"')?.take(80)?.ifBlank { null }
            if (t.endsWith("*") || t.endsWith("#")) {
                val p = t.trimEnd('*', '#').filter { it.isDigit() || it == '+' }
                if (p.count { it.isDigit() } >= 2) prefixes.putIfAbsent(p, clean) else skipped++
                return
            }
            val packed = pack(t, region)
            if (packed == null) { skipped++; return }
            val old = found[packed]
            if (old == null) found[packed] = Acc(clean, count.coerceAtLeast(1))
            else { old.reports += count.coerceAtLeast(1); if (old.label == null) old.label = clean }
        }

        val first = generateSequence { reader.readLine() }.firstOrNull { it.isNotBlank() && !it.trimStart().startsWith("#") }
            ?.removePrefix("\uFEFF") ?: return Result(emptyList(), emptyList(), 0)

        if (first.trim().equals("BEGIN:VCARD", ignoreCase = true)) {
            var name: String? = null
            val tels = ArrayList<String>()
            for (line in generateSequence { reader.readLine() }) {
                val head = line.substringBefore(':').uppercase()
                val field = head.substringBefore(';').substringAfter('.')
                when {
                    field == "FN" -> name = line.substringAfter(':')
                    field == "TEL" -> tels += line.substringAfter(':').removePrefix("tel:")
                    head == "END" -> { tels.forEach { add(it, name) }; tels.clear(); name = null }
                }
            }
        } else {
            val delimiter = listOf(',', ';', '\t', '|').maxBy { d -> first.count { it == d } }
            val head = split(first, delimiter)
            val names = head.map { it.trim().lowercase() }
            val hasHeader = names.none { looksLikePhone(it) }
            var phoneCol = -1; var labelCol = -1; var countCol = -1
            if (hasHeader) {
                if ("company_phone_number" in names) region = "US" // the FTC's Do Not Call files
                phoneCol = names.indexOfFirst { h -> listOf("phone", "number", "caller", "tel", "numero", "número").any { it in h } && "area" !in h }
                labelCol = listOf("name", "label", "company", "subject", "category", "type", "comment", "description", "nom", "nombre")
                    .firstNotNullOfOrNull { k -> names.indices.firstOrNull { it != phoneCol && names[it].contains(k) && "phone" !in names[it] && "number" !in names[it] } } ?: -1
                countCol = names.indexOfFirst { h -> h in setOf("count", "reports", "votes", "complaints", "score") }
            }
            fun row(cells: List<String>) {
                var pc = phoneCol
                if (pc !in cells.indices) pc = cells.indexOfFirst { looksLikePhone(it) }
                if (pc < 0) { skipped++; return }
                val label = if (labelCol in cells.indices) cells[labelCol]
                    else if (!hasHeader) cells.filterIndexed { i, c -> i != pc && c.any(Char::isLetter) }.firstOrNull() else null
                add(cells[pc], label, cells.getOrNull(countCol)?.trim()?.toIntOrNull() ?: 1)
            }
            if (!hasHeader) row(head)
            for (line in generateSequence { reader.readLine() }) {
                if (line.isBlank() || line.trimStart().startsWith("#")) continue
                row(split(line, delimiter))
            }
        }
        return Result(found.map { (k, v) -> Entry(k, v.label, v.reports) }, prefixes.toList(), skipped)
    }

    private fun looksLikePhone(s: String): Boolean {
        val t = s.trim().trim('"').removePrefix("tel:")
        return t.count { it.isDigit() } >= 3 && t.all { it.isDigit() || it in "+-(). */#\u00A0" }
    }

    private fun pack(raw: String, region: String): Long? {
        val t = raw.trim()
        // Already international: skip the full parser, which matters for lists of 100,000 numbers.
        if (t.startsWith("+") && t.length in 9..16 && t.drop(1).all { it.isDigit() }) return t.drop(1).toLong()
        return numbers.parse(t, region)?.packed
    }

    private fun split(line: String, delimiter: Char): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder(); var quoted = false; var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c == '"' && quoted && line.getOrNull(i + 1) == '"' -> { sb.append('"'); i++ }
                c == '"' -> quoted = !quoted
                c == delimiter && !quoted -> { out += sb.toString(); sb.clear() }
                else -> sb.append(c)
            }
            i++
        }
        out += sb.toString()
        return out
    }
}
