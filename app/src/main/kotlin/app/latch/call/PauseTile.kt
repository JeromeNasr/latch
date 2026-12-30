package app.latch.call

import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.latch.latch
import app.latch.ui.clock

const val PAUSE = 60 * 60_000L

/** A button in the quick settings panel: one tap lets every call ring for an hour, another brings blocking back. */
class PauseTile : TileService() {
    override fun onStartListening() = show()

    override fun onClick() {
        val flip = {
            val app = latch; val now = System.currentTimeMillis(); val policy = app.prefs.policy
            when {
                !policy.enabled -> { app.prefs.pausedUntil = 0; app.prefs.policy = policy.copy(enabled = true) }
                app.prefs.pausedUntil > now -> app.prefs.pausedUntil = 0
                else -> app.prefs.pausedUntil = now + PAUSE
            }
            app.changed(); show()
        }
        if (isLocked) unlockAndRun(flip) else flip()
    }

    private fun show() {
        val tile = qsTile ?: return
        tile.label = "Call blocking"
        tile.state = if (blockingNow(this)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        val text = status(this)
        if (Build.VERSION.SDK_INT >= 30) tile.stateDescription = text
        tile.subtitle = text
        tile.updateTile()
    }

    companion object {
        fun blockingNow(c: Context) = c.latch.prefs.policy.enabled && c.latch.prefs.pausedUntil <= System.currentTimeMillis()
        fun status(c: Context): String { val p = c.latch.prefs
            return when { !p.policy.enabled -> "Off"; blockingNow(c) -> "On"; else -> "Paused until ${c.clock(p.pausedUntil)}" }
        }
    }
}
