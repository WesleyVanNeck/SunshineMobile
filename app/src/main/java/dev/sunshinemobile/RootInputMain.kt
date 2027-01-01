package dev.sunshinemobile

import android.annotation.SuppressLint
import android.os.IBinder
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent

/*
 * Runs as root in its own process (started by RootInput through app_process), where it may inject
 * real touchscreen events. One command per line on stdin, coordinates in pixels:
 *   d <id> <x> <y>   finger down      m <id> <x> <y>   finger move
 *   u <id> <x> <y>   finger up        c                cancel all fingers
 *   g <n> <buttons> <lt> <rt> <lx> <ly> <rx> <ry>      gamepad state (plugs it in if needed)
 *   r <n>            unplug gamepad   x                unplug all gamepads
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi")
object RootInputMain {
    private class Finger(val id: Long, val slot: Int, var x: Float, var y: Float)

    private val fingers = ArrayList<Finger>()
    private var downTime = 0L
    private val pads = HashMap<Int, UhidGamepad>()

    private val inject: (InputEvent) -> Unit by lazy {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "input") as IBinder
        val im = Class.forName("android.hardware.input.IInputManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
        val m = Class.forName("android.hardware.input.IInputManager")
            .getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
        val send: (InputEvent) -> Unit = { e -> m.invoke(im, e, 0) } // 0 = do not wait for the app
        send
    }

    @JvmStatic
    fun main(args: Array<String>) {
        try {
            inject // fail now if this Android version does not have the API
            println("READY")
            while (true) {
                val p = (readLine() ?: break).split(" ")
                try {
                    when (p[0]) {
                        "c" -> cancel()
                        "g" -> gamepad(IntArray(p.size - 1) { p[it + 1].toInt() })
                        "r" -> pads.remove(p[1].toInt())?.close()
                        "x" -> { pads.values.forEach { it.close() }; pads.clear() }
                        else -> handle(p[0], p[1].toLong(), p[2].toFloat(), p[3].toFloat())
                    }
                } catch (e: Exception) {
                    println("inject failed: ${e.cause ?: e}")
                }
            }
            cancel() // the app went away: do not leave a finger on the screen
        } catch (e: Throwable) {
            println("failed: $e")
        }
        System.exit(0)
    }

    private fun handle(cmd: String, id: Long, x: Float, y: Float) {
        var f = fingers.find { it.id == id }
        if (cmd == "d") {
            if (f != null) return
            val slot = (0..15).firstOrNull { s -> fingers.none { it.slot == s } } ?: return
            f = Finger(id, slot, x, y)
            fingers.add(f)
            if (fingers.size == 1) downTime = SystemClock.uptimeMillis()
            send(if (fingers.size == 1) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_POINTER_DOWN, fingers.indexOf(f))
            return
        }
        if (f == null) return
        val moved = f.x != x || f.y != y
        f.x = x; f.y = y
        if (moved) send(MotionEvent.ACTION_MOVE, 0)
        if (cmd == "u") {
            send(if (fingers.size == 1) MotionEvent.ACTION_UP else MotionEvent.ACTION_POINTER_UP, fingers.indexOf(f))
            fingers.remove(f)
        }
    }

    private fun gamepad(a: IntArray) {
        val pad = pads.getOrPut(a[0]) { UhidGamepad(a[0]).also { println("gamepad ${a[0] + 1} connected") } }
        pad.update(a[1], a[2], a[3], a[4], a[5], a[6], a[7])
    }

    private fun cancel() {
        if (fingers.isEmpty()) return
        send(MotionEvent.ACTION_CANCEL, 0)
        fingers.clear()
    }

    private fun send(action: Int, index: Int) {
        val props = Array(fingers.size) { i ->
            MotionEvent.PointerProperties().apply { id = fingers[i].slot; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }
        val coords = Array(fingers.size) { i ->
            MotionEvent.PointerCoords().apply { x = fingers[i].x; y = fingers[i].y; pressure = 1f; size = 1f }
        }
        val e = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            fingers.size, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        try { inject(e) } finally { e.recycle() }
    }
}
