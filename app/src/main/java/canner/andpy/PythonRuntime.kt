package canner.andpy

import android.content.Context
import android.system.Os
import android.util.Log
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream

/**
 * Bootstraps the bundled, relocatable CPython runtime.
 *
 * The APK ships:
 *  - libandpy_python.so (our launcher) + libpython + its native dependencies in jniLibs
 *  - the trimmed standard library + pip in assets/python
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
    private val nativeLibDir = context.applicationInfo.nativeLibraryDir
    val launcher = File(nativeLibDir, "libandpy_python.so")

    fun ensureInstalled() {
        workspace.mkdirs()

        val marker = File(pythonHome, MARKER)
        val coreOk =
            File(pythonHome, "lib/python3.14/os.py").exists() &&
                File(pythonHome, "lib/python3.14/site-packages/pip/__init__.py").exists()

        if (!(marker.exists() && marker.readText() == RUNTIME_VERSION && coreOk)) {
            Log.i(TAG, "installing bundled Python runtime")
            pythonHome.deleteRecursively()
            pythonHome.mkdirs()
            copyAssetDir("python", pythonHome)
            marker.writeText(RUNTIME_VERSION)
        }

        ensureShortcuts()

        val main = File(workspace, "main.py")
        if (!main.exists()) {
            main.writeText(SAMPLE)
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
                if (link.exists() || link.absoluteFile.canonicalFile.exists()) link.delete()
                Os.symlink(launcher.absolutePath, link.absolutePath)
            } catch (e: Exception) {
                Log.e(TAG, "symlink $name failed", e)
                throw IllegalStateException("无法创建 $name 命令: ${e.message}", e)
            }
        }
    }

    private fun copyAssetDir(assetPath: String, target: File) {
        val children = context.assets.list(assetPath) ?: return
        target.mkdirs()
        for (name in children) {
            val childAsset = "$assetPath/$name"
            val childTarget = File(target, name)
            val input: InputStream? = try {
                context.assets.open(childAsset)
            } catch (e: FileNotFoundException) {
                null
            }
            if (input == null) {
                copyAssetDir(childAsset, childTarget)
            } else {
                input.use { ins ->
                    childTarget.outputStream().buffered().use { out -> ins.copyTo(out) }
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

    companion object {
        private const val TAG = "AndPyRuntime"
        private const val MARKER = ".andpy_runtime"
        const val RUNTIME_VERSION = "andpy-python-3.14.11-r1"

        val SAMPLE = """
            import sys, platform
            print("Hello from AndPy!")
            print("Python", sys.version.split()[0])
            print("Platform", platform.platform())
        """.trimIndent() + "\n"
    }
}
