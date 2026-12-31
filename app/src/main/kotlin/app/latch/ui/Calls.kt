package app.latch.ui

import android.Manifest.permission.READ_CALL_LOG
import android.provider.CallLog.Calls
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.latch.LatchApp
import app.latch.data.*
import app.latch.engine.*
import app.latch.latch
import app.latch.lite

class CallItem(val caller: Caller, val type: Int, val time: Long, val count: Int, val stopped: String?)

private enum class Show(val title: String) { ALL("All"), MISSED("Missed"), UNKNOWN("Unknown"), STOPPED("Stopped") }

/** The newest calls alone, for the very first start, when going through the whole address book takes a while. */
fun loadNewest(app: LatchApp): List<CallItem>? = if (app.phonebook.indexed) null else loadCalls(app, 25, app.directory.known(null))

fun loadCalls(app: LatchApp, limit: Int = 600, known: Directory.Known = app.directory.known()): List<CallItem> {
    val cache = HashMap<String, Caller>()
    val out = ArrayList<CallItem>()
    for (c in app.phonebook.calls(limit)) {
        val caller = cache.getOrPut(c.number.orEmpty()) { app.directory.identify(c.number, known, c.cachedName, placeAnyway = false) }
        val last = out.lastOrNull()
        if (last != null && last.caller.key == caller.key && last.type == c.type && last.caller.number != null) out[out.lastIndex] = CallItem(caller, c.type, last.time, last.count + 1, null)
        else out += CallItem(caller, c.type, c.time, 1, null)
    }
    if (limit >= 600) app.directory.keep(cache.keys)
    return out
}

fun loadStopped(app: LatchApp): List<CallItem> {
    val known = app.directory.known()
    return app.db.seen().filter { it.action != Action.ALLOW }.take(300).map {
        CallItem(app.directory.identify(it.key, known, placeAnyway = false), Calls.BLOCKED_TYPE, it.time, 1, (if (it.action == Action.SILENCE) "Silenced" else "Blocked") + ": " + it.reason)
    }
}

private fun typeName(t: Int) = when (t) {
    Calls.INCOMING_TYPE -> "Incoming"; Calls.OUTGOING_TYPE -> "Outgoing"; Calls.MISSED_TYPE -> "Missed"
    Calls.REJECTED_TYPE -> "Declined"; Calls.BLOCKED_TYPE -> "Blocked"; Calls.VOICEMAIL_TYPE -> "Voicemail"; else -> "Call"
}

@Composable
fun CallsScreen(go: (String) -> Unit) {
    val context = LocalContext.current; val app = context.latch
    var query by rememberSaveable { mutableStateOf("") }
    var show by rememberSaveable { mutableStateOf(Show.ALL) }
    val newest by load { if (app.shownCalls == null) loadNewest(app) else null }
    val all by load(start = app.shownCalls) { loadCalls(app).also { app.shownCalls = it } }
    val calls = all ?: newest
    val stopped by load(show == Show.STOPPED) { if (show == Show.STOPPED) loadStopped(app) else null }
    val contacts by load { app.phonebook.contacts() }
    val ready by load { context.isScreeningApp() }

    Page("Calls", actions = { IconButton({ go("settings") }) { Icon(Icons.Filled.Settings, "Settings") } }) {
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true, shape = RoundedCornerShape(16.dp),
            placeholder = { Text("Search a name or number") }, leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Filled.Close, "Clear search") } })
        if (query.isNotBlank()) { SearchResults(query, calls.orEmpty(), contacts.orEmpty(), go); return@Page }

        if (ready == false) Surface(Modifier.fillMaxWidth().padding(16.dp, 12.dp, 16.dp, 0.dp), RoundedCornerShape(16.dp), MaterialTheme.colorScheme.errorContainer) {
            Row(Modifier.padding(16.dp, 8.dp, 8.dp, 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Latch isn't screening your calls yet.", Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton({ go("setup") }) { Text("Finish setup", color = MaterialTheme.colorScheme.onErrorContainer) }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Lite only learns of missed calls when the phone reports how calls ended, and not every phone does.
            val missed = !context.lite || calls.orEmpty().any { it.type == Calls.MISSED_TYPE || it.type == Calls.REJECTED_TYPE }
            Show.entries.filter { it != Show.MISSED || missed }.forEach { FilterChip(show == it, { show = it }, { Text(it.title) }) }
        }
        val list = remember(show, calls, stopped) {
            when (show) {
                Show.ALL -> calls
                Show.MISSED -> calls?.filter { it.type == Calls.MISSED_TYPE || it.type == Calls.REJECTED_TYPE }
                Show.UNKNOWN -> calls?.filter { it.caller.name == null }
                Show.STOPPED -> stopped
            }
        }
        val rows = remember(list) { list?.withDays().orEmpty() }
        val clock = remember { android.text.format.DateFormat.getTimeFormat(context) }
        when {
            list == null -> Loading("Reading your calls…")
            show != Show.STOPPED && !context.lite && !context.has(READ_CALL_LOG) -> Empty("Your call list goes here", "Latch needs permission to read the call log. It stays on this phone.", "Finish setup") { go("setup") }
            list.isEmpty() -> when (show) {
                Show.STOPPED -> Empty("Nothing stopped yet", "Calls that Latch blocks or silences are listed here with the reason, so you can undo a mistake.")
                Show.UNKNOWN -> Empty("No unknown callers", "Everyone in your call log has a name.")
                else -> Empty("No calls here", if (context.lite) "Calls appear here from the moment you set Latch up." else "Calls appear as soon as you make or receive one.")
            }
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(rows, contentType = { it is CallItem }) { i ->
                    if (i !is CallItem) { DayTitle(context.dayName(i as java.time.LocalDate)); return@items }
                    val c = i.caller
                    val what = i.stopped ?: when {
                        c.risk == Risk.SPAM || c.risk == Risk.SUSPICIOUS -> c.verdict.reason
                        c.name == null && c.place.isNotBlank() -> "${typeName(i.type)}, ${c.place}"
                        else -> typeName(i.type)
                    }
                    CallerRow(c, what, clock.format(i.time), alert = i.type == Calls.MISSED_TYPE, count = i.count, quick = true) { go("number:${c.key}") }
                }
            }
        }
    }
}

