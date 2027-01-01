package dev.sunshinemobile

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Surface

/*
 * Switches the main display to the Moonlight client's resolution with "wm size" / "wm density"
 * (needs root), and puts the previous values back afterwards.
 * Android keeps these overrides across reboots, so the previous values are saved to disk before
 * anything is changed: restore() also works after the app was killed in the middle of a stream.
 */
object DisplayMode {
    private const val SIZE = "size"          // argument for "wm size" that restores it: WxH or reset
    private const val DENSITY = "density"    // same for "wm density"
    private const val SHORT_SIDE = "short"   // original short side and dpi, used to scale the density
    private const val DPI = "dpi"

    /* On by default only on Android x86, where root is normally available. */
    fun enabled(c: Context) = AppSettings.bool(c, AppSettings.MATCH_RES, defaultOn)
    val defaultOn: Boolean get() = Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("x86") == true

    /* Bigger text and buttons on high resolutions. */
    fun scaleEnabled(c: Context) = AppSettings.bool(c, AppSettings.SCALE_UI, defaultOn)

    /*
     * Keeps the interface at the same relative size, and with scaling on at least so big that the
     * short side is 600 dp: the smallest size where Android still uses its tablet layout.
     */
    private fun density(c: Context, short: Int): Int {
        val p = prefs(c)
        val same = (p.getInt(DPI, 160).toLong() * short / p.getInt(SHORT_SIDE, short)).toInt()
        if (!scaleEnabled(c)) return same.coerceAtLeast(72)
        val pct = AppSettings.int(c, AppSettings.UI_SIZE, 100)
        val dpi = maxOf(same, short * 160 / 600) * pct / 100
        // Below 320 dp apps no longer fit.
        return dpi.coerceAtMost(maxOf(same, short * 160 / 320)).coerceAtLeast(72)
    }

    /* Keeps the resolution, only makes text and buttons bigger. */
    @Synchronized
    fun scaleOnly(c: Context) {
        val p = prefs(c)
        if (!p.contains(SIZE) && !saveCurrent(c)) return
        val dpi = density(c, p.getInt(SHORT_SIDE, 720))
        if (Su.run("wm density $dpi && echo scaled")?.contains("scaled") == true) SessionLog.add("DISPLAY scaled to ${dpi}dpi")
        else restore(c)
    }

    private fun prefs(c: Context) = c.getSharedPreferences("display_restore", Context.MODE_PRIVATE)

    fun hasRoot(): Boolean = Su.run("id", 30)?.contains("uid=0") == true

    @Synchronized
    fun apply(c: Context, width: Int, height: Int): Boolean {
        if (width !in 200..8192 || height !in 200..8192) {
            SessionLog.add("DISPLAY ignoring client mode ${width}x$height"); return false
        }
        val p = prefs(c)
        if (!p.contains(SIZE) && !saveCurrent(c)) return false

        // "wm size" takes the size in the display's natural orientation.
        val rot = c.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)?.rotation
        val sideways = rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
        val w = if (sideways) height else width
        val h = if (sideways) width else height
        val dpi = density(c, minOf(w, h))

        val out = Su.run("wm size ${w}x$h && wm density $dpi && wm size")
        val now = out?.let { find(it, "Override size") ?: find(it, "Physical size") }
        if (now == null) {
            SessionLog.add("DISPLAY switch failed: ${out?.trim()}")
            restore(c)
            return false
        }
        SessionLog.add("DISPLAY switched to $now @ ${dpi}dpi")
        if (now != "${w}x$h") SessionLog.add("DISPLAY Android limited the size (wanted ${w}x$h)")
        return true
    }

    /* Does nothing if we have not changed the display. */
    @Synchronized
    fun restore(c: Context) {
        val p = prefs(c)
        val size = p.getString(SIZE, null) ?: return
        val density = p.getString(DENSITY, null) ?: "reset"
        val out = Su.run("wm size $size && wm density $density && echo restored")
        if (out?.contains("restored") == true) {
            p.edit().clear().commit()
            SessionLog.add("DISPLAY restored")
        } else {
            SessionLog.add("DISPLAY restore failed, will retry when the app is opened: ${out?.trim()}")
        }
    }

    private fun saveCurrent(c: Context): Boolean {
        val out = Su.run("wm size; wm density", 30)
        val size = out?.let { find(it, "Override size") ?: find(it, "Physical size") }
        val dpi = out?.let { find(it, "Override density") ?: find(it, "Physical density") }?.toIntOrNull()
        val sides = size?.split("x")?.mapNotNull { it.toIntOrNull() }
        if (out == null || dpi == null || sides?.size != 2) {
            SessionLog.add("DISPLAY cannot read the current mode (is root allowed?): ${out?.trim()}")
            return false
        }
        return prefs(c).edit()
            .putString(SIZE, find(out, "Override size") ?: "reset")
            .putString(DENSITY, find(out, "Override density") ?: "reset")
            .putInt(SHORT_SIDE, minOf(sides[0], sides[1]))
            .putInt(DPI, dpi)
            .commit()
    }

    private fun find(out: String, label: String): String? =
        Regex("$label: *(\\S+)").find(out)?.groupValues?.get(1)
}
