package app.latch.call

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.Connection
import android.util.Log
import app.latch.data.Caller
import app.latch.engine.Action
import app.latch.engine.Risk
import app.latch.latch
import app.latch.lite
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Android asks this service about every incoming call before the phone rings.
 * Whatever goes wrong in here, the call must ring: an error or a slow lookup always means "allow".
 */
class ScreeningService : CallScreeningService() {
    private val main = Handler(Looper.getMainLooper())

    override fun onScreenCall(details: Call.Details) {
        if (details.callDirection != Call.Details.DIRECTION_INCOMING) {
            respondToCall(details, CallResponse.Builder().build())
            return
        }
        val answered = AtomicBoolean(false)
        fun answer(response: CallResponse) { if (answered.compareAndSet(false, true)) respondToCall(details, response) }
        // Android gives up after five seconds; answer well before that.
        main.postDelayed({ answer(CallResponse.Builder().build()) }, 3_500)

        worker.execute {
            try {
                val raw = details.handle?.schemeSpecificPart?.takeIf { it.isNotBlank() }
                val failed = Build.VERSION.SDK_INT >= 30 && details.callerNumberVerificationStatus == Connection.VERIFICATION_STATUS_FAILED
                val caller = applicationContext.latch.directory.screen(raw, failed)
                // If the time limit already let the call through, it is ringing: show it as such.
                val late = answered.get()
                answer(response(caller.verdict.action))
                main.post { if (late) followUp(caller.copy(verdict = caller.verdict.copy(action = Action.ALLOW))) else followUp(caller) }
            } catch (e: Throwable) {
                Log.w("Latch", "Screening failed, letting the call ring", e)
                answer(CallResponse.Builder().build())
            }
        }
    }

    private fun followUp(caller: Caller) { try {
        val app = applicationContext.latch
        app.changed()
        val prefs = app.prefs
        if (caller.verdict.action == Action.ALLOW) {
            prefs.pendingAsk = if (!app.lite && prefs.askAfter && caller.name == null && caller.person == null && caller.number != null) caller.key else ""
            if (prefs.popup && (!caller.isContact || prefs.popupContacts)) CallerPopup.show(app, caller)
            if (prefs.announce && !app.lite) Announcer.announce(app, caller)
        } else {
            prefs.pendingAsk = ""
            if (prefs.notifyBlocked) Notifier.stopped(app, caller)
        }
    } catch (e: Exception) { Log.w("Latch", "Could not show caller", e) } }

    companion object {
        private val worker = Executors.newSingleThreadExecutor()

        fun response(action: Action): CallResponse = CallResponse.Builder().apply {
            when (action) {
                Action.BLOCK -> { setDisallowCall(true); setRejectCall(true); setSkipNotification(true) }
                Action.SILENCE -> setSilenceCall(true)
                Action.ALLOW -> {}
            }
        }.build()

        val Risk.headline get() = when (this) {
            Risk.SPAM -> "Likely spam"; Risk.SUSPICIOUS -> "Be careful"; Risk.UNKNOWN -> "Unknown caller"; else -> null
        }
    }
}