/** Puts a date in front of each day's calls. */
fun List<CallItem>.withDays(): List<Any> = buildList {
    val zone = java.time.ZoneId.systemDefault(); var day: java.time.LocalDate? = null
    for (c in this@withDays) { val d = java.time.Instant.ofEpochMilli(c.time).atZone(zone).toLocalDate(); if (d != day) { add(d); day = d }; add(c) }
}

@Composable
private fun DayTitle(text: String) = Text(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun SearchResults(query: String, calls: List<CallItem>, contacts: List<Contact>, go: (String) -> Unit) {
    val app = LocalContext.current.latch
    val results by load(query, calls, contacts) {
        // Typing the next letter cancels this one before it has cost anything.
        kotlinx.coroutines.delay(80)
        val digits = query.filter { it.isDigit() }
        fun hit(name: String?, number: String) = name?.contains(query.trim(), true) == true || (digits.length >= 3 && number.filter { it.isDigit() }.contains(digits.trimStart('0')))
        val keys = LinkedHashSet<String>()
        app.numbers.parse(query)?.takeIf { digits.length >= 3 }?.let { keys += it.key }
        contacts.filter { hit(it.name, it.number) }.take(40).mapNotNullTo(keys) { app.numbers.key(it.number) }
        app.db.people().filter { hit(it.name, it.key) || it.note.contains(query.trim(), true) }.take(40).mapTo(keys) { it.key }
        calls.map { it.caller }.filter { hit(it.name, it.key) && it.key.isNotEmpty() }.take(40).mapTo(keys) { it.key }
        val known = app.directory.known(); keys.map { app.directory.identify(it, known) }
    }
    val list = results ?: return
    if (list.isEmpty()) Empty("No match for “$query”", "Search covers your contacts, names you saved, notes and past calls. Type a full number to look it up.")
    else LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) { items(list) { CallerRow(it, if (it.name != null) it.pretty else it.verdict.reason + it.place.let { p -> if (p.isBlank()) "" else ". $p" }) { go("number:${it.key}") } } }
}

@Composable
fun NumberScreen(key: String, back: () -> Unit, go: (String) -> Unit) {
    val context = LocalContext.current; val app = context.latch
    val caller by load(key) { app.directory.identify(key) }
    val history by load(key) { if (context.lite) app.phonebook.calls(1000, key = key) else app.phonebook.calls(3000).filter { app.numbers.key(it.number).orEmpty() == key } }
    val stopped by load(key) { app.db.seen(key = key).filter { it.action != Action.ALLOW } }
    val c = caller ?: return

    Page("", back) {
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Avatar(c.title, c.risk, 80.dp)
                    Spacer(Modifier.height(16.dp))
                    Text(c.title, style = MaterialTheme.typography.headlineMedium.digits)
                    if (c.name != null) Text(c.pretty, style = MaterialTheme.typography.titleMedium.digits, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (c.place.isNotBlank()) Text(c.place, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (c.risk != Risk.UNKNOWN || c.name == null) Text(c.verdict.reason, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge,
                        color = when (c.risk) { Risk.SPAM -> MaterialTheme.colorScheme.error; Risk.SUSPICIOUS -> MaterialTheme.colorScheme.tertiary; else -> MaterialTheme.colorScheme.onSurface })
                    c.person?.note?.takeIf { it.isNotBlank() }?.let { Text(it, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyLarge) }
                    if (c.number != null) {
                        Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ context.call(key) }) { Icon(Icons.Filled.Call, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Call") }
                            FilledTonalButton({ context.message(key) }) { Text("Message") }
                        }
                    }
                }
            }
            if (c.number != null) item {
                Spacer(Modifier.height(16.dp))
                val mark = c.person?.mark ?: Mark.NONE
                if (mark == Mark.BLOCKED) LinkRow("Unblock", "Let this number ring again") { app.directory.mark(key, Mark.NONE) }
                else LinkRow("Block this number", "It will be stopped every time", danger = true) { app.directory.mark(key, Mark.BLOCKED) }
                if (mark == Mark.ALLOWED) LinkRow("Remove from always allowed", "Your blocking rules will apply again") { app.directory.mark(key, Mark.NONE) }
                else if (!c.isContact) LinkRow("Always allow", "Rings even if a rule or list would stop it") { app.directory.mark(key, Mark.ALLOWED) }
                LinkRow(if (c.person?.name.isNullOrBlank() && c.person?.note.isNullOrBlank()) "Add a name or note" else "Edit name or note", "Shown when they call, without cluttering your contacts") { go("edit:$key") }
                if (!c.isContact) LinkRow("Save to contacts") { context.addContact(key, c.name) }
                LinkRow("Search the web for this number", "Opens your browser, so your search engine will see the number") { context.webSearch(key) }
            }
            val h = history.orEmpty(); val s = stopped.orEmpty()
            if (h.isNotEmpty()) {
                item {
                    SectionTitle("History")
                    val talk = h.sumOf { it.seconds }
                    Text(plural(h.size, "call") + if (talk > 0) ", ${duration(talk)} in total" else "", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(h.take(100)) { HistoryRow(typeName(it.type) + if (it.seconds > 0) ", ${duration(it.seconds)}" else if (it.about.isNotEmpty()) ", ${it.about}" else "", context.fullTime(it.time)) }
            }
            if (s.isNotEmpty()) {
                item { SectionTitle("Stopped by Latch") }
                items(s.take(50)) { HistoryRow(it.reason, context.fullTime(it.time)) }
            }
        }
    }
}

