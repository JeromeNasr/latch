package app.latch.call

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.TelephonyManager
import app.latch.engine.Mark
import app.latch.engine.SmsClassifier
import app.latch.engine.SmsKind
import app.latch.latch
import kotlin.concurrent.thread

private fun BroadcastReceiver.background(work: () -> Unit) {
    val pending = goAsync()
    thread { try { work() } catch (e: Exception) { android.util.Log.w("Latch", "Receiver failed", e) } finally { pending.finish() } }
}

/** Closes the popup once the call is answered or over, then asks about unknown callers. */
class CallStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        when (intent.getStringExtra(TelephonyManager.EXTRA_STATE)) {
            TelephonyManager.EXTRA_STATE_OFFHOOK -> { CallerPopup.hide(); Announcer.stop() }
            TelephonyManager.EXTRA_STATE_IDLE -> {
                CallerPopup.hide(); Announcer.stop()
                val app = context.latch
                val key = app.prefs.pendingAsk
                if (key.isNotEmpty()) {
                    app.prefs.pendingAsk = ""
                    background { Notifier.whoWasThat(app, app.directory.identify(key)) }
                }
            }
        }
    }
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val app = context.latch
        if (!app.prefs.smsAlerts) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull().orEmpty()
        val sender = parts.firstOrNull()?.displayOriginatingAddress ?: return
        val body = parts.joinToString("") { it.displayMessageBody.orEmpty() }
        background {
            val caller = app.directory.identify(sender)
            val v = SmsClassifier.classify(body, caller.isContact, caller.number != null, caller.person?.mark == Mark.BLOCKED)
            if (v.kind == SmsKind.SPAM && caller.person?.mark != Mark.ALLOWED) Notifier.scamText(app, caller, v.reasons)
        }
    }
}

/** Buttons on notifications, and the alarm behind a scheduled fake call. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.latch
        val key = intent.getStringExtra("key").orEmpty()
        when (intent.action) {
            BLOCK, ALLOW -> if (key.isNotEmpty()) background {
                app.directory.mark(key, if (intent.action == BLOCK) Mark.BLOCKED else Mark.ALLOWED)
                Notifier.cancel(app, key)
            }
            FAKE_CALL -> FakeCall.ring(app, intent.getStringExtra("name").orEmpty())
        }
    }
    companion object { const val BLOCK = "app.latch.BLOCK"; const val ALLOW = "app.latch.ALLOW"; const val FAKE_CALL = "app.latch.FAKE_CALL" }
}
