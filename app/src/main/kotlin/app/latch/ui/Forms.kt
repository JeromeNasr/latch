package app.latch.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.latch.data.Person
import app.latch.engine.Mark
import app.latch.engine.RuleType
import app.latch.latch

/** A short form as its own page, with the save button where the keyboard can't cover it. */
@Composable
private fun Form(title: String, action: String, ready: Boolean, back: () -> Unit, onSave: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    Page(title, back, actions = { TextButton({ onSave(); back() }, enabled = ready) { Text(action) } }) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(vertical = 8.dp), Arrangement.spacedBy(12.dp), content = content)
    }

private val field = Modifier.fillMaxWidth().padding(horizontal = 16.dp)

@Composable
private fun startHere(): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    return field.focusRequester(focus)
}

@Composable
fun EditScreen(key: String, back: () -> Unit) {
    val app = LocalContext.current.latch
    val old = remember(key) { app.db.person(key) ?: Person(key) }
    var name by rememberSaveable { mutableStateOf(old.name) }
    var note by rememberSaveable { mutableStateOf(old.note) }
    Form("Name and note", "Save", true, back, { app.db.save((app.db.person(key) ?: Person(key)).copy(name = name, note = note)); app.changed() }) {
        Text(app.numbers.parse(key)?.pretty ?: key, field, style = MaterialTheme.typography.titleMedium.digits, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(name, { name = it }, startHere(), label = { Text("Name") }, singleLine = true, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words))
        OutlinedTextField(note, { note = it }, field, label = { Text("Note") }, minLines = 3, supportingText = { Text("Shown on the card when they call") }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
    }
}

@Composable
fun NewRuleScreen(back: () -> Unit) {
    val app = LocalContext.current.latch
    var type by rememberSaveable { mutableStateOf(RuleType.PREFIX) }
    var pattern by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    Form("New pattern", "Add", pattern.count(Char::isDigit) >= 2, back, { app.db.addRule(type, pattern, note); app.changed() }) {
        Column { RuleType.entries.forEach { t -> Choice(t.title, if (t == RuleType.WILDCARD) "# is one digit, * is any number of digits" else "", type == t) { type = t } } }
        OutlinedTextField(pattern, { pattern = it }, field, singleLine = true, label = { Text("Digits") }, placeholder = { Text(if (type == RuleType.WILDCARD) "0800 55 ## ##" else "0899") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), supportingText = { Text("At least 2 digits. Write it as you would dial it, or with + and the country code.") })
        OutlinedTextField(note, { note = it }, field, singleLine = true, label = { Text("Label (optional)") }, supportingText = { Text("Shown when a call matches") })
    }
}

@Composable
fun BlockNumberScreen(back: () -> Unit) {
    val app = LocalContext.current.latch
    var number by rememberSaveable { mutableStateOf("") }
    val parsed = remember(number) { app.numbers.parse(number)?.takeIf { it.key.count(Char::isDigit) >= 3 } }
    Form("Block a number", "Block", parsed != null, back, { app.directory.mark(parsed!!.key, Mark.BLOCKED) }) {
        OutlinedTextField(number, { number = it }, startHere(), singleLine = true, label = { Text("Phone number") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            supportingText = { Text(parsed?.let { "Will block ${it.key}" } ?: "Without a country code, your home country is assumed") })
    }
}