@Composable
private fun HistoryRow(what: String, time: String) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
    Text(what, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    Text(time, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium.digits, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun KeypadScreen(go: (String) -> Unit) {
    val context = LocalContext.current; val app = context.latch
    var typed by rememberSaveable { mutableStateOf("") }
    val contacts by load { app.phonebook.contacts() }
    val entries by load(contacts) { contacts.orEmpty().map { it to T9.Entry(it.name, it.number) } }
    val found by load(typed, entries) {
        val q = T9.dialled(typed)
        if (q.isEmpty()) emptyList() else entries.orEmpty().asSequence().filter { it.second.matches(q) }.map { it.first }.distinctBy { it.number.filter(Char::isDigit) }.take(20).toList()
    }
    val matches = if (typed.isEmpty()) emptyList() else found.orEmpty()
    val place by load(typed) { if (typed.length < 5) "" else app.numbers.parse(typed)?.let(app.numbers::describe).orEmpty() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        LazyColumn(Modifier.weight(1f)) {
            items(matches) { m ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        CallerRow(Caller(m.number, null, m.name, Verdict(Action.ALLOW, Risk.TRUSTED, ""), "", null, true), m.number) { go("number:${app.numbers.key(m.number)}") }
                    }
                    IconButton({ context.call(m.number) }, Modifier.padding(end = 8.dp)) { Icon(Icons.Filled.Call, "Call ${m.name}", tint = MaterialTheme.colorScheme.primary) }
                }
            }
        }
        Text(typed, Modifier.fillMaxWidth().padding(horizontal = 24.dp), style = MaterialTheme.typography.headlineLarge.digits, textAlign = TextAlign.Center, maxLines = 1,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = 32.sp))
        Text(place.orEmpty(), Modifier.fillMaxWidth().heightIn(min = 24.dp), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val keys = listOf("1" to "", "2" to "ABC", "3" to "DEF", "4" to "GHI", "5" to "JKL", "6" to "MNO", "7" to "PQRS", "8" to "TUV", "9" to "WXYZ", "*" to "", "0" to "+", "#" to "")
        Column(Modifier.widthIn(max = 420.dp).align(Alignment.CenterHorizontally).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            keys.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { (k, sub) -> Key(k, sub, Modifier.weight(1f), onLong = { if (k == "0") typed += "+" }) { typed += k } }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton({ go("number:${app.numbers.key(typed)}") }, Modifier.weight(1f), enabled = typed.count(Char::isDigit) >= 3) { Text("Who is it?") }
                Button({ context.call(typed) }, Modifier.weight(1.2f).height(56.dp), enabled = typed.isNotEmpty()) { Icon(Icons.Filled.Call, null); Spacer(Modifier.width(8.dp)); Text("Call") }
                Key("⌫", "", Modifier.weight(1f), plain = true, label = "Delete", onLong = { typed = "" }) { typed = typed.dropLast(1) }
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun Key(k: String, sub: String, modifier: Modifier, plain: Boolean = false, label: String? = null, onLong: () -> Unit = {}, onClick: () -> Unit) {
    Surface(modifier.height(56.dp), RoundedCornerShape(16.dp), if (plain) MaterialTheme.colorScheme.background else MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.combinedClickableKey(onClick, onLong, label), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(k, fontSize = 24.sp, lineHeight = 26.sp)
            if (sub.isNotEmpty()) Text(sub, fontSize = 11.sp, lineHeight = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
