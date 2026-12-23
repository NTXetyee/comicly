package app.comicly.upscale

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import app.comicly.core.BakeOutcome
import app.comicly.core.PageUpscaler
import app.comicly.core.UpscaleModel
import app.comicly.data.CoreGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * "Download upscaled": the core's own thread calls this for each page of a downloaded chapter and
 * waits for the result.
 */
internal class BakeUpscaler(private val upscaler: Upscaler) : PageUpscaler {
    override fun upscale(image: ByteArray, model: UpscaleModel, scale: UInt, skipTallerThan: UInt): BakeOutcome = try {
        runBlocking {
            upscaler.ensureProbed()
            when (val outcome = upscaler.upscale(image, model, scale.toInt(), skipTallerThan.toInt())) {
                is Upscaler.Outcome.Done -> BakeOutcome.Done(outcome.png)
                Upscaler.Outcome.Skipped -> BakeOutcome.Skipped
                Upscaler.Outcome.Unavailable -> BakeOutcome.Unavailable
                Upscaler.Outcome.Failed -> BakeOutcome.Failed("upscale failed")
            }
        }
    } catch (e: Exception) {
        // Nothing may be thrown into the core.
        BakeOutcome.Failed(e.message ?: "upscale failed")
    }
}

/**
 * Lets the core upscale downloads, and tells it about power so "Only while charging" and "Pause in
 * battery saver" hold.
 */
fun installUpscaling(app: Application, core: CoreGateway) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    scope.launch { core.call { setPageUpscaler(BakeUpscaler(Upscaler.of(app))) } }
    val manager = app.getSystemService(PowerManager::class.java)
    val battery = ContextCompat.registerReceiver(app, null, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
    val power = MutableStateFlow(
        Power(plugged = battery != null && battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0, saving = manager.isPowerSaveMode),
    )
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = power.update {
            when (intent.action) {
                // The event itself: the battery's own state can still be the old one at this point.
                Intent.ACTION_POWER_CONNECTED -> it.copy(plugged = true)
                Intent.ACTION_POWER_DISCONNECTED -> it.copy(plugged = false)
                else -> it.copy(saving = manager.isPowerSaveMode)
            }
        }
    }
    val changes = IntentFilter().apply {
        addAction(Intent.ACTION_POWER_CONNECTED)
        addAction(Intent.ACTION_POWER_DISCONNECTED)
        addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
    }
    ContextCompat.registerReceiver(app, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
    // One after the other, so the last state is the one the core ends with.
    scope.launch { power.collect { core.call { setPowerState(onBattery = !it.plugged, batterySaver = it.saving) } } }
}

private data class Power(val plugged: Boolean, val saving: Boolean)
