package app.latch.ui

import android.Manifest.permission.READ_SMS
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.latch.LatchApp
import app.latch.data.*
import app.latch.engine.*
import app.latch.latch

class Thread(val sender: String, val caller: Caller, val last: Text, val verdict: SmsVerdict)

fun senderKey(app: LatchApp, sender: String) = app.numbers.key(sender) ?: sender

fun loadThreads(app: LatchApp): List<Thread> {
    val names = app.phonebook.nameIndex(); val rules = app.db.rules()
    return app.phonebook.texts().groupBy { senderKey(app, it.sender) }.map { (key, texts) ->
        val id = app.directory.identify(texts[0].sender, names, rules)
        // Business senders like "MYBANK" have a name but no number.
        val caller = if (id.number == null) id.copy(name = texts[0].sender, verdict = Verdict(Action.ALLOW, Risk.KNOWN, "")) else id
        val latest = texts.firstOrNull { it.incoming } ?: texts[0]
        // Someone you have replied to is a conversation, not junk.
        val v = SmsClassifier.classify(latest.body, id.isContact || texts.any { !it.incoming } && id.number != null, id.number != null, id.person?.mark == Mark.BLOCKED)
        Thread(key, if (v.kind == SmsKind.SPAM) caller.copy(verdict = Verdict(Action.ALLOW, Risk.SPAM, v.reasons.firstOrNull().orEmpty())) else caller, latest, v)
    }.sortedByDescending { it.last.time }
}

@Composable
fun TextsScreen(go: (String) -> Unit) {
    val context = LocalContext.current; val app = context.latch
    var kind by rememberSaveable { mutableStateOf(SmsKind.PERSONAL) }
    val threads by load { loadThreads(app) }
    Page("Texts") {
        if (!context.has(READ_SMS)) { Empty("Sort your texts on this phone", "Latch can sort messages into personal, codes, bills, promotions and spam, and warn you about scams. Nothing is sent anywhere, and your usual messages app keeps working.", "Allow reading texts") { go("setup") }; return@Page }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SmsKind.entries.forEach { k ->
                val n = threads?.count { it.verdict.kind == k } ?: 0
                FilterChip(kind == k, { kind = k }, { Text(if (n > 0) "${k.title} $n" else k.title) })
            }
        }
        val list = threads?.filter { it.verdict.kind == kind }
        when {
            list == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            list.isEmpty() -> Empty("Nothing under ${kind.title.lowercase()}", "New texts are sorted here as they arrive.")
            else -> LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
                items(list) { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            CallerRow(t.caller, t.verdict.reasons.firstOrNull()?.takeIf { t.verdict.kind == SmsKind.SPAM } ?: t.last.body.replace('\n', ' '), if (t.verdict.code == null) context.shortTime(t.last.time) else "") { go("thread:${t.sender}") }
                        }
                        t.verdict.code?.let { code -> TextButton({ context.copy(code) }, Modifier.padding(end = 8.dp)) { Text("Copy $code") } }
                    }
                }
            }
        }
    }
}

@Composable
fun ThreadScreen(sender: String, back: () -> Unit, go: (String) -> Unit) {
    val context = LocalContext.current; val app = context.latch
    val texts by load(sender) { app.phonebook.texts(5000).filter { senderKey(app, it.sender) == sender } }
    val caller by load(sender) { app.directory.identify(sender) }
    val list = texts ?: return
    val c = caller ?: return
    val isNumber = c.number != null
    Page(if (isNumber) c.title else sender, back, actions = { if (isNumber) TextButton({ go("number:${c.key}") }) { Text("Details") } }) {
        LazyColumn(Modifier.weight(1f), reverseLayout = true, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(list) { t ->
                val v = remember(t) { if (t.incoming) SmsClassifier.classify(t.body, c.isContact, isNumber) else null }
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (t.incoming) Alignment.Start else Alignment.End) {
                    Surface(Modifier.widthIn(max = 320.dp), RoundedCornerShape(18.dp), when { v?.kind == SmsKind.SPAM -> MaterialTheme.colorScheme.errorContainer; t.incoming -> MaterialTheme.colorScheme.surfaceContainerLow; else -> MaterialTheme.colorScheme.primaryContainer }) {
                        Column(Modifier.padding(14.dp, 10.dp)) {
                            // Links are left as plain text on purpose: a scam link should take effort to open.
                            SelectionContainer { Text(t.body) }
                            if (v?.kind == SmsKind.SPAM) {
                                Spacer(Modifier.height(8.dp))
                                Text("Looks like a scam", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
                                v.reasons.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer) }
                            }
                            v?.code?.let { code -> TextButton({ context.copy(code) }, contentPadding = PaddingValues(0.dp)) { Text("Copy $code") } }
                        }
                    }
                    Text(context.fullTime(t.time), Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (isNumber) FilledTonalButton({ context.message(sender) }, Modifier.fillMaxWidth().padding(16.dp, 8.dp)) { Text("Reply in your messages app") }
    }
}
