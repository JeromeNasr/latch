package app.latch.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.latch.call.FakeCall
import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import androidx.compose.foundation.clickable
import app.latch.R
import app.latch.call.PauseTile
import app.latch.latch
import app.latch.lite
import app.latch.readsTexts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

fun countryName(region: String): String = Locale.Builder().setRegion(region).build().displayCountry.ifBlank { region }

@Composable
fun SettingsScreen(back: () -> Unit, go: (String) -> Unit) {
    val context = LocalContext.current; val app = context.latch; val prefs = app.prefs
    val tick by app.changes.collectAsState()
    val scope = rememberCoroutineScope()
    var choosingCountry by rememberSaveable { mutableStateOf(false) }
    fun work(done: String, block: () -> Unit) { scope.launch {
        val ok = withContext(Dispatchers.IO) { runCatching(block) }
        context.toast(if (ok.isSuccess) done else "That file could not be used: ${ok.exceptionOrNull()?.message ?: "unknown problem"}")
    } }
    fun write(uri: android.net.Uri, text: String) = context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> if (uri != null) work("Backup saved") { write(uri, app.directory.export()) } }
    val share = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri -> if (uri != null) work("Block list saved. Send that file to a friend.") { write(uri, app.directory.exportBlockList()) } }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work("Backup restored") { app.directory.restore(context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }) }
    }

    Page("Settings", back) {
        key(tick) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 32.dp)) {
                fun flip(set: (Boolean) -> Unit): (Boolean) -> Unit = { set(it); app.changed() }
                SectionTitle("When the phone rings")
                ToggleRow("Show who is calling", if (context.lite) "A notification, and a short message at the bottom of the screen" else "A card over the call screen", prefs.popup, onChange = flip { prefs.popup = it })
                ToggleRow(if (context.lite) "Show it for contacts too" else "Show the card for contacts too", "Useful for reading your notes about them", prefs.popupContacts, prefs.popup, flip { prefs.popupContacts = it })
                ToggleRow("Say the caller's name", "Read aloud by your phone, unless it is on silent", prefs.announce, onChange = flip { prefs.announce = it })
                SectionTitle("Notifications")
                ToggleRow("Stopped calls", "A quiet note each time, with a way to undo it", prefs.notifyBlocked, onChange = flip { prefs.notifyBlocked = it })
                ToggleRow("Ask who an unknown caller was", "After the call ends", prefs.askAfter, onChange = flip { prefs.askAfter = it })
                if (context.readsTexts) ToggleRow("Warn about scam texts", "Checked on this phone", prefs.smsAlerts, onChange = flip { prefs.smsAlerts = it })
                SectionTitle("Tools")
                LinkRow("Check a message for scams", "Paste a text, or share it to Latch from your messages app") { go("check") }
                LinkRow("Fake a call", "Make your phone ring when you need an excuse to leave") { go("fake") }
                if (Build.VERSION.SDK_INT >= 33) LinkRow("Add a pause button to quick settings", "Lets every call ring for an hour, for when you expect a courier or a call back") {
                    context.getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(context, PauseTile::class.java), "Call blocking",
                        Icon.createWithResource(context, R.drawable.ic_mono), context.mainExecutor) { r -> if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) context.toast("It's already in your quick settings") }
                }
                SectionTitle("General")
                LinkRow("Home country", countryName(app.homeRegion()) + if (prefs.region.isEmpty()) ", from your SIM" else "") { choosingCountry = true }
                listOf("Follow the phone", "Light", "Dark").forEachIndexed { i, t -> Choice(t, if (i == 0) "Light or dark, like the rest of your apps" else "", prefs.theme == i) { prefs.theme = i; app.changed() } }
                LinkRow("Permissions", "See what Latch can use, and keep it running") { go("setup") }
                SectionTitle("Your data")
                LinkRow("Back up", "Names, notes, blocked numbers, patterns and settings, in one file") { save.launch("latch-backup.json") }
                LinkRow("Restore a backup") { restore.launch(arrayOf("*/*")) }
                LinkRow("Share my block list", "Saves a file that another Latch user can import") { share.launch("latch-block-list.csv") }
                SectionTitle("Privacy")
                Text("Latch has no internet permission, so Android blocks it from sending anything anywhere. There is no account, no ads and no tracking. You can check this under App info, Permissions.\n\n" +
                    "The price of that privacy: Latch can't know a stranger's name unless you saved it or imported it. Apps that can do so by collecting the contact lists of everyone who installs them.",
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
    if (choosingCountry) {
        val all = remember { listOf("" to "Use my SIM's country") + Locale.getISOCountries().map { it to countryName(it) }.sortedBy { it.second } }
        AlertDialog({ choosingCountry = false }, title = { Text("Home country") }, confirmButton = { TextButton({ choosingCountry = false }) { Text("Close") } }, text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) { items(all) { (code, name) -> Choice(name, "", prefs.region == code) { prefs.region = code; app.changed(); choosingCountry = false } } }
        })
    }
}

