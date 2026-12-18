package canner.andpy

import android.os.Process
import java.io.File

object ShellUtil {

    /** Quote a word for /system/bin/sh. */
    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /**
     * Kill a process and every descendant.  Each terminal command runs through
     * `sh -c`, so killing only the shell would leave e.g. Python alive.
     */
    fun killTree(pid: Int) {
        val children = childrenOf(pid)
        for (child in children) {
            killTree(child)
        }
        try {
            Process.sendSignal(pid, 9)
        } catch (_: Exception) {
            // Already gone.
        }
    }

    private fun childrenOf(pid: Int): List<Int> {
        val result = ArrayList<Int>()
        val entries = File("/proc").listFiles() ?: return result
        for (dir in entries) {
            val child = dir.name.toIntOrNull() ?: continue
            val stat = try {
                File(dir, "stat").readText()
            } catch (_: Exception) {
                continue
            }
            val close = stat.lastIndexOf(')')
            if (close < 0) continue
            val fields = stat.substring(close + 2).split(' ')
            val ppid = fields.getOrNull(1)?.toIntOrNull() ?: continue
            if (ppid == pid) result.add(child)
        }
        return result
    }
}
