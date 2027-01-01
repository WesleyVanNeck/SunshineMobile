package dev.sunshinemobile

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle

/* Invisible: starts the host without the main screen (on boot, or after it was killed). */
class StartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val locked = getSystemService(KeyguardManager::class.java).isDeviceLocked
        if (HostService.running || locked) { finish(); return }
        Thread {
            DisplayMode.restore(applicationContext) // left over if the app was killed mid-stream
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                @Suppress("DEPRECATION")
                startActivityForResult(mpm.createScreenCaptureIntent(), 1)
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == RESULT_OK && data != null) HostService.start(this, resultCode, data)
        finish()
    }
}
