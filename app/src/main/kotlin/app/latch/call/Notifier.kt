package app.latch.call

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import app.latch.MainActivity
import app.latch.R
import app.latch.call.ScreeningService.Companion.headline
import app.latch.data.Caller
import app.latch.data.has
import app.latch.engine.Action
import app.latch.lite
import app.latch.readsTexts

object Notifier {
    private const val INCOMING = "incoming"; private const val STOPPED = "stopped"; private const val AFTER = "after"
    private const val TEXTS = "texts"; const val FAKE = "fake"

    fun createChannels(c: Context) = manager(c).createNotificationChannels(listOfNotNull(
        NotificationChannel(INCOMING, "Who is calling", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) },
        NotificationChannel(STOPPED, "Stopped calls", NotificationManager.IMPORTANCE_LOW),
        NotificationChannel(AFTER, "After an unknown call", NotificationManager.IMPORTANCE_LOW),
        if (c.readsTexts) NotificationChannel(TEXTS, "Scam text warnings", NotificationManager.IMPORTANCE_HIGH) else null,
        NotificationChannel(FAKE, "Fake call", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null) },
    ))

    private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)
    private fun post(c: Context, tag: String, n: Notification) {
        if (Build.VERSION.SDK_INT < 33 || c.has(POST_NOTIFICATIONS)) manager(c).notify(tag, 1, n)
    }
    fun cancel(c: Context, tag: String) = manager(c).cancel(tag, 1)

    private fun build(c: Context, channel: String, caller: Caller?, title: String, text: String) =
        Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_mono).setColor(c.getColor(R.color.petrol))
            .setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .apply { if (caller != null) setContentIntent(open(c, caller.key)) }

    private fun open(c: Context, key: String) = PendingIntent.getActivity(c, key.hashCode(),
        Intent(c, MainActivity::class.java).setAction("open:$key").putExtra("number", key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(c: Context, label: String, what: String, key: String) = Notification.Action.Builder(null, label,
        PendingIntent.getBroadcast(c, key.hashCode(), Intent(c, ActionReceiver::class.java).setAction(what).putExtra("key", key),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()

    /** Used when the popup is not allowed to draw over the call screen. */
    fun incoming(c: Context, caller: Caller) = if (c.lite && caller.name == null && caller.number != null) post(c, caller.key,
        // Lite can't tell when a call ends, so this one stays and offers what is otherwise asked afterwards.
        build(c, INCOMING, caller, caller.title, line(caller)).setCategory(Notification.CATEGORY_CALL)
            .addAction(action(c, "Spam, block it", ActionReceiver.BLOCK, caller.key)).build()) else post(c, "incoming", build(c, INCOMING, caller, caller.title, line(caller))
        .setCategory(Notification.CATEGORY_CALL).setTimeoutAfter(60_000).build())
    fun incomingDone(c: Context) = cancel(c, "incoming")

    fun stopped(c: Context, caller: Caller) {
        val did = if (caller.verdict.action == Action.SILENCE) "Silenced" else "Blocked"
        post(c, caller.key, build(c, STOPPED, caller, "$did: ${caller.title}", listOf(caller.verdict.reason, caller.place).filter { it.isNotBlank() }.joinToString(". "))
            .apply { if (caller.number != null) addAction(action(c, "Always allow", ActionReceiver.ALLOW, caller.key)) }.build())
    }

    fun whoWasThat(c: Context, caller: Caller) = post(c, caller.key,
        build(c, AFTER, caller, "Who was ${caller.pretty}?", listOf(caller.place, "Tap to save a name").filter { it.isNotBlank() }.joinToString(". "))
            .addAction(action(c, "Spam, block it", ActionReceiver.BLOCK, caller.key)).build())

    fun scamText(c: Context, caller: Caller, reasons: List<String>) = post(c, "sms:${caller.key}",
        build(c, TEXTS, caller, "Text from ${caller.title} looks like a scam", reasons.joinToString(". "))
            .apply { if (caller.number != null) addAction(action(c, "Block sender", ActionReceiver.BLOCK, caller.key)) }.build())

    fun line(caller: Caller) = listOfNotNull(caller.risk.headline, caller.verdict.reason.takeIf { it != "Not in your contacts" }, caller.place.ifBlank { null }).joinToString(". ")
}
