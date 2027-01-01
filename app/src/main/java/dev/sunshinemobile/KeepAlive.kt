package dev.sunshinemobile

import android.content.Context
import java.io.File

/*
 * Keeps the host running with root: lifts Android's background limits, and leaves a small root
 * shell loop behind that starts the host again when it disappears. Only "Stop host" ends the loop.
 *
 * Two files in filesDir are the interface to the loop:
 *   host.wanted  id of the loop that should be running; no file = the user stopped the host
 *   host.pid     process id while the host is running
 */
object KeepAlive {
    fun enabled(c: Context) = AppSettings.bool(c, AppSettings.KEEP_ALIVE, DisplayMode.defaultOn)
    fun autostart(c: Context) = AppSettings.bool(c, AppSettings.AUTOSTART, false)

    private fun wanted(c: Context) = File(c.filesDir, "host.wanted")
    private fun pid(c: Context) = File(c.filesDir, "host.pid")

    /* Allows screen capture without the prompt, which nobody could answer after a restart. */
    private fun grants(p: String) =
        "cmd appops set $p PROJECT_MEDIA allow; cmd appops set $p RUN_IN_BACKGROUND allow; " +
            "cmd appops set $p RUN_ANY_IN_BACKGROUND allow; cmd deviceidle whitelist +$p; am set-standby-bucket $p active"

    private fun startCommand(p: String) = "am start -n $p/${StartActivity::class.java.name}"

    /* Starts the host from the background. False = no root. */
    fun startHost(c: Context): Boolean {
        val p = c.packageName
        return Su.run("${grants(p)}; wm dismiss-keyguard; ${startCommand(p)} && echo started")?.contains("started") == true
    }

    /* The host is up. Runs on a background thread. */
    @Synchronized
    fun hostStarted(c: Context) {
        pid(c).writeText("${android.os.Process.myPid()}")
        if (!enabled(c)) { wanted(c).delete(); return }
        val p = c.packageName
        val id = "${System.nanoTime()}"
        wanted(c).writeText(id) // an older loop sees another id and ends
        // KernelSU runs su inside the app's cgroup, which Android kills together with the app: leave it first.
        // While the screen is off or locked Android may refuse a new capture, so wait until it is on.
        val loop = """
            for g in /sys/fs/cgroup /acct /dev/cg2_bpf; do echo ${'$'}${'$'} > ${'$'}g/cgroup.procs; done
            while sleep 5; [ "${'$'}(cat ${wanted(c)})" = $id ]; do
              pid=${'$'}(cat ${pid(c)})
              [ -n "${'$'}pid" ] && grep -q $p /proc/${'$'}pid/cmdline && continue
              dumpsys power | grep -q mWakefulness=Awake || continue
              ${startCommand(p)}
              sleep 10
            done
        """.trimIndent()
        val ok = Su.run("${grants(p)}; setsid sh -c '$loop' </dev/null >/dev/null 2>&1 & echo looping")?.contains("looping") == true
        SessionLog.add(if (ok) "ROOT host is protected from being killed" else "ROOT cannot protect the host")
    }

    /* [byUser] = stay stopped. Otherwise the loop brings the host back. */
    fun hostStopped(c: Context, byUser: Boolean) {
        pid(c).delete()
        if (byUser) wanted(c).delete()
    }

    /* After a settings change: take the permissions back when nothing needs them any more. */
    fun settingsChanged(c: Context) {
        if (enabled(c)) { if (HostService.running) hostStarted(c); return }
        wanted(c).delete()
        if (!autostart(c)) Su.run("cmd appops set ${c.packageName} PROJECT_MEDIA default; cmd deviceidle whitelist -${c.packageName}")
    }
}
