package app.latch.call

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.Toast
import app.latch.MainActivity
import app.latch.R
import app.latch.call.ScreeningService.Companion.headline
import app.latch.data.Caller
import app.latch.data.has
import app.latch.engine.Action
import app.latch.engine.Risk
import app.latch.lite
import app.latch.readsTexts

object Notifier {
    private const val INCOMING = "incoming"; private const val QUIET = "incoming_quiet"; private const val STOPPED = "stopped"; private const val AFTER = "after"
    private const val TEXTS = "texts"; const val FAKE = "fake"

    fun createChannels(c: Context) = manager(c).createNotificationChannels(listOfNotNull(
        NotificationChannel(INCOMING, "Who is calling", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false) },
        NotificationChannel(QUIET, "Who is calling, while you use the phone", NotificationManager.IMPORTANCE_LOW),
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
            .apply { if (caller != null) { setLargeIcon(avatar(c, caller)); setColor(tint(caller.risk)) } }
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .apply { if (caller != null) setContentIntent(open(c, caller.key)) }

    private fun open(c: Context, key: String) = PendingIntent.getActivity(c, key.hashCode(),
        Intent(c, MainActivity::class.java).setAction("open:$key").putExtra("number", key).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(c: Context, label: String, what: String, key: String) = Notification.Action.Builder(null, label,
        PendingIntent.getBroadcast(c, key.hashCode(), Intent(c, ActionReceiver::class.java).setAction(what).putExtra("key", key),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()

    /** Used when the popup is not allowed to draw over the call screen. */
    fun incoming(c: Context, caller: Caller, slideIn: Boolean = !inUse(c)) {
        // Lite's note about a stranger stays until "Who was that?" takes its place, or for good on phones that never report the end of a call.
        val stays = c.lite && caller.name == null && caller.number != null
        val note = build(c, if (slideIn) INCOMING else QUIET, caller, caller.title, line(caller)).setCategory(Notification.CATEGORY_CALL)
        if (stays) note.addAction(action(c, "Spam, block it", ActionReceiver.BLOCK, caller.key)) else note.setTimeoutAfter(60_000)
        post(c, if (stays) caller.key else "incoming", note.build())
    }

    /** On an unlocked phone a call is itself a notification at the top, and sliding in over it would hide Answer and Decline. */
    private fun inUse(c: Context) = c.getSystemService(PowerManager::class.java).isInteractive && !c.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /** The gist at the bottom of the screen, clear of the phone app's own buttons. */
    fun flash(c: Context, caller: Caller) {
        val gist = listOfNotNull(caller.name, line(caller).ifBlank { null }, caller.person?.note?.ifBlank { null }).joinToString(". ")
        if (gist.isEmpty()) return
        val main = Handler(Looper.getMainLooper()); val audio = c.getSystemService(AudioManager::class.java)
        fun show() { runCatching { Toast.makeText(c, gist, Toast.LENGTH_LONG).show() } }
        main.postDelayed(::show, 700)
        // Once more for people who take a moment to pick up the phone, unless the ringing is over.
        main.postDelayed({ if (audio.mode == AudioManager.MODE_RINGTONE) show() }, 5_000)
    }

    fun incomingDone(c: Context) = cancel(c, "incoming")

    private fun tint(risk: Risk) = Color.parseColor(when (risk) { Risk.SPAM -> "#A3221B"; Risk.SUSPICIOUS -> "#7A4A00"; else -> "#0F4C5C" })

    /** The same shapes as in the app: round for people you know, square for strangers, stop sign for spam. */
    fun avatar(c: Context, caller: Caller): Bitmap {
        val s = 48 * c.resources.displayMetrics.density
        val b = Bitmap.createBitmap(s.toInt(), s.toInt(), Bitmap.Config.ARGB_8888); val canvas = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint(caller.risk) }
        when (caller.risk) {
            Risk.SPAM -> { val k = s * 0.293f; canvas.drawPath(Path().apply { moveTo(k, 0f); lineTo(s - k, 0f); lineTo(s, k); lineTo(s, s - k); lineTo(s - k, s); lineTo(k, s); lineTo(0f, s - k); lineTo(0f, k); close() }, p) }
            Risk.SUSPICIOUS, Risk.UNKNOWN -> canvas.drawRoundRect(0f, 0f, s, s, s * 0.27f, s * 0.27f, p)
            else -> canvas.drawCircle(s / 2, s / 2, s / 2, p)
        }
        p.color = Color.WHITE; p.textSize = s * 0.5f; p.textAlign = Paint.Align.CENTER; p.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        val sign = if (caller.risk > Risk.UNKNOWN) "!" else caller.name?.firstOrNull { it.isLetter() }?.uppercase() ?: "?"
        canvas.drawText(sign, s / 2, s / 2 - (p.ascent() + p.descent()) / 2, p)
        return b
    }

    fun stopped(c: Context, caller: Caller) {
        val did = if (caller.verdict.action == Action.SILENCE) "Silenced" else "Blocked"
        post(c, caller.key, build(c, STOPPED, caller, "$did: ${caller.title}", listOf(caller.verdict.reason, caller.place).filter { it.isNotBlank() }.joinToString(". "))
            .apply { if (caller.number != null) addAction(action(c, "Always allow", ActionReceiver.ALLOW, caller.key)) }.build())
    }

    fun whoWasThat(c: Context, caller: Caller, missed: Boolean = false) = post(c, caller.key,
        build(c, AFTER, caller, "Who was ${caller.pretty}?", listOf(if (missed) "Missed call" else "", caller.place, "Tap to save a name").filter { it.isNotBlank() }.joinToString(". "))
            .addAction(action(c, "Spam, block it", ActionReceiver.BLOCK, caller.key)).build())

    fun scamText(c: Context, caller: Caller, reasons: List<String>) = post(c, "sms:${caller.key}",
        build(c, TEXTS, caller, "Text from ${caller.title} looks like a scam", reasons.joinToString(". "))
            .apply { if (caller.number != null) addAction(action(c, "Block sender", ActionReceiver.BLOCK, caller.key)) }.build())

    fun line(caller: Caller) = listOfNotNull(caller.risk.headline, caller.verdict.reason.takeIf { it != "Not in your contacts" }, caller.place.ifBlank { null }).joinToString(". ")
}
