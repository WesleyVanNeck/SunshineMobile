package dev.sunshinemobile

import android.content.Context

/* Android hides the on-screen keyboard while a physical one is connected. This setting turns that off. */
object SoftKeyboard {
    private const val KEY = "secure show_ime_with_hard_keyboard"

    fun enabled(c: Context) = AppSettings.bool(c, AppSettings.SOFT_KEYBOARD, DisplayMode.defaultOn)

    /* Needs root. Android remembers it, also after the host stops. */
    fun set(on: Boolean) { Su.run(if (on) "settings put $KEY 1" else "settings delete $KEY") }
}
