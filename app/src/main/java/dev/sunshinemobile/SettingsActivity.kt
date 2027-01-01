package dev.sunshinemobile

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {
    private var pad = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pad = (12 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad * 2, pad * 2, pad * 2, pad * 2)
        }

        header(root, "Touch and mouse (apply instantly)")
        slider(root, "Pointer speed", AppSettings.POINTER, 25, 400, 100, "%")
        slider(root, "Scroll speed", AppSettings.SCROLL, 25, 400, 100, "%")
        slider(root, "Touch smoothness: segment length (lower = more real-time, more CPU)", AppSettings.SEGMENT, 1, 40, 10, " ms")
        slider(root, "Screen edge margin (keeps taps away from Home/Back gestures)", AppSettings.EDGE, 0, 60, 28, " dp")
        toggle(root, "Multi-touch and gamepads through root (applies on next Start host)", AppSettings.ROOT_TOUCH, DisplayMode.defaultOn) { if (it) askRoot() }
        toggle(root, "Show on-screen keyboard even if a physical keyboard is connected (root)", AppSettings.SOFT_KEYBOARD, DisplayMode.defaultOn) { on ->
            if (on) askRoot()
            Thread { SoftKeyboard.set(on) }.start()
        }
        toggle(root, "Right click = Back", AppSettings.RIGHT_BACK, false)
        toggle(root, "Middle click = Home", AppSettings.MIDDLE_HOME, false)

        header(root, "Video (apply on next Start host)")
        slider(root, "Maximum bitrate (Moonlight's own setting is used when lower)", AppSettings.BITRATE, 2, 60, 20, " Mbps")
        slider(root, "Encoder frame rate", AppSettings.FPS, 30, 144, 60, " fps")

        slider(root, "Error correction: extra data against packet loss (0 = off)", AppSettings.FEC, 0, 50, 20, "%")
        toggle(root, "Force software encoder (for broken GPU drivers; nouveau falls back by itself)", AppSettings.FORCE_SW, false)
        slider(root, "Software encoder: max height (lower = faster)", AppSettings.SW_HEIGHT, 360, 1080, 720, "p")
        slider(root, "Software encoder: max frame rate", AppSettings.SW_FPS, 15, 60, 60, " fps")

        header(root, "Display (applies on next connection, needs root)")
        toggle(root, "Match Moonlight's resolution and frame rate while streaming", AppSettings.MATCH_RES, DisplayMode.defaultOn) { if (it) askRoot() }
        toggle(root, "Bigger text and buttons on high resolutions while streaming", AppSettings.SCALE_UI, DisplayMode.defaultOn) { if (it) askRoot() }
        slider(root, "Size of text and buttons (needs the option above)", AppSettings.UI_SIZE, 50, 200, 100, "%")

        header(root, "Audio (applies on next connection)")
        toggle(root, "Stream audio", AppSettings.AUDIO_ON, true)
        slider(root, "Audio bitrate", AppSettings.AUDIO_KBPS, 32, 192, 96, " kbps")
        toggle(root, "Audio test tone (sends a 440 Hz beep, for debugging)", AppSettings.AUDIO_TEST, false)

        header(root, "Running")
        toggle(root, "Start host on boot (without root: a notification to tap)", AppSettings.AUTOSTART, false) { on ->
            if (on) askRoot()
            Thread { KeepAlive.settingsChanged(applicationContext) }.start()
        }
        toggle(root, "Keep running: restart the host if Android kills it (root). Stop it with Stop host", AppSettings.KEEP_ALIVE, DisplayMode.defaultOn) { on ->
            if (on) askRoot()
            Thread { KeepAlive.settingsChanged(applicationContext) }.start()
        }

        root.addView(Button(this).apply {
            text = "Reset to defaults"
            setOnClickListener { AppSettings.reset(this@SettingsActivity); recreate() }
        })

        setContentView(ScrollView(this).apply {
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
    }

    /* Ask for root now, not in the middle of the first connection. */
    private fun askRoot() {
        Thread {
            val ok = DisplayMode.hasRoot()
            runOnUiThread {
                if (ok) Toast.makeText(this, "Root OK", Toast.LENGTH_SHORT).show()
                else if (!isFinishing) AlertDialog.Builder(this).setMessage(Su.HELP).setPositiveButton("OK", null).show()
            }
        }.start()
    }

    private fun header(root: LinearLayout, text: String) {
        root.addView(TextView(this).apply {
            this.text = text
            textSize = 18f
            setPadding(0, pad * 2, 0, pad / 2)
        })
    }

    private fun slider(root: LinearLayout, title: String, key: String, lo: Int, hi: Int, def: Int, unit: String) {
        val cur = AppSettings.int(this, key, def).coerceIn(lo, hi)
        val label = TextView(this).apply {
            text = "$title: $cur$unit"
            textSize = 14f
            setPadding(0, pad, 0, 0)
        }
        val bar = SeekBar(this).apply {
            max = hi - lo
            progress = cur - lo
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = p + lo
                    label.text = "$title: $v$unit"
                    if (fromUser) AppSettings.setInt(this@SettingsActivity, key, v)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        root.addView(label)
        root.addView(bar)
    }

    private fun toggle(root: LinearLayout, title: String, key: String, def: Boolean, onChange: (Boolean) -> Unit = {}) {
        root.addView(Switch(this).apply {
            text = title
            isChecked = AppSettings.bool(this@SettingsActivity, key, def)
            setPadding(0, pad, 0, pad)
            setOnCheckedChangeListener { _, c -> AppSettings.setBool(this@SettingsActivity, key, c); onChange(c) }
        })
    }
}
