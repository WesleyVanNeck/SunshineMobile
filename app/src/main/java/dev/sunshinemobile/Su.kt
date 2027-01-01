package dev.sunshinemobile

import java.io.IOException
import java.util.concurrent.TimeUnit

/*
 * Starts a root shell; commands go in through stdin, because su variants disagree about "-c".
 * Magisk and the su of Android x86 show a prompt. KernelSU and APatch never do: for an app that is
 * not allowed in their manager, su does not exist at all, so that is not the same as "no root".
 */
object Su {
    // Plain "su" covers every variant that is on the PATH, KernelSU (/system/bin/su) included.
    private val PATHS = listOf("su", "/system/bin/su", "/system/xbin/su", "/sbin/su", "/debug_ramdisk/su")

    const val HELP = "No root access.\n\n" +
        "KernelSU or APatch: they do not ask. Open their manager app, allow Sunshine Mobile under " +
        "Superuser, then close and reopen this app.\n\n" +
        "Magisk: allow the request, or switch Sunshine Mobile on under Superuser."

    fun shell(): Process {
        for (path in PATHS) {
            try { return ProcessBuilder(path).redirectErrorStream(true).start() } catch (_: IOException) {}
        }
        throw IOException("su not found or not allowed (KernelSU: allow this app in its manager)")
    }

    /* Runs a command as root. Null = no su, or timeout. */
    fun run(cmd: String, timeoutSec: Long = 10): String? {
        var proc: Process? = null
        return try {
            proc = shell()
            proc.outputStream.use { it.write("$cmd\nexit\n".toByteArray()) }
            if (!proc.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                SessionLog.add("ROOT su timed out"); null
            } else proc.inputStream.bufferedReader().readText()
        } catch (e: Exception) {
            SessionLog.add("ROOT ${e.message}"); null
        } finally {
            proc?.destroy()
        }
    }
}
