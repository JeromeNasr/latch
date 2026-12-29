package app.latch

import android.app.Application
import android.content.Context
import android.telephony.TelephonyManager
import app.latch.call.Notifier
import app.latch.data.*
import app.latch.engine.Decider
import app.latch.engine.Numbers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

class LatchApp : Application() {
    val prefs by lazy { Prefs(this) }
    val db by lazy { Db(this) }
    val phonebook by lazy { Phonebook(this) }

    /** Rebuilt when the user picks another home country. */
    @Volatile private var core: Core? = null
    class Core(val numbers: Numbers) { val decider = Decider(numbers) }

    fun core(): Core {
        val region = homeRegion()
        return core?.takeIf { it.numbers.home == region } ?: Core(Numbers(region)).also { core = it }
    }

    val numbers get() = core().numbers
    val directory by lazy { Directory(this) }

    /** Screens reload whenever this ticks. */
    val changes = MutableStateFlow(0)
    fun changed() = changes.update { it + 1 }

    fun homeRegion(): String {
        prefs.region.takeIf { it.length == 2 }?.let { return it }
        val tm = getSystemService(TelephonyManager::class.java)
        return listOf(tm?.simCountryIso, tm?.networkCountryIso, Locale.getDefault().country)
            .firstOrNull { it?.length == 2 }?.uppercase(Locale.ROOT) ?: "US"
    }

    override fun onCreate() {
        super.onCreate()
        Notifier.createChannels(this)
    }
}

val Context.latch get() = applicationContext as LatchApp

/** False in the calls-only build, which never asks for access to texts. */
val Context.readsTexts get() = resources.getBoolean(R.bool.reads_texts)

/** True in the build that relies on call screening alone: no call log, phone state, direct calling or drawing over other apps. */
val Context.lite get() = resources.getBoolean(R.bool.lite)
