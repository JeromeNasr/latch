package app.latch.call

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.*
import android.widget.LinearLayout
import android.widget.TextView
import app.latch.call.ScreeningService.Companion.headline
import app.latch.data.Caller
import app.latch.engine.Risk
import kotlin.math.abs

/** The card drawn over the ringing screen. Plain views, so it appears instantly. */
@SuppressLint("StaticFieldLeak", "ClickableViewAccessibility")
object CallerPopup {
    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null
    private var context: Context? = null
    private val timeout = Runnable { hide() }

    fun show(c: Context, caller: Caller) {
        hide()
        if (!Settings.canDrawOverlays(c)) { Notifier.incoming(c, caller); Notifier.flash(c, caller); context = c; return }
        val wm = c.getSystemService(WindowManager::class.java)
        val card = build(c, caller)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.CENTER_VERTICAL }
        // Drag up or down to uncover what is behind it, flick sideways to dismiss.
        var x = 0f; var y = 0f; var startY = 0
        card.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { x = e.rawX; y = e.rawY; startY = lp.y }
                MotionEvent.ACTION_MOVE -> { v.translationX = e.rawX - x; lp.y = startY + (e.rawY - y).toInt(); runCatching { wm.updateViewLayout(v, lp) } }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (abs(v.translationX) > v.width / 4) hide() else v.animate().translationX(0f)
            }
            true
        }
        try { wm.addView(card, lp); view = card; context = c; main.postDelayed(timeout, 60_000) }
        catch (_: Exception) { Notifier.incoming(c, caller); context = c }
    }

    fun hide() {
        main.removeCallbacks(timeout)
        val c = context ?: return
        view?.let { runCatching { c.getSystemService(WindowManager::class.java).removeView(it) } }
        Notifier.incomingDone(c)
        view = null; context = null
    }

    fun build(c: Context, caller: Caller): View {
        val d = c.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val fill = Color.parseColor(when (caller.risk) { Risk.SPAM -> "#A3221B"; Risk.SUSPICIOUS -> "#7A4A00"; else -> "#0F4C5C" })
        val soft = Color.argb(215, 255, 255, 255)
        fun text(s: String, sp: Float, color: Int = Color.WHITE, bold: Boolean = false, lines: Int = 2) = TextView(c).apply {
            text = s; textSize = sp; setTextColor(color); maxLines = lines; ellipsize = TextUtils.TruncateAt.END
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        val body = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(8), dp(18))
            background = GradientDrawable().apply { setColor(fill); cornerRadius = 20 * d }
            elevation = 8 * d
            val top = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(text(caller.risk.headline ?: caller.verdict.reason, 14f, soft), LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(text("Close", 14f, soft).apply { setPadding(dp(16), dp(8), dp(12), dp(8)); setOnClickListener { hide() } })
            addView(top)
            addView(text(caller.title, 26f, bold = true))
            if (caller.name != null) addView(text(caller.pretty, 16f, soft))
            if (caller.place.isNotBlank()) addView(text(caller.place, 15f, soft))
            if (caller.risk > Risk.UNKNOWN) addView(text(caller.verdict.reason, 15f))
            caller.person?.note?.takeIf { it.isNotBlank() }?.let { addView(text("Your note: $it", 15f), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }) }
        }
        return LinearLayout(c).apply { setPadding(dp(12), dp(12), dp(12), dp(12)); clipToPadding = false; addView(body, LinearLayout.LayoutParams(-1, -2)) }
    }
}
