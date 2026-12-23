package app.comicly.data

import android.content.Context
import androidx.core.content.edit

/** Settings about this device's hardware. Everything else is in the core, the same on every platform. */
object DevicePrefs {
    private const val PREFS = "device"
    private const val VOLUME_KEYS = "volume_keys_turn_pages"

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun volumeKeysTurnPages(context: Context): Boolean = prefs(context).getBoolean(VOLUME_KEYS, false)

    fun setVolumeKeysTurnPages(context: Context, on: Boolean) = prefs(context).edit { putBoolean(VOLUME_KEYS, on) }
}
