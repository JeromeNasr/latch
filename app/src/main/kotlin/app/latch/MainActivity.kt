package app.latch

import android.Manifest.permission.READ_CALL_LOG
import android.Manifest.permission.READ_SMS
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.Telephony
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Modifier
import app.latch.data.ListKind
import app.latch.data.has
import app.latch.engine.ListParser
import app.latch.ui.*
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private val incoming = mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) incoming.value = intent
        setContent {
            val tick by latch.changes.collectAsState()
            val theme = remember(tick) { latch.prefs.theme }
            val dark = theme == 2 || (theme == 0 && isSystemInDarkTheme())
            LaunchedEffect(dark) {
                val bars = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0x66000000)
                enableEdgeToEdge(bars, bars)
            }
            LatchTheme(theme) { Root(incoming.value, { incoming.value = null }, ::import) }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); incoming.value = intent }
    /** Keeps the open screen current when a call ends or a text arrives. */
    private val watcher = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = latch.changed()
    }
    override fun onResume() {
        super.onResume()
        // Registered here rather than once, because the permissions may only just have been granted.
        if (has(READ_CALL_LOG)) contentResolver.registerContentObserver(CallLog.Calls.CONTENT_URI, true, watcher)
        if (has(READ_SMS)) contentResolver.registerContentObserver(Telephony.Sms.CONTENT_URI, true, watcher)
        // Coming back may mean new permissions or calls. The first time, the screens are loading anyway.
        if (seenBefore) latch.changed() else seenBefore = true
    }
    private var seenBefore = false
    override fun onPause() { contentResolver.unregisterContentObserver(watcher); super.onPause() }

    private fun import(uri: Uri, kind: ListKind) {
        toast("Importing…")
        val app = latch
        thread {
            val message = try {
                val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
                    ?.substringBeforeLast('.')?.take(60) ?: "Imported list"
                val r = contentResolver.openInputStream(uri)!!.bufferedReader().use { ListParser(app.numbers).parse(it) }
                if (r.entries.isEmpty() && r.prefixes.isEmpty()) "No phone numbers found in that file"
                else {
                    app.db.importList(name, kind, r)
                    "Added ${plural(r.entries.size, "number")}" + (if (kind == ListKind.SPAM && r.prefixes.isNotEmpty()) " and ${plural(r.prefixes.size, "pattern")}" else "") + " from $name"
                }
            } catch (e: Exception) { android.util.Log.w("Latch", "Import failed", e); "That file could not be read" }
            app.changed()
            runOnUiThread { app.toast(message) }
        }
    }
}

/** Pages that home screen shortcuts may open. */
private val SHORTCUTS = setOf("keypad", "check", "protection")

private class Tab(val route: String, val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)
private val allTabs = listOf(Tab("calls", "Calls", Icons.Filled.Call), Tab("keypad", "Keypad", KeypadIcon), Tab("texts", "Texts", Icons.Filled.Email), Tab("protection", "Protection", Icons.Filled.Lock))

@Composable
fun Root(intent: Intent?, consumed: () -> Unit, import: (Uri, ListKind) -> Unit, start: String = "calls") {
    val app = androidx.compose.ui.platform.LocalContext.current.latch
    val stack = rememberSaveable(saver = listSaver<SnapshotStateList<String>, String>({ it.toList() }, { mutableStateListOf<String>().apply { addAll(it) } })) {
        mutableStateListOf(if (app.prefs.setupDone) start else "welcome")
    }
    var offered by remember { mutableStateOf<Uri?>(null) }
    LaunchedEffect(intent) {
        val i = intent ?: return@LaunchedEffect
        i.getStringExtra("number")?.let { if (app.prefs.setupDone && it.isNotEmpty()) stack.add("number:$it") }
        (i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) ?: i.getCharSequenceExtra(Intent.EXTRA_TEXT))?.toString()?.trim()?.takeIf { it.isNotEmpty() && app.prefs.setupDone }?.let { text ->
            val onlyNumber = text.length <= 25 && text.none { c -> c.isLetter() } && text.count(Char::isDigit) >= 3
            val key = if (onlyNumber) app.numbers.key(text) else null
            stack.add(if (key != null) "number:$key" else "check:" + text.take(5000))
        }
        i.getStringExtra("open")?.let { if (app.prefs.setupDone && it in SHORTCUTS && stack.last() != it) { stack.clear(); stack.add("calls"); stack.add(it) } }
        @Suppress("DEPRECATION")
        offered = if (i.action == Intent.ACTION_VIEW) i.data else if (i.action == Intent.ACTION_SEND) i.getParcelableExtra(Intent.EXTRA_STREAM) else null
        consumed()
    }
    val route = stack.last()
    val go: (String) -> Unit = { if (!it.endsWith(":") && !it.endsWith(":null") && stack.last() != it) stack.add(it) }
    val holder = rememberSaveableStateHolder()
    // Forget what was typed on a page once it is left, so a form never reopens with the last entry.
    val back: () -> Unit = { if (stack.size > 1) holder.removeState(stack.removeAt(stack.lastIndex)) }
    BackHandler(stack.size > 1, back)

    val tabs = if (app.readsTexts) allTabs else allTabs.filter { it.route != "texts" }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            holder.SaveableStateProvider(route) {
                val arg = route.substringAfter(':')
                when (route.substringBefore(':')) {
                    "welcome" -> SetupScreen(true) { app.prefs.setupDone = true; stack[0] = "calls"; app.changed() }
                    "calls" -> CallsScreen(go)
                    "keypad" -> KeypadScreen(go)
                    "texts" -> TextsScreen(go)
                    "protection" -> ProtectionScreen(go)
                    "number" -> NumberScreen(arg, back, go)
                    "edit" -> EditScreen(arg, back)
                    "newrule" -> NewRuleScreen(back)
                    "newblock" -> BlockNumberScreen(back)
                    "thread" -> ThreadScreen(arg, back, go)
                    "rules" -> RulesScreen(back, go)
                    "people" -> PeopleScreen(back, go)
                    "lists" -> ListsScreen(back, import)
                    "settings" -> SettingsScreen(back, go)
                    "setup" -> SetupScreen(false, back)
                    "fake" -> FakeCallSetup(back)
                    "check" -> CheckScreen(if (':' in route) arg else "", back, go)
                }
            }
        }
        if (tabs.any { it.route == route }) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            tabs.forEach { t -> NavigationBarItem(route == t.route, { stack.clear(); stack.add("calls"); if (t.route != "calls") stack.add(t.route) }, { Icon(t.icon, null) }, label = { Text(t.title) }, colors = NavigationBarItemDefaults.colors(selectedTextColor = MaterialTheme.colorScheme.primary)) }
        } else Spacer(Modifier.navigationBarsPadding())
    }
    offered?.let { uri ->
        AlertDialog({ offered = null }, title = { Text("Import this file?") }, text = { Text("Choose what the numbers in it are. Spam numbers are blocked according to your Protection settings. Names are shown when those numbers call.") },
            confirmButton = { TextButton({ import(uri, ListKind.SPAM); offered = null }) { Text("Spam numbers") } },
            dismissButton = { TextButton({ import(uri, ListKind.NAMES); offered = null }) { Text("Names") } })
    }
}
