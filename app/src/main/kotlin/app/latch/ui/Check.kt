package app.latch.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.latch.engine.Risk
import app.latch.engine.SmsClassifier
import app.latch.engine.SmsKind
import app.latch.latch

/** Judges a message the user pasted or shared, so scam checks work without reading anyone's texts. */
@Composable
fun CheckScreen(shared: String, back: () -> Unit, go: (String) -> Unit) {
    val app = LocalContext.current.latch
    var text by rememberSaveable { mutableStateOf(shared) }
    Page("Check a message", back, actions = { if (text.isNotEmpty()) TextButton({ text = "" }) { Text("Clear") } }) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            OutlinedTextField(text, { text = it.take(5000) }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), label = { Text("Message") }, minLines = 4, maxLines = 10,
                supportingText = { Text("Checked on this phone. Don't open its links or call its numbers until you're sure.") })
            if (text.isBlank()) return@Column
            // Nobody told us who sent it, so nothing is said about the sender.
            val v = remember(text) { SmsClassifier.classify(text, isContact = false, isPhoneNumber = false) }
            val callers by load(text) { val known = app.directory.known(null); app.numbers.findIn(text).map { app.directory.identify(it.key, known) } }
            val badNumber = callers.orEmpty().any { it.risk >= Risk.SUSPICIOUS }
            val scam = v.kind == SmsKind.SPAM; val worry = scam || v.reasons.isNotEmpty() || badNumber
            val ink = if (scam) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
            Surface(Modifier.fillMaxWidth().padding(16.dp, 8.dp), MaterialTheme.shapes.large, if (scam) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(4.dp)) {
                    Text(if (scam) "Looks like a scam" else if (worry) "Be careful" else "No warning signs found", style = MaterialTheme.typography.titleLarge, color = ink)
                    v.reasons.forEach { Text(it, color = ink) }
                    if (badNumber) Text("Mentions a number you should be wary of", color = ink)
                    if (!worry) Text("That doesn't prove it's safe. If it asks for money, a code or a login, contact the sender some other way first.", color = ink)
                }
            }
            val sites = remember(text) { SmsClassifier.sites(text) }
            if (sites.isNotEmpty()) { SectionTitle("Its links lead to"); sites.forEach { Text(it, Modifier.padding(16.dp, 6.dp), style = MaterialTheme.typography.bodyLarge) } }
            if (!callers.isNullOrEmpty()) { SectionTitle("Numbers in it"); callers!!.forEach { c -> CallerRow(c, listOf(c.verdict.reason, c.place).filter { it.isNotBlank() }.joinToString(". ")) { go("number:${c.key}") } } }
        }
    }
}
