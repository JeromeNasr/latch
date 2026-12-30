package app.latch.call

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.telecom.DisconnectCause
import android.telecom.TelecomManager
import android.util.Log
import app.latch.LatchApp
import app.latch.data.CallEnd
import app.latch.data.Directory
import app.latch.engine.Action
import app.latch.latch
import kotlin.concurrent.thread

/**
 * Android opens this in the call-screening app when a call ends. It shows nothing itself: it notes how the call went and
 * leaves a "Who was that?" notification for strangers. This is how Lite knows about call ends without reading phone state.
 */
class CallEndedActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state == null && intent?.action == TelecomManager.ACTION_POST_CALL) {
            Announcer.stop()
            val app = latch; val i = intent
            thread { try { ended(app, i) } catch (e: Exception) { Log.w("Latch", "Could not note the end of a call", e) } }
        }
        finish()
    }

    companion object {
        fun ended(app: LatchApp, i: Intent, now: Long = System.currentTimeMillis()) {
            @Suppress("DEPRECATION") val number = i.getParcelableExtra<Uri>(TelecomManager.EXTRA_HANDLE)?.schemeSpecificPart
            val key = app.numbers.key(number).orEmpty()
            val end = when (i.getIntExtra(TelecomManager.EXTRA_DISCONNECT_CAUSE, DisconnectCause.UNKNOWN)) {
                DisconnectCause.MISSED -> CallEnd.MISSED
                DisconnectCause.REJECTED -> CallEnd.DECLINED
                else -> when (i.getIntExtra(TelecomManager.EXTRA_CALL_DURATION, -1)) {
                    TelecomManager.DURATION_SHORT -> CallEnd.SHORT
                    TelecomManager.DURATION_MEDIUM -> CallEnd.MEDIUM
                    TelecomManager.DURATION_LONG -> CallEnd.LONG
                    else -> CallEnd.UNKNOWN
                }
            }
            app.db.endCall(key, end, now - Directory.DAY)
            Notifier.incomingDone(app)
            if (key.isNotEmpty()) {
                if (app.prefs.pendingAsk == key) Notifier.whoWasThat(app, app.directory.identify(key), end == CallEnd.MISSED)
                else app.db.seen(1, key = key).firstOrNull()?.let { if (!it.out && it.action == Action.ALLOW) Notifier.cancel(app, key) }
            }
            app.prefs.pendingAsk = ""
            app.changed()
        }
    }
}
