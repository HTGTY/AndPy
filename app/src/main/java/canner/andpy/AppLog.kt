package canner.andpy

import android.content.Context
import android.util.Log
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Lightweight on-device file logging.
 *
 * Primary location:
 *   /sdcard/Android/data/canner.andpy/files/logs/
 * Files:
 *   andpy.log    app / runtime / editor diagnostics
 *   terminal.log local + Termux terminal transcript
 *
 * Falls back to the app's internal files dir if external storage is unavailable.
 */
object AppLog {
    private val timeFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS")
    private val lock = Any()

    @Volatile private var logDir: File? = null
    @Volatile private var appFile: File? = null

    fun init(context: Context) {
        synchronized(lock) {
            if (appFile != null) return
            val base = context.getExternalFilesDir("logs") ?: File(context.filesDir, "logs")
            base.mkdirs()
            logDir = base
            appFile = File(base, "andpy.log")
        }
    }

    fun dir(): File? = logDir

    fun log(tag: String, message: String) {
        val file = appFile ?: return
        synchronized(lock) {
            try {
                rotateIfNeeded(file)
                file.appendText("${LocalDateTime.now().format(timeFormat)} [$tag] $message\n", Charsets.UTF_8)
            } catch (e: Exception) {
                Log.e("AndPyLog", "write failed", e)
            }
        }
    }

    fun terminal(text: String) {
        val base = logDir ?: return
        if (text.isEmpty()) return
        val file = File(base, "terminal.log")
        synchronized(lock) {
            try {
                rotateIfNeeded(file)
                file.appendText(text, Charsets.UTF_8)
            } catch (e: Exception) {
                Log.e("AndPyLog", "terminal write failed", e)
            }
        }
    }

    /**
     * Zip the log files into a shareable file under cacheDir/share and return it.
     * Only logs are included; no workspace source code.
     */
    fun zipLogs(context: Context): File? {
        val base = logDir ?: return null
        val outDir = File(context.cacheDir, "share")
        outDir.mkdirs()
        val out = File(outDir, "andpy-logs.zip")
        return try {
            ZipOutputStream(out.outputStream().buffered()).use { zos ->
                val files = base.listFiles()?.filter { it.isFile } ?: emptyList()
                for (f in files) {
                    zos.putNextEntry(ZipEntry(f.name))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            out
        } catch (e: Exception) {
            Log.e("AndPyLog", "zip logs failed", e)
            null
        }
    }

    private fun rotateIfNeeded(file: File) {
        if (file.exists() && file.length() > MAX_BYTES) {
            val backup = File(file.parentFile, file.name + ".1")
            backup.delete()
            file.renameTo(backup)
        }
    }

    private const val MAX_BYTES = 2L * 1024 * 1024
}
