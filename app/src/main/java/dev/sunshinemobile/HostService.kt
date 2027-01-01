package dev.sunshinemobile

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class HostService : Service() {
    @Volatile private var encoder: ScreenEncoder? = null
    private var wifiLock: WifiManager.WifiLock? = null
    @Volatile private var lastIdrAt = 0L
    private var nativeW = 0
    private var nativeH = 0
    // One thread, so a late "restore" can never overtake the next client's "switch".
    private val modeThread = Executors.newSingleThreadExecutor()
    private val nsd by lazy { NsdAdvertiser(this) }
    private val http by lazy { GameStreamServer(this) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { shutdown(byUser = true); return START_NOT_STICKY }
        if (running) return START_NOT_STICKY

        startInForeground()

        val resultCode = intent?.getIntExtra(EXTRA_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33)
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        else @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)
        if (data == null) { shutdown(); return START_NOT_STICKY }

        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, data)

        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                if (!running) return
                // Newer Android versions end every capture when the screen locks: that is not the user's choice.
                val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
                SessionLog.add("HOST Android ended the screen capture (locked=$locked)")
                shutdown(byUser = !locked)
            }
        }, Handler(Looper.getMainLooper()))

        val dm = resources.displayMetrics
        // Use the real panel size (incl. system bars) and always landscape: games run in
        // landscape, and a portrait capture surface shrinks them to a thin strip.
        // Native resolution unless the long side is above 4K.
        val real = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(DISPLAY_SERVICE) as android.hardware.display.DisplayManager)
            .getDisplay(android.view.Display.DEFAULT_DISPLAY).getRealMetrics(real)
        val longSide = maxOf(real.widthPixels, real.heightPixels)
        val shortSide = minOf(real.widthPixels, real.heightPixels)
        val scale = minOf(1.0, 3840.0 / longSide)
        val w = ((longSide * scale).toInt() / 16) * 16
        val h = ((shortSide * scale).toInt() / 16) * 16

        nativeW = w; nativeH = h
        stats = Stats(w, h)
        encoder = ScreenEncoder(projection, w, h, dm.densityDpi,
            defaultFps(),
            AppSettings.int(this, AppSettings.BITRATE, 20) * 1_000_000,
            ScreenEncoder.Limits(
                AppSettings.bool(this, AppSettings.FORCE_SW, false),
                AppSettings.int(this, AppSettings.SW_HEIGHT, 720),
                AppSettings.int(this, AppSettings.SW_FPS, 60)),
            { getSystemService(android.os.PowerManager::class.java).isInteractive },
            { ew, eh -> if (stats.width != ew || stats.height != eh) stats = Stats(ew, eh) }) { bytes, key, ptsUs ->
            stats.frames++; stats.bytes += bytes.size; if (key) stats.keyFrames++
            http.video.sendFrame(bytes, key, ptsUs)
        }.also { it.start() }
        http.video.fecPercent = AppSettings.int(this, AppSettings.FEC, 20)
        http.video.onClientReady = { encoder?.requestKeyFrame() }
        http.control.onIdrRequest = {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastIdrAt >= 500) { lastIdrAt = now; encoder?.requestKeyFrame() }
        }

        try {
            val wm = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "sunshine-lowlat").apply {
                setReferenceCounted(false); acquire()
            }
        } catch (e: Exception) { Log.w(TAG, "wifi lock failed", e) }

        modeThread.execute {
            KeepAlive.hostStarted(applicationContext)
            if (SoftKeyboard.enabled(applicationContext)) SoftKeyboard.set(true)
            RootInput.start(applicationContext)
        }
        http.onSessionStart = { s ->
            // Wait for the switch, so the very first frame already has the client's resolution.
            try { modeThread.submit { matchClient(s) }.get(45, TimeUnit.SECONDS) }
            catch (e: Exception) { SessionLog.add("DISPLAY switch did not finish: $e") }
        }
        http.rtsp.onAnnounce = { args ->
            // Moonlight's setting is for everything that is sent, including error correction.
            args["x-ml-video.configuredBitrateKbps"]?.trim()?.toLongOrNull()?.takeIf { it > 0 }?.let { kbps ->
                encoder?.limitBitrate((kbps * 100_000 / (100 + http.video.fecPercent)).coerceAtMost(500_000_000).toInt())
            }
        }
        http.onSessionEnd = { http.clientGone(); modeThread.execute { restoreMode() } }
        http.control.onClientGone = { http.clientGone(); modeThread.execute { restoreMode() } }

        http.audio.projection = projection
        http.start()
        nsd.start(GameStreamServer.HTTP_PORT)
        running = true
        Log.i(TAG, "Host started")
        return START_NOT_STICKY
    }

    private fun defaultFps() = AppSettings.int(this, AppSettings.FPS, 60)

    private fun matchClient(s: LaunchSession) {
        if (!DisplayMode.enabled(this)) {
            if (DisplayMode.scaleEnabled(this)) DisplayMode.scaleOnly(this)
            resizeEncoder(nativeW, nativeH, defaultFps())
            return
        }
        if (!DisplayMode.apply(this, s.width, s.height)) {
            restoreMode() // a previous client's mode may still be active
            return
        }
        resizeEncoder(s.width, s.height, if (s.fps in 10..240) s.fps else defaultFps())
    }

    private fun restoreMode() {
        DisplayMode.restore(this)
        encoder?.limitBitrate(null)
        resizeEncoder(nativeW, nativeH, defaultFps())
    }

    private fun resizeEncoder(w: Int, h: Int, fps: Int) {
        encoder?.reconfigure(w, h, fps)
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("host", "Host", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "host")
            .setContentTitle("Sunshine Mobile")
            .setContentText("Screen host running")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
    }

    private fun shutdown(byUser: Boolean = false) {
        KeepAlive.hostStopped(applicationContext, byUser)
        encoder?.stop(); encoder = null
        try { wifiLock?.release() } catch (_: Exception) {}
        wifiLock = null
        running = false
        http.stop(); nsd.stop()
        if (!modeThread.isShutdown) {
            modeThread.execute { RootInput.stop(); DisplayMode.restore(applicationContext) }
            modeThread.shutdown() // still runs what is queued
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() { if (running) shutdown(); super.onDestroy() }

    class Stats(val width: Int, val height: Int) {
        @Volatile var frames = 0L
        @Volatile var keyFrames = 0L
        @Volatile var bytes = 0L
    }

    companion object {
        const val ACTION_STOP = "dev.sunshinemobile.STOP"
        const val EXTRA_CODE = "code"
        const val EXTRA_DATA = "data"
        private const val TAG = "HostService"
        @Volatile var running = false

        fun start(c: Context, resultCode: Int, data: Intent) {
            c.startForegroundService(Intent(c, HostService::class.java)
                .putExtra(EXTRA_CODE, resultCode).putExtra(EXTRA_DATA, data))
        }

        @Volatile var stats = Stats(0, 0)
    }
}
