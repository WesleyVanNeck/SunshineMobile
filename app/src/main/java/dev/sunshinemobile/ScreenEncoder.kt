package dev.sunshinemobile

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface

/*
 * Captures the screen via MediaProjection and encodes it to H.264 with the
 * best MediaCodec that works (see modes()). Each encoded access unit goes to [onFrame].
 * reconfigure() changes the size mid-capture. It swaps the codec behind one VirtualDisplay, because
 * Android 14+ allows only one createVirtualDisplay() per MediaProjection.
 */
class ScreenEncoder(
    private val projection: MediaProjection,
    width: Int,
    height: Int,
    private val dpi: Int,
    fps: Int,
    private val bitrate: Int,
    private val limits: Limits,
    private val screenOn: () -> Boolean,
    private val onSize: (width: Int, height: Int) -> Unit,
    private val onFrame: (data: ByteArray, keyFrame: Boolean, ptsUs: Long) -> Unit
) {
    var width = width; private set
    var height = height; private set
    private var fps = fps
    private var wanted = width to height // before fit() adjusted it
    @Volatile private var codec: MediaCodec? = null
    private var display: VirtualDisplay? = null
    private var thread: Thread? = null
    private var cpu: CpuCapture? = null
    private var mode: Mode? = null
    private var clientBitrate = Int.MAX_VALUE
    @Volatile private var gotOutput = false
    private val main = Handler(Looper.getMainLooper())

    class Limits(val forceSoftware: Boolean, val softwareHeight: Int, val softwareFps: Int)

    /* One way to encode: a codec, fed by the GPU (surface) or by copying frames with the CPU. */
    private data class Mode(val name: String, val software: Boolean, val cpuCopy: Boolean) {
        override fun toString() = name + (if (software) " (software)" else "") + (if (cpuCopy) " + CPU copy" else "")
    }

    private class Prepared(
        val mode: Mode, val codec: MediaCodec, val surface: Surface, val cpu: CpuCapture?,
        val width: Int, val height: Int, val fps: Int
    )

    /* Best first: hardware, software, software with CPU copy. Leaves out what already failed. */
    private fun modes(): List<Mode> {
        val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { c ->
            c.isEncoder && !c.isAlias && c.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, true) }
        }
        val (sw, hw) = all.partition { it.isSoftwareOnly || !it.isHardwareAccelerated }
        val list = (if (limits.forceSoftware) emptyList() else hw.map { Mode(it.name, false, false) }) +
            sw.map { Mode(it.name, true, false) } + sw.map { Mode(it.name, true, true) }
        return list.filter { it !in broken }
    }

    private fun rate(m: Mode) = minOf(bitrate, clientBitrate, if (m.software) 12_000_000 else Int.MAX_VALUE)

    /* What the client's connection can take. Null = no client. Applies immediately. */
    @Synchronized
    fun limitBitrate(bps: Int?) {
        clientBitrate = bps?.coerceAtLeast(500_000) ?: Int.MAX_VALUE
        val r = rate(mode ?: return)
        try {
            codec?.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, r) })
            if (bps != null) SessionLog.add("VIDEO bitrate ${r / 1000} kbps")
        } catch (e: Exception) { Log.w(TAG, "bitrate change failed", e) }
    }

    private fun prepare(w: Int, h: Int, fps: Int): Prepared {
        var error: Exception? = null
        for (m in modes()) {
            try { return prepare(m, w, h, fps) } catch (e: Exception) {
                SessionLog.add("VIDEO $m does not work for ${w}x$h: $e")
                error = e
            }
        }
        throw error ?: IllegalStateException("no H.264 encoder on this device")
    }

    private fun prepare(m: Mode, reqW: Int, reqH: Int, reqFps: Int): Prepared {
        // Software encoding costs CPU for every pixel: stay within the limits from Settings.
        val scale = if (m.software) minOf(1.0, limits.softwareHeight.toDouble() / minOf(reqW, reqH)) else 1.0
        val fps = if (m.software) minOf(reqFps, limits.softwareFps) else reqFps
        val c = MediaCodec.createByCodecName(m.name)
        var cpu: CpuCapture? = null
        try {
            val (w, h) = fit(c, Math.round(reqW * scale).toInt(), Math.round(reqH * scale).toInt())
            val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    if (m.cpuCopy) MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
                    else MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, rate(m))
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                // No periodic keyframes (they are 5-15x a normal frame and stall the stream every second).
                // Moonlight asks for one when it loses data; requestKeyFrame() handles that, like Sunshine.
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, -1)
                setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000L)
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                setInteger(MediaFormat.KEY_LATENCY, 1)
                setInteger(MediaFormat.KEY_PRIORITY, 0) // real-time
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
                setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
                setInteger("low-latency", 1)
                if (m.software) setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
                // Software encoders use their default (Baseline), which is the cheapest.
                else setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
            }
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            if (m.cpuCopy) cpu = CpuCapture(c, w, h, fps)
            val surface = cpu?.surface ?: c.createInputSurface()
            c.start()
            return Prepared(m, c, surface, cpu, w, h, fps)
        } catch (e: Exception) {
            cpu?.stop()
            c.release()
            throw e
        }
    }

    /* Largest size with (about) the same aspect ratio that this encoder accepts. */
    private fun fit(c: MediaCodec, w: Int, h: Int): Pair<Int, Int> {
        val caps = c.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities ?: return w to h
        val aw = maxOf(2, caps.widthAlignment)
        val ah = maxOf(2, caps.heightAlignment)
        for (pct in 100 downTo 20 step 5) {
            val fw = w * pct / 100 / aw * aw
            val fh = h * pct / 100 / ah * ah
            if (caps.isSizeSupported(fw, fh)) return fw to fh
        }
        return w to h
    }

    private fun activate(p: Prepared, fps: Int) {
        width = p.width; height = p.height; this.fps = fps
        gotOutput = false
        codec = p.codec; mode = p.mode
        cpu = p.cpu?.also { it.start() }
        thread = Thread({ drainLoop(p.codec) }, "encoder-drain").also { it.start() }
        SessionLog.add("VIDEO encoding ${width}x$height@${p.fps} with ${p.mode}")
        onSize(width, height)
        main.postDelayed({ checkOutput(p) }, SILENT_MS)
    }

    /* Some encoders start fine but never deliver a frame: move on to the next mode. */
    private fun checkOutput(p: Prepared) {
        if (codec !== p.codec || gotOutput) return
        if (!screenOn()) { main.postDelayed({ checkOutput(p) }, SILENT_MS); return }
        Thread {
            synchronized(this) {
                if (codec !== p.codec || gotOutput) return@Thread
                SessionLog.add("VIDEO ${p.mode} gives no video, trying the next encoder")
                broken += p.mode
                if (modes().isNotEmpty()) reconfigure(wanted.first, wanted.second, fps, force = true)
                else { SessionLog.add("VIDEO no working encoder found"); broken.clear() }
            }
        }.start()
    }

    @Synchronized
    fun start() {
        val p = prepare(width, height, fps)

        // Android 14+ requires a callback to be registered before capturing.
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stop() }
        }, main)

        display = projection.createVirtualDisplay(
            "SunshineMobile", p.width, p.height, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            p.surface, null, null
        )
        activate(p, fps)
    }

    /* Switch to a new size / frame rate. If the new encoder cannot start, the old one keeps running. */
    @Synchronized
    fun reconfigure(w: Int, h: Int, newFps: Int, force: Boolean = false): Boolean {
        val d = display ?: return false
        if (!force && wanted == w to h && newFps == fps) return true
        val p = try { prepare(w, h, newFps) } catch (e: Exception) {
            SessionLog.add("VIDEO encoder cannot do ${w}x$h@$newFps: $e")
            return false
        }
        val old = codec
        val oldThread = thread
        val oldCpu = cpu
        d.surface = null
        d.resize(p.width, p.height, dpi)
        d.surface = p.surface
        codec = null // ends the old drain loop
        release(old, oldThread, oldCpu)
        wanted = w to h
        activate(p, newFps)
        return true
    }

    /* Ask the encoder for an IDR frame (needed when a client joins or loses packets). */
    fun requestKeyFrame() {
        val b = Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }
        try { codec?.setParameters(b) } catch (e: Exception) { Log.w(TAG, "sync frame failed", e) }
    }

    private fun drainLoop(c: MediaCodec) {
        // Video is the latency-critical path: run it above the audio capture thread.
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        val info = MediaCodec.BufferInfo()
        var config: ByteArray? = null // SPS/PPS
        try {
            while (codec === c) {
                val idx = c.dequeueOutputBuffer(info, 10_000)
                if (idx < 0) continue
                val buf = c.getOutputBuffer(idx)
                if (buf != null && info.size > 0) {
                    val bytes = ByteArray(info.size)
                    buf.position(info.offset)
                    buf.get(bytes)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) gotOutput = true
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        config = bytes
                    } else {
                        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        // Prepend SPS/PPS to keyframes so a client can start decoding anywhere.
                        val out = if (key && config != null) config + bytes else bytes
                        onFrame(out, key, info.presentationTimeUs)
                    }
                }
                c.releaseOutputBuffer(idx, false)
            }
        } catch (e: Exception) {
            if (codec === c) SessionLog.add("VIDEO encoder error: $e")
        }
    }

    private fun release(c: MediaCodec?, t: Thread?, cpu: CpuCapture?) {
        cpu?.stop()
        try { t?.join(500) } catch (_: Exception) {}
        try { c?.stop() } catch (_: Exception) {}
        try { c?.release() } catch (_: Exception) {}
    }

    @Synchronized
    fun stop() {
        val c = codec ?: return
        codec = null
        try { display?.release() } catch (_: Exception) {}
        release(c, thread, cpu)
        display = null; thread = null; cpu = null
        Log.i(TAG, "Encoder stopped")
    }

    companion object {
        private const val TAG = "ScreenEncoder"
        private const val SILENT_MS = 3000L
        // Modes that started but gave no video. Kept until the app restarts.
        private val broken: MutableSet<Mode> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    }
}
