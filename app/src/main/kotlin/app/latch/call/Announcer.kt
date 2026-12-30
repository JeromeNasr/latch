package app.latch.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import app.latch.data.Caller
import app.latch.engine.Risk

/** Speaks the caller's name with the phone's own voice. Stays quiet when the phone is on silent or vibrate. */
object Announcer {
    private var tts: TextToSpeech? = null

    fun announce(c: Context, caller: Caller) {
        val audio = c.getSystemService(AudioManager::class.java)
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL || inCall(audio)) return
        stop()
        val phrase = phrase(caller)
        var engine: TextToSpeech? = null
        engine = TextToSpeech(c) { status ->
            val t = engine ?: return@TextToSpeech
            if (status != TextToSpeech.SUCCESS || tts !== t) return@TextToSpeech
            t.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            repeat(2) { i ->
                t.playSilentUtterance(if (i == 0) 1200 else 2500, TextToSpeech.QUEUE_ADD, null)
                t.speak(phrase, TextToSpeech.QUEUE_ADD, null, "caller$i")
            }
        }
        tts = engine
        hush = Hush(audio).also { main.post(it) }
    }

    private fun inCall(a: AudioManager) = a.mode == AudioManager.MODE_IN_CALL || a.mode == AudioManager.MODE_IN_COMMUNICATION

    /** Stops talking the moment the call is answered or the ringing ends. The sound mode says so without any permission. */
    private class Hush(private val audio: AudioManager) : Runnable {
        private var rang = false; private var checks = 0
        override fun run() {
            val ringing = audio.mode == AudioManager.MODE_RINGTONE
            if ((rang && !ringing) || inCall(audio) || ++checks > 60) stop() else { rang = rang || ringing; main.postDelayed(this, 250) }
        }
    }
    private val main = Handler(Looper.getMainLooper())
    private var hush: Hush? = null

    fun phrase(caller: Caller) = when {
        caller.name != null -> "Call from ${caller.name}"
        caller.risk == Risk.SPAM -> "Likely spam call"
        caller.number == null -> "Call from a hidden number"
        else -> "Unknown caller" + caller.place.substringBefore(" (").let { if (it.isBlank()) "" else " from $it" }
    }

    fun stop() { hush?.let(main::removeCallbacks); hush = null; tts?.let { runCatching { it.stop(); it.shutdown() } }; tts = null }
}
