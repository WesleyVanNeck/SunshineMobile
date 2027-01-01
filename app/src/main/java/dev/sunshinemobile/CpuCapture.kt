package dev.sunshinemobile

import android.graphics.PixelFormat
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodec
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/*
 * Feeds an encoder by copying each captured frame with the CPU, for GPU drivers whose buffers the
 * encoder cannot read directly (createInputSurface() fails or stays silent, e.g. with nouveau).
 */
class CpuCapture(private val codec: MediaCodec, private val w: Int, private val h: Int, private val fps: Int) {
    private val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
    val surface: Surface get() = reader.surface
    @Volatile private var running = true
    private var thread: Thread? = null

    private val rgb = IntArray(w * h)
    private val luma = ByteArray(w)
    private var haveFrame = false

    fun start() { thread = Thread({ loop() }, "cpu-capture").also { it.start() } }

    /* Call before the codec is released. */
    fun stop() {
        running = false
        try { thread?.join(500) } catch (_: Exception) {}
        reader.close()
    }

    private fun loop() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY)
        val interval = 1_000_000_000L / fps
        var next = System.nanoTime()
        var lastSent = 0L
        try {
            while (running) {
                val wait = next - System.nanoTime()
                if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
                next = maxOf(next + interval, System.nanoTime())
                val fresh = grab()
                // A still screen delivers no frames: repeat the last one, so keyframe requests get answered.
                if (!haveFrame || (!fresh && System.nanoTime() - lastSent < 100_000_000L)) continue
                val i = codec.dequeueInputBuffer(20_000)
                if (i < 0) continue
                val img = codec.getInputImage(i) ?: throw IllegalStateException("encoder has no YUV input")
                toYuv(img)
                lastSent = System.nanoTime()
                codec.queueInputBuffer(i, 0, w * h * 3 / 2, lastSent / 1000, 0)
            }
        } catch (e: Exception) {
            if (running) SessionLog.add("VIDEO cpu capture: $e")
        }
    }

    private fun grab(): Boolean {
        val img = reader.acquireLatestImage() ?: return false
        img.use {
            val p = it.planes[0]
            val src = p.buffer.order(ByteOrder.nativeOrder())
            for (y in 0 until h) {
                src.position(y * p.rowStride)
                src.asIntBuffer().get(rgb, y * w, w)
            }
        }
        haveFrame = true
        return true
    }

    /* BT.601 limited range, the default Moonlight expects. Pixels are 0xAABBGGRR. */
    private fun toYuv(out: Image) {
        val (yp, up, vp) = out.planes
        val yb = yp.buffer; val ub: ByteBuffer = up.buffer; val vb: ByteBuffer = vp.buffer
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val c = rgb[row + x]
                luma[x] = ((66 * (c and 0xFF) + 129 * (c shr 8 and 0xFF) + 25 * (c shr 16 and 0xFF) + 4224) shr 8).toByte()
            }
            yb.position(y * yp.rowStride)
            yb.put(luma, 0, w)
            if (y and 1 != 0) continue
            var u = y / 2 * up.rowStride
            var v = y / 2 * vp.rowStride
            var x = 0
            while (x < w) {
                val c = rgb[row + x]
                val r = c and 0xFF; val g = c shr 8 and 0xFF; val b = c shr 16 and 0xFF
                ub.put(u, ((-38 * r - 74 * g + 112 * b + 32896) shr 8).toByte())
                vb.put(v, ((112 * r - 94 * g - 18 * b + 32896) shr 8).toByte())
                u += up.pixelStride; v += vp.pixelStride
                x += 2
            }
        }
    }
}
