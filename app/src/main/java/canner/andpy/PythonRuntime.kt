package canner.andpy

import android.content.Context
import android.system.Os
import android.util.Log
import java.io.BufferedInputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Bootstraps the bundled, relocatable CPython runtime.
 *
 * The APK ships:
 *  - libandpy_python.so (our launcher) + libpython + its native dependencies in jniLibs
 *  - the trimmed standard library + pip in assets/python.zip
 *
 * On first launch assets are extracted to filesDir/python.  `python`, `python3`,
 * `pip` and `pip3` are symlinks (in filesDir/bin) to the launcher in the APK
 * native library directory, which is the only writable-ish location Android
 * allows an app to exec from on API 29+.
 */
class PythonRuntime(private val context: Context) {

    val workspace = File(context.filesDir, "workspace")
    val pythonHome = File(context.filesDir, "python")
    val binDir = File(context.filesDir, "bin")
    val configDir: File
        get() = File(context.getExternalFilesDir(null) ?: context.filesDir, "config")
    val completionConfig: File
        get() = File(configDir, "completions.json")
    private val nativeLibDir = context.applicationInfo.nativeLibraryDir
    val launcher = File(nativeLibDir, "libandpy_python.so")

    fun ensureInstalled() {
        // A second Activity/composition can start while the first extraction is
        // still running. Serialize installation so two coroutines never write
        // the same python home concurrently.
        synchronized(INSTALL_LOCK) {
            ensureInstalledLocked()
        }
    }

    private fun ensureInstalledLocked() {
        workspace.mkdirs()
        ensureConfigDir()

        val marker = File(pythonHome, MARKER)
        val coreOk =
            File(pythonHome, "lib/python3.14/os.py").exists() &&
                File(pythonHome, "lib/python3.14/site-packages/pip/__init__.py").exists() &&
                File(pythonHome, "lib/python3.14/site-packages/pip/_internal/cli/main.py").exists()

        AppLog.log(
            "runtime",
            "ensureInstalled: version=$RUNTIME_VERSION, installedMarker=" +
                (if (marker.exists()) marker.readText() else "none") + ", coreOk=$coreOk"
        )
        if (!(marker.exists() && marker.readText() == RUNTIME_VERSION && coreOk)) {
            Log.i(TAG, "installing bundled Python runtime")
            AppLog.log("runtime", "extracting assets/python.zip -> ${pythonHome.absolutePath}")
            pythonHome.deleteRecursively()
            pythonHome.mkdirs()
            extractPythonZip()
            marker.writeText(RUNTIME_VERSION)
            AppLog.log("runtime", "runtime extracted")
        }

        ensureShortcuts()
        AppLog.log("runtime", "launcher=${launcher.absolutePath}, exists=${launcher.exists()}, executable=${launcher.canExecute()}")

        val main = File(workspace, "main.py")
        if (!main.exists()) {
            main.writeText(SAMPLE)
            AppLog.log("runtime", "created sample ${main.absolutePath}")
        }
    }

    private fun ensureShortcuts() {
        if (!binDir.exists() && !binDir.mkdirs()) {
            throw IllegalStateException("无法创建 bin 目录: $binDir")
        }
        if (!launcher.exists()) {
            throw IllegalStateException("找不到内置 Python 启动器: $launcher")
        }
        for (name in listOf("python", "python3", "pip", "pip3")) {
            val link = File(binDir, name)
            try {
                // After an app update nativeLibraryDir changes (its path contains a
                // build-specific suffix), so the old symlink can be dangling and
                // File.exists() returns false. Always remove any existing entry first.
                java.nio.file.Files.deleteIfExists(link.toPath())
                Os.symlink(launcher.absolutePath, link.absolutePath)
            } catch (e: Exception) {
                Log.e(TAG, "symlink $name failed", e)
                AppLog.log("runtime", "symlink $name failed: ${e.stackTraceToString()}")
                throw IllegalStateException("无法创建 $name 命令: ${e.message}", e)
            }
        }
    }

    /** Ensure the user-editable config directory and default completion dictionary exist. */
    private fun ensureConfigDir() {
        val dir = configDir
        if (!dir.exists() && !dir.mkdirs()) {
            AppLog.log("config", "cannot create config dir: ${dir.absolutePath}")
            return
        }
        val target = completionConfig
        if (!target.exists()) {
            try {
                context.assets.open("config/completions.json").use { input ->
                    target.outputStream().use { out -> input.copyTo(out) }
                }
                AppLog.log("config", "copied default completions.json -> ${target.absolutePath}")
            } catch (e: Exception) {
                AppLog.log("config", "copy completions.json failed: ${e.stackTraceToString()}")
            }
        } else {
            AppLog.log("config", "completions.json exists: ${target.absolutePath} (${target.length()} bytes)")
        }
    }

