package app.latch.data

import android.content.Context
import java.io.File

/**
 * Answers that are slow to work out and never change, kept between starts. Losing the file costs nothing but time,
 * so any problem with it is ignored. It lives in the app's private cache, which Android may empty.
 */
class Kept(private val context: Context, name: String) {
    private val file = File(context.cacheDir, name)
    val exists get() = file.exists()

    /** Another country, language or app version makes the old answers unusable. */
    private fun head(about: String) = "1 $about ${context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode}"

    fun read(about: String): List<String> = try {
        file.readLines().let { if (it.firstOrNull() == head(about)) it.drop(1) else emptyList() }
    } catch (_: Exception) { emptyList() }

    @Synchronized fun write(about: String, lines: List<String>) { try {
        val next = File(file.path + ".new")
        next.bufferedWriter().use { w -> for (l in listOf(head(about)) + lines) if ('\n' !in l && '\r' !in l) { w.write(l); w.newLine() } }
        next.renameTo(file)
    } catch (_: Exception) {} }
}
