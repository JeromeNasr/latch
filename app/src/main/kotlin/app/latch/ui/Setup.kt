package app.latch.ui

import android.Manifest.permission.*
import android.app.role.RoleManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.latch.call.Notifier
import app.latch.data.has
import app.latch.latch
import app.latch.lite
import app.latch.readsTexts

@Composable
fun SetupScreen(first: Boolean, done: () -> Unit) {
    val context = LocalContext.current; val app = context.latch
    val tick by app.changes.collectAsState() // ticks on every return to the app, which re-reads what is granted
    val packageUri = Uri.parse("package:${context.packageName}")
    val screen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { app.changed() }
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> if (r.isNotEmpty() && r.values.none { it }) refused = true; app.changed() }
    fun open(i: Intent) = runCatching { screen.launch(i) }.onFailure { context.toast("Your phone doesn't offer this setting") }
    val appInfo = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri)

    Page(if (first) "Set up Latch" else "Permissions", if (first) null else done) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            key(tick) {
                Text("Everything Latch reads stays on this phone. It has no internet access at all.", Modifier.padding(16.dp, 4.dp, 16.dp, 12.dp), style = MaterialTheme.typography.bodyLarge)
                Step("Screen incoming calls", "Lets Latch check each call before it rings. Your usual phone app stays in charge of calling.", context.isScreeningApp(), "Turn on") {
                    val rm = context.getSystemService(RoleManager::class.java)
                    if (rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) open(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)) else context.toast("This device can't screen calls")
                }
                val calls = if (context.lite) listOf(READ_CONTACTS) else listOf(READ_CONTACTS, READ_CALL_LOG, READ_PHONE_STATE, CALL_PHONE)
                Step(if (context.lite) "Contacts" else "Contacts and calls", if (context.lite) "To recognise people you know." else "To recognise people you know, show your call list and notice when a call ends.", calls.all(context::has), "Allow") { ask.launch(calls.toTypedArray()) }
                if (!context.lite) Step("Show over other apps", "Puts the caller's details on top of the ringing screen. Find Latch in the list that opens and switch it on.", Settings.canDrawOverlays(context), "Open settings") { open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri)) }
                if (Build.VERSION.SDK_INT >= 33) Step("Notifications", if (context.lite) "Shows who is calling and which calls were stopped." else "Tells you which calls were stopped, so you can undo a mistake.", context.has(POST_NOTIFICATIONS), "Allow") { ask.launch(arrayOf(POST_NOTIFICATIONS)) }
                if (context.readsTexts) Step("Texts (optional)", "Sorts messages and warns about scams. Latch can only read them, never send or delete.", context.has(READ_SMS) && context.has(RECEIVE_SMS), "Allow") { ask.launch(arrayOf(READ_SMS, RECEIVE_SMS)) }

                if (context.lite && !first && (Build.VERSION.SDK_INT < 33 || context.has(POST_NOTIFICATIONS))) {
                    LinkRow("Show me an example", "On a locked phone, a notification slides in at the top. While you use the phone, a short message appears at the bottom instead. This shows both.") {
                        val example = app.directory.identify("+442079460123").copy(name = "Example caller")
                        Notifier.incoming(app, example, slideIn = true); Notifier.flash(app, example)
                    }
                    LinkRow("Nothing slid in", "Open notification settings, then “Who is calling”, and allow pop-up or floating notifications. Some phones keep them off for new apps.") { open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }
                }
                if (!first) LinkRow("Keep Latch running", "Some phones, such as Xiaomi, Oppo, Vivo and Huawei, close apps to save power. In App info, switch on Autostart if you see it, and set battery use to unrestricted.") { open(appInfo) }

                Surface(Modifier.fillMaxWidth().padding(16.dp), MaterialTheme.shapes.large, if (refused) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Does Android say “Restricted setting”?", style = MaterialTheme.typography.titleMedium)
                        Text("That is normal for apps installed outside the Play Store. Open App info, tap the three dots at the top right, choose “Allow restricted settings”, then come back and try again.", Modifier.padding(top = 4.dp))
                        TextButton({ open(appInfo) }, contentPadding = PaddingValues(0.dp)) { Text("Open App info") }
                    }
                }
            }
        }
        if (first) Button(done, Modifier.fillMaxWidth().padding(16.dp, 8.dp).height(52.dp)) { Text("Start using Latch") }
    }
}

@Composable
private fun Step(title: String, why: String, ok: Boolean, button: String, onClick: () -> Unit) = Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(why, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (ok) Row(verticalAlignment = Alignment.CenterVertically) { Icon(Icons.Filled.Check, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(4.dp)); Text("On", color = MaterialTheme.colorScheme.primary) }
    else FilledTonalButton(onClick) { Text(button) }
}