    /** Read the completion dictionary text; falls back to the bundled asset. */
    fun readCompletionConfig(): String {
        val target = completionConfig
        return try {
            if (target.exists()) target.readText(Charsets.UTF_8)
            else context.assets.open("config/completions.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        } catch (e: Exception) {
            AppLog.log("config", "read completions.json failed: ${e.message}")
            ""
        }
    }

    private fun extractPythonZip() {
        val root = pythonHome.canonicalFile
        context.assets.open("python.zip").use { raw ->
            ZipInputStream(BufferedInputStream(raw)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val name = entry.name
                    val target = File(pythonHome, name).canonicalFile
                    if (target != root && !target.path.startsWith(root.path + File.separator)) {
                        throw IllegalStateException("python.zip 含非法路径: $name")
                    }
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        target.outputStream().buffered().use { out -> zis.copyTo(out) }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
    }

    /** Environment used for every local shell / Python / pip process. */
    fun env(): Map<String, String> {
        val path = listOf(
            binDir.absolutePath,
            File(pythonHome, "bin").absolutePath,
            "/system/bin",
            "/system/xbin",
            "/apex/com.android.runtime/bin",
            "/product/bin",
            "/vendor/bin"
        ).joinToString(":")
        return mapOf(
            "PATH" to path,
            "LD_LIBRARY_PATH" to nativeLibDir,
            "PYTHONHOME" to pythonHome.absolutePath,
            "PYTHONUNBUFFERED" to "1",
            "PYTHONIOENCODING" to "utf-8",
            "SSL_CERT_FILE" to File(pythonHome, "cacert.pem").absolutePath,
            "PIP_CONFIG_FILE" to File(pythonHome, "pip.conf").absolutePath,
            "PIP_DISABLE_PIP_VERSION_CHECK" to "1",
            "TMPDIR" to context.cacheDir.absolutePath,
            "HOME" to workspace.absolutePath,
            "TERM" to "dumb"
        )
    }

    fun listFiles(): List<String> =
        workspace.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") }
            ?.map { it.name }
            ?.sorted()
            ?: emptyList()

    fun file(name: String): File = File(workspace, name)

    fun readFile(name: String): String = file(name).readText(Charsets.UTF_8)

    fun writeFile(name: String, text: String) = file(name).writeText(text, Charsets.UTF_8)

    fun createFile(name: String): Boolean {
        val f = file(name)
        if (f.exists()) return true
        f.parentFile?.mkdirs()
        return f.createNewFile()
    }

    /** Candidate backup roots, in order of preference. */
    fun backupRoots(): List<File> {
        val roots = ArrayList<File>()
        val ext = context.getExternalFilesDir(null)
        if (ext != null) roots.add(File(ext, "backups"))
        roots.add(File(context.filesDir, "backups"))
        return roots
    }

    /**
     * Write every workspace file into a zip under the first writable backup
     * root. Returns the created file, or null if none could be written.
     */
    fun backupWorkspace(): File? {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        for (root in backupRoots()) {
            val dir = File(root, "workspace-$stamp").let { File(it, "code") }
            try {
                if (!dir.mkdirs() && !dir.isDirectory) continue
                val files = workspace.listFiles()?.filter { it.isFile } ?: emptyList()
                for (f in files) {
                    f.copyTo(File(dir, f.name), overwrite = true)
                }
                // A README so the export is self-explanatory.
                File(dir.parentFile, "README.txt").writeText(
                    "AndPy workspace backup ($stamp)\n" +
                        "Copy the .py files in code/ into the new app's workspace if needed.\n" +
                        "AndPy workspace location inside the app: filesDir/workspace\n",
                    Charsets.UTF_8
                )
                return dir.parentFile
            } catch (e: Exception) {
                AppLog.log("backup", "backupWorkspace to $root failed: ${e.message}")
            }
        }
        return null
    }

    /** Export workspace files as a single zip (for sharing). */
    fun exportWorkspaceZip(outFile: File): File? {
        return try {
            outFile.parentFile?.mkdirs()
            ZipOutputStream(outFile.outputStream().buffered()).use { zos ->
                val files = workspace.listFiles()?.filter { it.isFile } ?: emptyList()
                for (f in files) {
                    zos.putNextEntry(ZipEntry(f.name))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                }
            }
            outFile
        } catch (e: Exception) {
            AppLog.log("export", "exportWorkspaceZip failed: ${e.message}")
            null
        }
    }

    companion object {
        private const val TAG = "AndPyRuntime"
        private val INSTALL_LOCK = Any()
        private const val MARKER = ".andpy_runtime"
        const val RUNTIME_VERSION = "andpy-python-3.14.11-r2"

        val SAMPLE = """
            import sys, platform
            print("Hello from AndPy!")
            print("Python", sys.version.split()[0])
            print("Platform", platform.platform())
        """.trimIndent() + "\n"
    }
}
