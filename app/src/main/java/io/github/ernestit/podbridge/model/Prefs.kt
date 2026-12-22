package io.github.ernestit.podbridge.model

import android.content.Context
import android.content.SharedPreferences

/** App-side settings (things the phone does, as opposed to settings stored on the AirPods). */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("podbridge", Context.MODE_PRIVATE)

    /** Pause when an AirPod is taken out, resume when it goes back in. */
    var autoPause: Boolean
        get() = sp.getBoolean("autoPause", true)
        set(v) = sp.edit().putBoolean("autoPause", v).apply()

    /** Show the battery card when the AirPods connect or the case opens. */
    var popup: Boolean
        get() = sp.getBoolean("popup", true)
        set(v) = sp.edit().putBoolean("popup", v).apply()

    /** The last value this app set for an AirPods setting that the AirPods do not report back. */
    fun rememberedSetting(id: Int): Boolean? =
        if (sp.contains("setting_" + id)) sp.getBoolean("setting_" + id, false) else null

    fun rememberSetting(id: Int, on: Boolean) = sp.edit().putBoolean("setting_" + id, on).apply()

    /** Lower media volume while conversation awareness hears you speaking. */
    var lowerVolumeWhenSpeaking: Boolean
        get() = sp.getBoolean("lowerVolumeWhenSpeaking", true)
        set(v) = sp.edit().putBoolean("lowerVolumeWhenSpeaking", v).apply()
}
