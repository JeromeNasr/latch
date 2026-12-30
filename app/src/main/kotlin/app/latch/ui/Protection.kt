package app.latch.ui

import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.latch.call.PAUSE
import app.latch.data.*
import app.latch.engine.*
import app.latch.latch
import app.latch.lite
import kotlinx.coroutines.delay
import java.util.Calendar

@Composable
fun ProtectionScreen(go: (String) -> Unit) {
    val context = LocalContext.current; val app = context.latch
    val tick by app.changes.collectAsState()
    val p = remember(tick) { app.prefs.policy }
    fun set(new: Policy) { app.prefs.policy = new; app.changed() }
    val stopped by load { app.db.stopped(System.currentTimeMillis() - 7 * Directory.DAY) }
    val lists by load { app.db.lists() }
    val rules by load { app.db.rules().size }
    val checked by load { app.db.lastChecked() ?: 0L }
    val screening by load { context.isScreeningApp() }
    val people by load { app.db.people().count { it.mark != Mark.NONE } }

    Page("Protection") {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
            val until = app.prefs.pausedUntil
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(tick) { while (true) { now = System.currentTimeMillis(); if (app.prefs.pausedUntil <= now) break; delay(minOf(30_000L, app.prefs.pausedUntil - now + 50)) } }
            val paused = p.enabled && until > now
            fun pause(t: Long) { app.prefs.pausedUntil = t; app.changed() }
            BoltSwitch(p.enabled && !paused) { if (paused) pause(0) else set(p.copy(enabled = it)) }
            Text(if (paused) "Paused" else if (p.enabled) "Latched" else "Unlatched", Modifier.padding(16.dp, 16.dp, 16.dp, 0.dp), style = MaterialTheme.typography.headlineMedium)
            Text(if (paused) "Every call rings until ${context.clock(until)}, then blocking comes back by itself."
                else if (!p.enabled) "Callers are still labelled, but nobody is stopped. Tap the bolt to block again."
                else if ((stopped ?: 0) == 0) "No unwanted calls in the last 7 days." else plural(stopped!!, "unwanted call") + " stopped in the last 7 days.",
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (p.enabled) TextButton({ pause(if (paused) 0 else System.currentTimeMillis() + PAUSE) }, Modifier.padding(horizontal = 4.dp)) { Text(if (paused) "Resume now" else "Pause for 1 hour") }
            if (screening == false) LinkRow("Latch isn't screening calls", "Nothing can be stopped until you finish setup") { go("setup") }
            else checked?.let { t -> LinkRow(if (t == 0L) "No call checked yet" else "Last call checked: ${context.fullTime(t)}", if (t == 0L) "The time appears here after your next incoming call." else "If newer calls are missing, your phone may be closing Latch. See how to prevent that.") { go("setup") } }

            SectionTitle("Your lists")
            val spam = lists.orEmpty().filter { it.kind == ListKind.SPAM }
            LinkRow("Spam lists and caller names", if (spam.isEmpty()) "None added yet. Import a public list to recognise reported numbers." else "${plural(spam.sumOf { it.count }, "reported number")} in ${plural(spam.size, "list")}") { go("lists") }
            LinkRow("Blocked and allowed numbers", if ((people ?: 0) == 0) "None yet" else plural(people!!, "number")) { go("people") }
            LinkRow("Number patterns", if ((rules ?: 0) == 0) "Block a whole prefix, such as 0899" else plural(rules!!, "pattern")) { go("rules") }

            val on = p.enabled
            SectionTitle("Stop these callers")
            ToggleRow("Reported numbers", "Anything on your spam lists", p.blockListed, on) { set(p.copy(blockListed = it)) }
            if (p.blockListed && spam.isNotEmpty()) Stepper("Only if reported at least", p.minReports, on) { set(p.copy(minReports = it)) }
            ToggleRow("Telemarketing ranges", "Numbers reserved for sales calls in Brazil, France, India, Italy and Spain", p.blockTelemarketing, on) { set(p.copy(blockTelemarketing = it)) }
            ToggleRow("Hidden numbers", "Callers who withhold their number", p.blockHidden, on) { set(p.copy(blockHidden = it)) }
            ToggleRow("Impossible numbers", "Numbers that don't exist in any phone plan, usually faked", p.blockInvalid, on) { set(p.copy(blockInvalid = it)) }
            ToggleRow("Failed caller ID check", "When your carrier reports the number was forged", p.blockFailedVerification, on) { set(p.copy(blockFailedVerification = it)) }
            ToggleRow("Premium-rate numbers", "Expensive to call back", p.blockPremiumRate, on) { set(p.copy(blockPremiumRate = it)) }
            ToggleRow("Numbers from abroad", "Every country except ${countryName(app.homeRegion())}", p.blockForeign, on) { set(p.copy(blockForeign = it)) }
            ToggleRow("Lookalikes of my number", "Same first digits as yours, a common trick to seem local", p.blockNeighbour, on) { set(p.copy(blockNeighbour = it)) }
            if (p.blockNeighbour) {
                var mine by remember { mutableStateOf(p.myNumber) }
                OutlinedTextField(mine, { mine = it; set(app.prefs.policy.copy(myNumber = it)) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), enabled = on, singleLine = true,
                    label = { Text("Your phone number") }, supportingText = { Text("Needed for the comparison. Stored only on this phone.") }, isError = mine.isNotBlank() && app.numbers.parse(mine)?.valid != true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone))
            }

            SectionTitle("Let in only people I know")
            ToggleRow("Contacts only", "Stop everyone who isn't in your contacts, unless you named, allowed or recently called them", p.contactsOnly, on) { set(p.copy(contactsOnly = it)) }
            ToggleRow("Quiet hours", "Silence people you don't know at set times. People you know still ring.", p.quiet.enabled, on) { set(p.copy(quiet = p.quiet.copy(enabled = it))) }
            if (p.quiet.enabled) Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TimeButton("From", p.quiet.startMinute, on) { set(p.copy(quiet = p.quiet.copy(startMinute = it))) }
                TimeButton("Until", p.quiet.endMinute, on) { set(p.copy(quiet = p.quiet.copy(endMinute = it))) }
            }
            ToggleRow("Second try gets through", "Someone who calls again within 3 minutes rings, unless they look like spam", p.allowRepeat, on) { set(p.copy(allowRepeat = it)) }

            SectionTitle("How to stop a call")
            Choice("Hang up", "The phone never rings. Callers may reach voicemail.", p.spamAction == Action.BLOCK, on) { set(p.copy(spamAction = Action.BLOCK)) }
            Choice("Silence", "It rings out quietly and shows as missed.", p.spamAction == Action.SILENCE, on) { set(p.copy(spamAction = Action.SILENCE)) }
            Text("After you call an emergency number, Latch lets every call through for 24 hours so responders can reach you." + if (context.lite) " This works only if your phone reports that call to Latch, so check that blocking is off here if you are waiting for a call back." else "", Modifier.padding(16.dp, 20.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, enabled: Boolean, set: (Int) -> Unit) = Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
    TextButton({ set(value - 1) }, enabled = enabled && value > 1) { Text("Fewer") }
    Text(plural(value, "time"), style = MaterialTheme.typography.bodyLarge.digits)
    TextButton({ set(value + 1) }, enabled = enabled && value < 50) { Text("More") }
}

@Composable
private fun TimeButton(label: String, minute: Int, enabled: Boolean, set: (Int) -> Unit) {
    val context = LocalContext.current
    val shown = DateFormat.getTimeFormat(context).format(Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, minute / 60); set(Calendar.MINUTE, minute % 60) }.time)
    OutlinedButton({ TimePickerDialog(context, { _, h, m -> set(h * 60 + m) }, minute / 60, minute % 60, DateFormat.is24HourFormat(context)).show() }, enabled = enabled) { Text("$label $shown") }
}

