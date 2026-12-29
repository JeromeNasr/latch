package app.latch.call

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import app.latch.R
import app.latch.ui.FakeCallScreen

/** A pretend incoming call, for a polite way out of a conversation. Nothing is dialled. */
object FakeCall {
    fun schedule(c: Context, name: String, seconds: Int) {
        val pi = pending(c, name)
        val at = System.currentTimeMillis() + seconds * 1000L
        val am = c.getSystemService(AlarmManager::class.java)
        try { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) } catch (_: SecurityException) { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi) }
    }

    private fun pending(c: Context, name: String) = PendingIntent.getBroadcast(c, 7,
        Intent(c, ActionReceiver::class.java).setAction(ActionReceiver.FAKE_CALL).putExtra("name", name), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun ring(c: Context, name: String) {
        val screen = Intent(c, FakeCallActivity::class.java).putExtra("name", name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Settings.canDrawOverlays(c)) { c.startActivity(screen); return }
        val pi = PendingIntent.getActivity(c, 8, screen, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        c.getSystemService(NotificationManager::class.java).notify("fake", 1, Notification.Builder(c, Notifier.FAKE).setSmallIcon(R.drawable.ic_mono)
            .setContentTitle(name).setContentText("Incoming call").setCategory(Notification.CATEGORY_CALL).setContentIntent(pi).setFullScreenIntent(pi, true).setAutoCancel(true).build())
    }
}

class FakeCallActivity : ComponentActivity() {
    private var tone: Ringtone? = null
    private val vibrator by lazy { getSystemService(Vibrator::class.java) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        getSystemService(NotificationManager::class.java).cancel("fake", 1)
        startRinging()
        setContent { FakeCallScreen(intent.getStringExtra("name").orEmpty().ifBlank { "Home" }, onAnswer = ::stopRinging, onEnd = ::finish) }
    }

    private fun startRinging() {
        tone = RingtoneManager.getRingtone(this, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))?.apply {
            audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()
            isLooping = true
            runCatching { play() }
        }
        val pattern = VibrationEffect.createWaveform(longArrayOf(0, 900, 900), 0)
        if (Build.VERSION.SDK_INT >= 33) vibrator?.vibrate(pattern, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_RINGTONE))
        else @Suppress("DEPRECATION") vibrator?.vibrate(pattern, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build())
    }

    private fun stopRinging() { runCatching { tone?.stop() }; tone = null; vibrator?.cancel() }
    // Not onStop: with the screen off, Android briefly stops the activity while waking the display.
    override fun onUserLeaveHint() { super.onUserLeaveHint(); finish() }
    override fun onDestroy() { stopRinging(); super.onDestroy() }
}
