package app.latch.ui

import android.Manifest.permission.CALL_PHONE
import android.app.role.RoleManager
import android.content.*
import android.net.Uri
import android.provider.ContactsContract
import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.latch.data.has

fun Context.isScreeningApp() = getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

private fun Context.start(i: Intent) = try { startActivity(i) } catch (_: Exception) { toast("No app on this phone can do that") }
fun Context.call(number: String) = start(Intent(if (has(CALL_PHONE)) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
fun Context.message(number: String) = start(Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", number, null)))
fun Context.browse(url: String) = start(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
fun Context.webSearch(number: String) = browse("https://duckduckgo.com/?q=" + Uri.encode("\"$number\""))
fun Context.addContact(number: String, name: String?) = start(Intent(ContactsContract.Intents.Insert.ACTION).setType(ContactsContract.RawContacts.CONTENT_TYPE)
    .putExtra(ContactsContract.Intents.Insert.PHONE, number).putExtra(ContactsContract.Intents.Insert.NAME, name))
fun Context.copy(text: String) { getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("code", text)); toast("Copied $text") }

fun Modifier.combinedClickableKey(onClick: () -> Unit, onLong: () -> Unit, label: String?) =
    fillMaxSize().combinedClickable(role = Role.Button, onLongClick = onLong, onClick = onClick).let { m -> if (label == null) m else m.semantics { contentDescription = label } }
fun Modifier.selectableRow(selected: Boolean, enabled: Boolean, onClick: () -> Unit) = selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