@Composable
fun Choice(title: String, about: String, selected: Boolean, enabled: Boolean = true, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectableRow(selected, enabled, onClick).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, null, enabled = enabled); Spacer(Modifier.width(16.dp))
        Column { Text(title, style = MaterialTheme.typography.bodyLarge); if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }

@Composable
fun RulesScreen(back: () -> Unit, go: (String) -> Unit) {
    val app = LocalContext.current.latch
    val rules by load { app.db.rules() }
    Page("Number patterns", back, actions = { TextButton({ go("newrule") }) { Text("Add pattern") } }) {
        val list = rules ?: return@Page
        if (list.isEmpty()) Empty("Block a whole range", "Stop every number that starts with, contains or matches digits you choose. Handy for call centres that change the last digits each time.", "Add pattern") { go("newrule") }
        else LazyColumn {
            items(list, key = { it.id }) { r ->
                ListItem({ Text(r.pattern) }, supportingContent = { Text(r.type.title + if (r.note.isBlank()) "" else ". ${r.note}") }, colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                    trailingContent = { IconButton({ app.db.deleteRule(r.id); app.changed() }) { Icon(Icons.Filled.Delete, "Remove ${r.pattern}") } })
            }
        }
    }
}

@Composable
fun PeopleScreen(back: () -> Unit, go: (String) -> Unit) {
    val app = LocalContext.current.latch
    val people by load { val names = app.phonebook.nameIndex(); val rules = app.db.rules(); app.db.people().filter { it.mark != Mark.NONE }.map { app.directory.identify(it.key, names, rules) } }
    Page("Blocked and allowed", back, actions = { TextButton({ go("newblock") }) { Text("Block number") } }) {
        val list = people ?: return@Page
        if (list.isEmpty()) Empty("No numbers yet", "Block a number here, or open any call and choose Block this number.", "Block number") { go("newblock") }
        else LazyColumn {
            for (mark in listOf(Mark.BLOCKED, Mark.ALLOWED)) {
                val group = list.filter { it.person?.mark == mark }
                if (group.isNotEmpty()) item { SectionTitle(if (mark == Mark.BLOCKED) "Blocked" else "Always allowed") }
                items(group) { CallerRow(it, if (it.name != null) it.pretty else it.place) { go("number:${it.key}") } }
            }
        }
    }
}

