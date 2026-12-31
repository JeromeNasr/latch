package app.latch.ui

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.latch.data.Caller
import app.latch.engine.Mark
import app.latch.engine.Risk
import app.latch.latch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Loads off the main thread and reloads whenever stored data changes. Null while loading for the first time. */
@Composable
fun <T> load(vararg keys: Any?, start: T? = null, block: suspend () -> T): State<T?> {
    val tick by LocalContext.current.latch.changes.collectAsState()
    return produceState(start, tick, *keys) { value = withContext(Dispatchers.IO) { block() } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(title: String, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(title, Modifier.semantics { heading() }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            actions = actions,
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.background),
        )
        content()
    }
}

@Composable
fun Avatar(title: String, risk: Risk, size: Dp = 44.dp) {
    Box(Modifier.size(size).clip(risk.shape).background(risk.fill), contentAlignment = Alignment.Center) {
        val letter = title.firstOrNull { it.isLetter() }?.uppercase()
        when {
            risk == Risk.SPAM || risk == Risk.SUSPICIOUS -> Icon(Icons.Filled.Warning, null, Modifier.size(size * 0.5f), tint = risk.ink)
            letter != null -> Text(letter, color = risk.ink, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.Medium)
            else -> Icon(Icons.Filled.Person, null, Modifier.size(size * 0.55f), tint = risk.ink)
        }
    }
}

@Composable
fun CallerRow(caller: Caller, detail: String, trailing: String = "", alert: Boolean = false, count: Int = 1, quick: Boolean = false, onClick: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    val press = if (quick && caller.number != null) Modifier.combinedClickable(onLongClickLabel = "Show actions", onLongClick = { open = true }, onClick = onClick) else Modifier.clickable(onClick = onClick)
    Row(Modifier.fillMaxWidth().then(press).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Avatar(caller.title, caller.risk)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(caller.title + if (count > 1) " ($count)" else "", style = MaterialTheme.typography.bodyLarge.digits, fontWeight = FontWeight.Medium,
                color = if (caller.risk == Risk.SPAM) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = if (alert) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailing.isNotEmpty()) Text(trailing, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodySmall.digits, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    // After the row, so the menu opens below it and the number stays readable.
    if (open) QuickActions(caller) { open = false }
}

/** Holding a call offers what people most often do with it, without opening its page. */
@Composable
private fun QuickActions(caller: Caller, close: () -> Unit) {
    val context = LocalContext.current; val key = caller.key
    // Anchored to the row through a box of no height, so the list doesn't move.
    Box(Modifier.padding(start = 72.dp)) {
        DropdownMenu(true, close) {
            fun act(what: () -> Unit): () -> Unit = { close(); what() }
            DropdownMenuItem({ Text("Call") }, act { context.call(key) })
            DropdownMenuItem({ Text("Message") }, act { context.message(key) })
            DropdownMenuItem({ Text("Copy number") }, act { context.copy(key) })
            if (caller.person?.mark == Mark.BLOCKED) DropdownMenuItem({ Text("Unblock") }, act { context.latch.directory.mark(key, Mark.NONE) })
            else DropdownMenuItem({ Text("Block this number", color = MaterialTheme.colorScheme.error) }, act { context.latch.directory.mark(key, Mark.BLOCKED); context.toast("Blocked ${caller.pretty}") })
        }
    }
}

@Composable
fun SectionTitle(text: String) = Text(text, Modifier.padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 6.dp).semantics { heading() },
    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)

@Composable
fun ToggleRow(title: String, about: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, null, enabled = enabled)
    }
}