@Composable
fun FakeCallSetup(back: () -> Unit) {
    val context = LocalContext.current
    var name by rememberSaveable { mutableStateOf("Home") }
    var seconds by rememberSaveable { mutableIntStateOf(10) }
    Page("Fake a call", back) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Your phone will ring as if someone called. Nothing is dialled and it costs nothing." + if (context.lite) " The screen goes dark while you wait. Leave it on, face down if you like." else "", Modifier.padding(16.dp, 8.dp), style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().padding(16.dp, 8.dp), singleLine = true, label = { Text("Who is calling?") })
            listOf(10 to "In 10 seconds", 60 to "In 1 minute", 300 to "In 5 minutes", 900 to "In 15 minutes").forEach { (s, t) -> Choice(t, "", seconds == s) { seconds = s } }
            Button({ FakeCall.schedule(context, name, seconds); if (!context.lite) context.toast("Your phone will ring. You can lock it now."); back() }, Modifier.padding(16.dp), enabled = name.isNotBlank()) { Text(if (context.lite) "Start waiting" else "Schedule call") }
        }
    }
}

/** Shows how to get out, then goes dark so the phone looks switched off until it rings. */
@Composable
fun FakeCallWait(until: Long, dim: (Boolean) -> Unit, onCancel: () -> Unit, onDue: () -> Unit) {
    var hint by remember { mutableIntStateOf(1) }
    LaunchedEffect(Unit) { delay((until - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0)); onDue() }
    LaunchedEffect(hint) { if (hint > 0) { dim(false); delay(4000); hint = 0 } else dim(true) }
    Box(Modifier.fillMaxSize().background(Color.Black).clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClickLabel = "Show options") { hint++ }, Alignment.Center) {
        if (hint > 0) Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Your phone will ring soon", color = Color.White, fontSize = 22.sp, textAlign = TextAlign.Center)
            Text("This screen is about to go dark. Leave it on. Tap it to see this again.", Modifier.padding(top = 8.dp, bottom = 24.dp), color = Color(0xFFB5C8CE), textAlign = TextAlign.Center)
            OutlinedButton(onCancel) { Text("Cancel", color = Color.White) }
        }
    }
}

@Composable
fun FakeCallScreen(name: String, onAnswer: () -> Unit, onEnd: () -> Unit) {
    var talking by rememberSaveable { mutableStateOf(false) }
    var seconds by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(talking) { while (talking) { delay(1000); seconds++ } }
    Column(Modifier.fillMaxSize().background(Color(0xFF10242B)).systemBarsPadding().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(72.dp))
        Text(name, color = Color.White, fontSize = 36.sp, lineHeight = 42.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(if (talking) "%d:%02d".format(seconds / 60, seconds % 60) else "Incoming call", color = Color(0xFFB5C8CE), fontSize = 18.sp)
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            RoundAction("End", Color(0xFFB3261E), Icons.Filled.Close, onEnd)
            if (!talking) RoundAction("Answer", Color(0xFF1E7D46), Icons.Filled.Call) { talking = true; onAnswer() }
        }
        Spacer(Modifier.height(48.dp))
    }
}

@Composable
private fun RoundAction(label: String, color: Color, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    FilledIconButton(onClick, Modifier.size(76.dp), shape = CircleShape, colors = IconButtonDefaults.filledIconButtonColors(color, Color.White)) { Icon(icon, label, Modifier.size(32.dp)) }
    Text(label, Modifier.padding(top = 10.dp), color = Color.White)
}