@Composable
fun ListsScreen(back: () -> Unit, import: (android.net.Uri, ListKind) -> Unit) {
    val context = LocalContext.current; val app = context.latch
    val lists by load { app.db.lists() }
    var kind by rememberSaveable { mutableStateOf(ListKind.SPAM) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) import(uri, kind) }
    fun choose(k: ListKind) { kind = k; pick.launch(arrayOf("*/*")) }
    Page("Spam lists and names", back) {
        LazyColumn(contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Text("Latch has no internet access, so lists arrive as files you choose. It reads CSV, plain text (one number per line) and vCard. Importing a file with the same name again replaces the old one.",
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyLarge)
                Row(Modifier.padding(16.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ choose(ListKind.SPAM) }) { Text("Import spam list") }
                    OutlinedButton({ choose(ListKind.NAMES) }) { Text("Import names") }
                }
            }
            val all = lists.orEmpty()
            items(all, key = { it.id }) { l ->
                ListItem({ Text(l.name) }, colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                    supportingContent = { Text(plural(l.count, if (l.kind == ListKind.SPAM) "reported number" else "caller name") + ", added ${context.shortTime(l.added)}") },
                    trailingContent = { IconButton({ app.db.deleteList(l.id); app.changed() }) { Icon(Icons.Filled.Delete, "Remove ${l.name}") } })
            }
            item {
                SectionTitle("Where to find lists")
                LinkRow("US: FTC Do Not Call reports", "Numbers people reported to the US government, updated every weekday. Download a CSV in your browser, then import it here.") { context.browse("https://www.ftc.gov/policy-notices/open-government/data-sets/do-not-call-data") }
                LinkRow("Find lists for my country", "Searches the web in your browser") { context.browse("https://duckduckgo.com/?q=" + android.net.Uri.encode("spam phone numbers list csv ${countryName(app.homeRegion())}")) }
                Text("Friends using Latch can also share theirs: Settings, then Share my block list.", Modifier.padding(16.dp, 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