@Composable
fun LinkRow(title: String, about: String = "", danger: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            if (about.isNotEmpty()) Text(about, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!danger) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Appears only when loading takes a moment. Stands still on purpose: an animation would slow down the loading on a weak phone. */
@Composable
fun Loading(text: String) {
    val late by produceState(false) { kotlinx.coroutines.delay(400); value = true }
    if (late) Text(text, Modifier.padding(horizontal = 16.dp, vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun Empty(title: String, about: String, button: String? = null, onClick: () -> Unit = {}) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp), horizontalAlignment = Alignment.Start) {
        Text(title, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(about, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (button != null) { Spacer(Modifier.height(20.dp)); Button(onClick) { Text(button) } }
    }
}

/** The main switch, drawn as a door bolt: slid into the keeper when protection is on. */
@Composable
fun BoltSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val slide by animateFloatAsState(if (on) 1f else 0f, label = "bolt")
    val plate = MaterialTheme.colorScheme.run { if (background.luminance() < 0.5f) primaryContainer else primary }
    val door = MaterialTheme.colorScheme.surfaceContainerHighest
    val screw = MaterialTheme.colorScheme.background.copy(alpha = 0.55f)
    val brass = Color(0xFFD0982F); val brassDark = Color(0xFF9A6C15)
    androidx.compose.foundation.Canvas(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(116.dp).clip(RoundedCornerShape(24.dp)).background(door)
            .toggleable(on, role = Role.Switch, onValueChange = onChange).semantics { contentDescription = "Call blocking" }
    ) {
        val h = size.height; val w = size.width; val u = h / 116f
        val r = CornerRadius(10 * u)
        val plateLeft = 22 * u; val plateW = w * 0.62f
        val keeperW = 52 * u; val keeperLeft = w - keeperW - 22 * u
        val top = 20 * u; val ph = h - 40 * u
        drawRoundRect(plate, Offset(plateLeft, top), Size(plateW, ph), r)
        drawRoundRect(plate, Offset(keeperLeft, top), Size(keeperW, ph), r)
        for (x in listOf(plateLeft + 12 * u, plateLeft + plateW - 12 * u)) for (y in listOf(top + 11 * u, top + ph - 11 * u)) drawCircle(screw, 3 * u, Offset(x, y))
        // Slot the bolt runs in, and the hole it drops into
        drawRoundRect(Color.Black.copy(alpha = 0.28f), Offset(keeperLeft, h / 2 - 15 * u), Size(keeperW - 14 * u, 30 * u), CornerRadius(4 * u))
        val barLen = plateW - 34 * u
        val travel = (keeperLeft + keeperW - 20 * u) - (plateLeft + 17 * u + barLen)
        val x = plateLeft + 17 * u + travel * slide
        drawRoundRect(brassDark, Offset(x, h / 2 - 11 * u), Size(barLen, 24 * u), CornerRadius(5 * u))
        drawRoundRect(brass, Offset(x, h / 2 - 12 * u), Size(barLen, 21 * u), CornerRadius(5 * u))
        val knob = x + barLen * 0.36f
        drawRoundRect(brassDark, Offset(knob - 9 * u, h / 2 - 9 * u), Size(18 * u, 42 * u), CornerRadius(9 * u))
        drawRoundRect(brass, Offset(knob - 9 * u, h / 2 - 11 * u), Size(18 * u, 40 * u), CornerRadius(9 * u))
    }
}

val KeypadIcon: ImageVector by lazy {
    ImageVector.Builder("keypad", 24.dp, 24.dp, 24f, 24f).apply {
        for (y in listOf(5f, 12f, 19f)) for (x in listOf(5f, 12f, 19f)) path(fill = SolidColor(Color.Black)) {
            moveTo(x - 2f, y); arcToRelative(2f, 2f, 0f, true, true, 4f, 0f); arcToRelative(2f, 2f, 0f, true, true, -4f, 0f); close()
        }
    }.build()
}

fun Context.shortTime(t: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val day = java.time.Instant.ofEpochMilli(t).atZone(zone).toLocalDate(); val today = java.time.LocalDate.now(zone)
    val flags = when {
        day == today -> return DateFormat.getTimeFormat(this).format(t)
        day > today.minusDays(6) -> DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_WEEKDAY
        day.year == today.year -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR
        else -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    }
    return DateUtils.formatDateTime(this, t, flags)
}
fun Context.clock(t: Long): String = DateFormat.getTimeFormat(this).format(t)
/** "Today", "Yesterday", "Tuesday, 3 June": a heading for a day's calls. */
fun Context.dayName(day: java.time.LocalDate): String {
    val today = java.time.LocalDate.now(java.time.ZoneId.systemDefault())
    if (day == today) return "Today"
    if (day == today.minusDays(1)) return "Yesterday"
    val noon = day.atTime(12, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    return DateUtils.formatDateTime(this, noon, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or if (day.year == today.year) DateUtils.FORMAT_NO_YEAR else DateUtils.FORMAT_SHOW_YEAR)
}
fun Context.fullTime(t: Long): String = DateUtils.formatDateTime(this, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
fun duration(s: Long) = when { s >= 3600 -> "${s / 3600} h ${s % 3600 / 60} min"; s >= 60 -> "${s / 60} min ${s % 60} s"; else -> "$s s" }
fun plural(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "%,d %s".format(n, many)
