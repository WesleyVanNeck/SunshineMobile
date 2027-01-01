package dev.sunshinemobile

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import java.io.OutputStream

/*
 * Real multi-touch and gamepads through a root helper process (RootInputMain). While [ready] is false, input
 * goes through InputAccessibilityService instead.
 */
object RootInput {
    private const val MOUSE = -1L
    private const val PEN = -2L

    @Volatile var ready = false; private set
    private var ctx: Context? = null
    private var proc: Process? = null
    private var out: OutputStream? = null
    @Volatile private var sw = 1f
    @Volatile private var sh = 1f
    private var mx = 0f
    private var my = 0f

    fun enabled(c: Context) = AppSettings.bool(c, AppSettings.ROOT_TOUCH, DisplayMode.defaultOn)

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(id: Int) { if (id == Display.DEFAULT_DISPLAY) refreshSize() }
        override fun onDisplayAdded(id: Int) {}
        override fun onDisplayRemoved(id: Int) {}
    }

    private fun dm() = ctx?.getSystemService(DisplayManager::class.java)

    @Suppress("DEPRECATION")
    private fun refreshSize() {
        val m = DisplayMetrics()
        dm()?.getDisplay(Display.DEFAULT_DISPLAY)?.getRealMetrics(m) ?: return
        if (m.widthPixels > 0 && m.heightPixels > 0) { sw = m.widthPixels.toFloat(); sh = m.heightPixels.toFloat() }
    }

    @Synchronized
    fun start(c: Context) {
        if (proc != null || !enabled(c)) return
        ctx = c.applicationContext
        try {
            val p = Su.shell()
            proc = p
            out = p.outputStream
            send("CLASSPATH='${c.applicationInfo.sourceDir}' exec app_process /system/bin ${RootInputMain::class.java.name}")
            Thread({ watch(p) }, "root-input").start()
        } catch (e: Exception) {
            SessionLog.add("TOUCH using accessibility: ${e.message}")
            stop()
            return
        }
        refreshSize()
        mx = sw / 2; my = sh / 2
        dm()?.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
    }

    private fun watch(p: Process) {
        var logs = 0
        try {
            p.inputStream.bufferedReader().forEachLine {
                if (it == "READY") { ready = true; SessionLog.add("TOUCH root touch and gamepads ready") }
                else if (logs++ < 20) SessionLog.add("TOUCH helper: $it")
            }
        } catch (_: Exception) {}
        synchronized(this) {
            if (proc === p) { SessionLog.add("TOUCH helper ended, using accessibility"); stop() }
        }
    }

    @Synchronized
    fun stop() {
        ready = false
        dm()?.unregisterDisplayListener(displayListener)
        try { out?.close() } catch (_: Exception) {} // the helper lifts all fingers and exits
        out = null; proc = null
    }

    @Synchronized
    private fun send(line: String) {
        try { out?.run { write("$line\n".toByteArray()); flush() } } catch (_: Exception) { ready = false }
    }

    private fun finger(cmd: Char, id: Long, x: Float, y: Float) =
        send("$cmd $id ${x.coerceIn(0f, sw - 1)} ${y.coerceIn(0f, sh - 1)}")

    fun cancelAll() { if (ready) send("c") }

    /* The client is gone: release everything it was holding. */
    fun reset() { if (ready) { send("c"); send("x") } }

    /* Full state of one gamepad. [mask] has a bit for every gamepad the client still has. */
    fun gamepad(n: Int, mask: Int, buttons: Int, lt: Int, rt: Int, lx: Int, ly: Int, rx: Int, ry: Int) {
        if (n !in 0..15) return
        send(if (mask shr n and 1 == 0) "r $n" else "g $n $buttons $lt $rt $lx $ly $rx $ry")
    }

    /* Moonlight touch / pen event, x and y are 0..1. */
    fun touch(type: Int, id: Long, nx: Float, ny: Float) {
        val cmd = when (type) {
            0x01 -> 'd'
            0x02, 0x04 -> 'u'
            0x03 -> 'm'
            0x07 -> { cancelAll(); return }
            else -> return // hover
        }
        finger(cmd, id, nx * sw, ny * sh)
    }

    fun pen(type: Int, nx: Float, ny: Float) = touch(type, PEN, nx, ny)

    fun mouseAbs(x: Int, y: Int, refW: Int, refH: Int) {
        if (refW > 0 && refH > 0) mouseTo(x * sw / refW, y * sh / refH)
    }

    fun mouseRel(dx: Int, dy: Int) {
        val k = (ctx?.let { AppSettings.int(it, AppSettings.POINTER, 100) } ?: 100) / 100f
        mouseTo(mx + dx * k, my + dy * k)
    }

    private fun mouseTo(x: Float, y: Float) {
        mx = x.coerceIn(0f, sw - 1); my = y.coerceIn(0f, sh - 1)
        finger('m', MOUSE, mx, my) // ignored by the helper unless the button is down
    }

    fun mouseButton(down: Boolean) = finger(if (down) 'd' else 'u', MOUSE, mx, my)
}
