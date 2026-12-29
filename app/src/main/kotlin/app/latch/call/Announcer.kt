package app.latch.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.speech.tts.TextToSpeech
import app.latch.data.Caller
import app.latch.engine.Risk

/** Speaks the caller's name with the phone's own voice. Stays quiet when the phone is on silent or vibrate. */
object Announcer {
    private var tts: TextToSpeech? = null

    fun announce(c: Context, caller: Caller) {
        if (c.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL) return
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
    }

    fun phrase(caller: Caller) = when {
        caller.name != null -> "Call from ${caller.name}"
        caller.risk == Risk.SPAM -> "Likely spam call"
        caller.number == null -> "Call from a hidden number"
        else -> "Unknown caller" + caller.place.substringBefore(" (").let { if (it.isBlank()) "" else " from $it" }
    }

    fun stop() { tts?.let { runCatching { it.stop(); it.shutdown() } }; tts = null }
}
