package canner.andpy

import android.annotation.SuppressLint
import android.content.Context
import android.content.ClipData
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.View
import android.view.ViewTreeObserver
import android.util.Base64
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONTokener
import androidx.core.content.FileProvider
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader

private val EditorBg = Color(0xFF0E1116)
private val TerminalBg = Color(0xFF080B10)

private enum class AppScreen { EDITOR, TERMINAL }
private enum class SettingsPage { ROOT, DISPLAY, DISPLAY_EDITOR, COMPLETION }
private enum class FileTreeMode { WORKSPACE, EXTERNAL }

private const val TREE_ROOT_KEY = "__root__"

private data class FileTreeNode(
    val id: String,
    val name: String,
    val isDir: Boolean
)

private data class VisibleFileNode(val depth: Int, val node: FileTreeNode)

private data class OpenDocument(
    val uri: String?,
    val path: String,
    val name: String
) {
    val key: String get() = fileDocKey(uri, path)
}

private fun fileDocKey(uri: String?, path: String): String =
    if (uri != null) "u:$uri" else "w:$path"

private enum class TerminalMode { LOCAL, TERMUX }

private const val WELCOME_LOG =
    "AndPy 终端\n" +
        "本地模式：Android /system/bin/sh + 内置 Python 3.14 + pip\n" +
        "示例：python main.py    pip install requests    ls -la\n" +
        "程序运行时可继续输入并发送到程序输入（stdin），或点“停止”结束\n" +
        "日志目录：/sdcard/Android/data/canner.andpy/files/logs/\n" +
        "备份目录：/sdcard/Android/data/canner.andpy/files/backups/\n\n"

private class WebViewHolder {
    var webView: WebView? = null
}

/** JS bridge used by the editor page to report readiness and errors. */
class EditorHost {
    var onReady: (() -> Unit)? = null
    var onError: ((String) -> Unit)? = null
    var onInfo: ((String) -> Unit)? = null

    @JavascriptInterface
    fun ready() {
        onReady?.invoke()
    }

    @JavascriptInterface
    fun error(message: String?) {
        onError?.invoke(message ?: "unknown editor error")
    }

    @JavascriptInterface
    fun info(message: String?) {
        onInfo?.invoke(message ?: "")
    }
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AndPyApp(runtime: PythonRuntime) {
    val context = LocalContext.current
    var ready by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt) {
        ready = false
        error = null
        try {
            withContext(Dispatchers.IO) { runtime.ensureInstalled() }
            AppLog.log("boot", "runtime ready")
            ready = true
        } catch (t: Throwable) {
            // Leaving the composition (e.g. Activity recreated while booting) is
            // a normal cancellation, not a startup failure.
            if (t is CancellationException) throw t
            AppLog.log("boot", "startup failed: ${t.stackTraceToString()}")
            error = t.stackTraceToString()
        }
    }

    when {
        error != null -> BootstrapError(error!!) { attempt++ }
        !ready -> Splash()
        else -> MainScreen(runtime)
    }
}

@Composable
private fun Splash() {
    var tip by remember { mutableStateOf("首次启动需要解压标准库，请稍候") }
    LaunchedEffect(Unit) {
        delay(1500)
        tip = "正在准备内置 Python 3.14…"
        delay(2500)
        tip = "运行时较大，通常需要几秒钟"
    }
    Box(Modifier.fillMaxSize().background(EditorBg), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            CircularProgressIndicator(color = Color(0xFF7AA2F7))
            Text("正在准备 Python 运行时…", color = Color(0xFFE6EDF3), fontSize = 16.sp)
            Text(tip, color = Color(0xFF8B98A5), fontSize = 12.sp)
        }
    }
}

@Composable
private fun BootstrapError(message: String, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(EditorBg).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("AndPy 启动失败", color = Color(0xFFF7768E), fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(
            message,
            color = Color(0xFFD6DEE8),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
        )
        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("重试") }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(runtime: PythonRuntime) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val holder = remember { WebViewHolder() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val editorHost = remember { EditorHost() }

    var screen by remember { mutableStateOf(AppScreen.EDITOR) }
    val initialFile = remember { runtime.listFiles().firstOrNull() ?: "main.py" }
    var currentFile by remember { mutableStateOf(initialFile) }
    var currentUri by remember { mutableStateOf<String?>(null) }
    val openDocuments = remember { mutableStateListOf(OpenDocument(null, initialFile, initialFile)) }
    var editorLoadedKey by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var jsReady by remember { mutableStateOf(false) }
    var editorError by remember { mutableStateOf<String?>(null) }
    var editorGeneration by remember { mutableStateOf(0) }
    var menuOpen by remember { mutableStateOf(false) }
    var showDrawer by remember { mutableStateOf(false) }
    val drawerProgress = remember { Animatable(0f) }
    var newFileName by remember { mutableStateOf("") }
    val prefs = remember { context.getSharedPreferences("andpy_prefs", Context.MODE_PRIVATE) }
    var fileTreeMode by remember { mutableStateOf(FileTreeMode.WORKSPACE) }
    var pendingExternalFile by remember { mutableStateOf<Uri?>(null) }
    var externalTreeUri by remember { mutableStateOf(prefs.getString("external_tree_uri", null)) }
    var externalTreeName by remember { mutableStateOf("外部目录") }
    var treeChildren by remember { mutableStateOf<Map<String, List<FileTreeNode>>>(emptyMap()) }
    var expandedTreeDirs by remember { mutableStateOf<Set<String>>(emptySet()) }
    var treeLoading by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
                AppLog.log("tree", "persist read/write failed: ${e.message}")
                try {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (e2: Exception) {
                    AppLog.log("tree", "persist read failed: ${e2.message}")
                }
            }
            externalTreeUri = uri.toString()
            prefs.edit().putString("external_tree_uri", uri.toString()).apply()
            fileTreeMode = FileTreeMode.EXTERNAL
            AppLog.log("tree", "external tree selected: $uri")
        }
    }
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            persistUriPermission(context, uri)
            pendingExternalFile = uri
        }
    }

    LaunchedEffect(showDrawer) {
        if (showDrawer) {
            drawerProgress.animateTo(1f, tween(200))
        } else if (drawerProgress.value > 0f) {
            drawerProgress.animateTo(0f, tween(180))
        }
    }

    var settingsPage by remember { mutableStateOf<SettingsPage?>(null) }
    var showSpaces by remember { mutableStateOf(prefs.getBoolean("show_spaces", true)) }
    var wrapLines by remember { mutableStateOf(prefs.getBoolean("wrap_lines", true)) }
    var completionEnabled by remember { mutableStateOf(prefs.getBoolean("completion_enabled", true)) }
    var completionStdlib by remember { mutableStateOf(prefs.getBoolean("completion_stdlib", true)) }
    var completionThirdParty by remember { mutableStateOf(prefs.getBoolean("completion_thirdparty", true)) }
    var completionSnippets by remember { mutableStateOf(prefs.getBoolean("completion_snippets", true)) }
    var completionLocal by remember { mutableStateOf(prefs.getBoolean("completion_local", true)) }

    fun completionSettingsJson(): String {
        return "{\"enabled\":$completionEnabled,\"stdlib\":$completionStdlib," +
            "\"thirdParty\":$completionThirdParty,\"snippets\":$completionSnippets," +
            "\"local\":$completionLocal}"
    }

    fun pushCompletionSettings() {
        holder.webView?.evaluateJavascript(
            "AndPyEditor.setCompletionSettings('${completionSettingsJson()}')", null
        )
    }

    var terminalLog by remember { mutableStateOf(WELCOME_LOG) }
    var command by remember { mutableStateOf("") }
    var terminalMode by remember { mutableStateOf(TerminalMode.LOCAL) }
    var terminalCwd by remember { mutableStateOf(runtime.workspace) }
    var running by remember { mutableStateOf(false) }
    var currentProcess by remember { mutableStateOf<Process?>(null) }
    var currentPid by remember { mutableStateOf<Int?>(null) }
    var pendingTermux by remember { mutableStateOf(false) }
    var showTermuxHelp by remember { mutableStateOf(false) }

    editorHost.onReady = {
        mainHandler.post {
            jsReady = true
            AppLog.log("editor", "JS ready")
            // Only clear the loading-timeout hint. Real asset/JS errors stay visible.
            if (editorError?.startsWith("编辑器页面") == true) editorError = null
        }
        scope.launch {
            val cfg = withContext(Dispatchers.IO) { runtime.readCompletionConfig() }
            if (cfg.isNotEmpty()) {
                holder.webView?.evaluateJavascript(
                    "AndPyEditor.setConfigBase64('${encodeEditorBase64(cfg)}')", null
                )
            }
            holder.webView?.evaluateJavascript("AndPyEditor.setShowSpaces($showSpaces)", null)
            holder.webView?.evaluateJavascript("AndPyEditor.setWrapLines($wrapLines)", null)
            pushCompletionSettings()
        }
    }
    editorHost.onError = { message ->
        mainHandler.post {
            AppLog.log("editor", "error: $message")
            editorError = message
        }
    }
    editorHost.onInfo = { message ->
        mainHandler.post { AppLog.log("editor", "diag: $message") }
    }

    fun toast(msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    fun appendTerm(text: String) {
        AppLog.terminal(text)
        val merged = terminalLog + text
        terminalLog = if (merged.length > 250_000) merged.takeLast(250_000) else merged
    }

    fun readEditor(callback: (String?) -> Unit) {
        val wv = holder.webView
        if (wv == null || !loaded || !jsReady) {
            callback(null)
            return
        }
        wv.evaluateJavascript("AndPyEditor.getTextBase64()") { raw ->
            callback(decodeEditorBase64(raw))
        }
    }

    fun saveCurrent(then: (() -> Unit)? = null) {
        val file = currentFile
        val ext = currentUri
        readEditor { text ->
            if (text == null) {
                // 编辑器还没加载完成：没有未保存的内容，直接继续。
                then?.invoke()
                return@readEditor
            }
            // Avoid writing the previous file's text into a newly selected file
            // while its content is still being loaded into CodeMirror.
            if (editorLoadedKey != fileDocKey(ext, file)) {
                then?.invoke()
                return@readEditor
            }
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (ext != null) {
                            writeExternalText(context, Uri.parse(ext), text)
                        } else {
                            runtime.writeFile(file, text)
                        }
                    }
                }
                if (result.isFailure) {
                    AppLog.log("file", "save failed $file: ${result.exceptionOrNull()?.message}")
                    toast("保存失败: ${result.exceptionOrNull()?.message}")
                } else {
                    then?.invoke()
                }
            }
        }
    }

    fun stopCurrent() {
        if (pendingTermux) {
            appendTerm("\nTermux 模式不支持从 AndPy 停止命令，请在 Termux 中结束。\n")
            return
        }
        val proc = currentProcess
        if (proc == null) {
            appendTerm("\n当前没有正在运行的命令。\n")
            return
        }
        appendTerm("\n正在停止…\n")
        val pid = currentPid
        if (pid != null) {
            scope.launch(Dispatchers.IO) { ShellUtil.killTree(pid) }
        } else {
            // PID 文件尚未写入时，先尝试直接结束 shell。
            proc.destroy()
        }
    }

    fun runLocal(cmd: String) {
        val trimmed = cmd.trim()
        if (trimmed.isEmpty()) return
        if (running) {
            appendTerm("\n已有命令正在运行，请先停止或等待完成。\n")
            return
        }
        if (trimmed == "clear" || trimmed == "cls") {
            terminalLog = ""
            return
        }
        if (trimmed == "cd" || trimmed.startsWith("cd ")) {
            val raw = trimmed.removePrefix("cd").trim().trim('"', '\'')
            val target = when {
                raw.isEmpty() || raw == "~" -> runtime.workspace
                raw.startsWith("/") -> java.io.File(raw)
                else -> java.io.File(terminalCwd, raw)
            }
            val dir = runCatching { target.canonicalFile }.getOrDefault(target)
            if (dir.isDirectory) {
                terminalCwd = dir
                appendTerm("\n${dir.absolutePath}\n")
            } else {
                appendTerm("\ncd: 不是目录: ${dir.absolutePath}\n")
            }
            return
        }

        appendTerm("\n$ $cmd\n")
        AppLog.log("shell", "run cwd=${terminalCwd.absolutePath}: $cmd")
        // Android's java.lang.Process 没有公开 pid，用 shell 自己把 $$ 写进文件。
        val pidFile = java.io.File(context.cacheDir, "andpy-pid-${System.nanoTime()}")
        pidFile.delete()
        val wrapped = "echo \$\$ > " + ShellUtil.quote(pidFile.absolutePath) + "\n" + cmd
        val builder = ProcessBuilder("/system/bin/sh", "-c", wrapped)
        builder.directory(terminalCwd)
        builder.environment().putAll(runtime.env())
        val proc = try {
            builder.start()
        } catch (e: Exception) {
            appendTerm("启动失败: ${e.message}\n")
            return
        }
        currentProcess = proc
        currentPid = null
        running = true
        scope.launch {
            val pidJob = launch(Dispatchers.IO) {
                var pid: Int? = null
                var tries = 0
                while (pid == null && tries < 100) {
                    pid = runCatching { pidFile.readText().trim().toInt() }.getOrNull()
                    if (pid == null) {
                        Thread.sleep(20)
                        tries++
                    }
                }
                if (pid != null && currentProcess === proc) {
                    withContext(Dispatchers.Main.immediate) { currentPid = pid }
                }
            }
            val outJob = launch(Dispatchers.IO) { pump(proc.inputStream) { appendTerm(it) } }
            val errJob = launch(Dispatchers.IO) { pump(proc.errorStream) { appendTerm(it) } }
            val code = withContext(Dispatchers.IO) { proc.waitFor() }
            outJob.join()
            errJob.join()
            pidJob.join()
            pidFile.delete()
            if (currentProcess === proc) {
                currentProcess = null
                currentPid = null
                running = false
            }
            AppLog.log("shell", "exit $code: $cmd")
            appendTerm("\n[退出码 $code]\n")
        }
    }

    fun runTermux(cmd: String) {
        if (running) {
            appendTerm("\n已有命令正在运行，请先停止或等待完成。\n")
            return
        }
        appendTerm("\n[Termux] $ $cmd\n")
        AppLog.log("termux", "send: $cmd")
        val err = TermuxBridge.send(context, cmd)
        if (err != null) {
            AppLog.log("termux", "send failed: $err")
            appendTerm("发送失败：$err\n")
            return
        }
        pendingTermux = true
        running = true
        appendTerm("[已发送到 Termux，命令结束后回传输出…]\n")
    }

    fun sendTerminal() {
        val cmd = normalizeTerminalCommand(command.trim())
        if (cmd.isEmpty()) return
        if (running) {
            val proc = currentProcess
            if (terminalMode == TerminalMode.LOCAL && proc != null) {
                // 本地程序运行中：把这一行写到它的 stdin，Python 的 input() 等会立即收到。
                command = ""
                appendTerm("$cmd\n")
                AppLog.log("shell", "stdin: $cmd")
                scope.launch(Dispatchers.IO) {
                    try {
                        proc.outputStream.write((cmd + "\n").toByteArray(Charsets.UTF_8))
                        proc.outputStream.flush()
                    } catch (e: Exception) {
                        AppLog.log("shell", "stdin write failed: ${e.message}")
                        withContext(Dispatchers.Main.immediate) {
                            appendTerm("\n无法写入程序输入：${e.message}\n")
                        }
                    }
                }
            } else {
                appendTerm("\n程序正在运行，请先等待结束或点“停止”；Termux 模式暂不支持发送输入。\n")
            }
            return
        }
        command = ""
        if (terminalMode == TerminalMode.LOCAL) runLocal(cmd) else runTermux(cmd)
    }

    fun shareFile(file: File, mime: String) {
        try {
            val uri = FileProvider.getUriForFile(context, "canner.andpy.fileprovider", file)
            val share = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(share, "分享 AndPy 文件"))
        } catch (e: Exception) {
            AppLog.log("share", "share failed: ${e.message}")
            toast("分享失败：${e.message}")
        }
    }

    fun shareLogs() {
        scope.launch {
            val zip = withContext(Dispatchers.IO) { AppLog.zipLogs(context) }
            if (zip == null) {
                toast("暂无日志")
                return@launch
            }
            AppLog.log("share", "logs zipped: ${zip.absolutePath}")
            val size = zip.length()
            if (size <= 0L) {
                toast("日志为空")
                return@launch
            }
            shareFile(zip, "application/zip")
        }
    }

    fun backupWorkspaceNow() {
        scope.launch {
            val dir = withContext(Dispatchers.IO) { runtime.backupWorkspace() }
            if (dir == null) {
                toast("备份失败：存储不可用")
            } else {
                AppLog.log("backup", "workspace backed up to ${dir.absolutePath}")
                toast("已备份到：${dir.absolutePath}")
            }
        }
    }

    fun exportWorkspace() {
        scope.launch {
            val out = File(context.cacheDir, "share/AndPy-workspace.zip")
            val zip = withContext(Dispatchers.IO) { runtime.exportWorkspaceZip(out) }
            if (zip == null) {
                toast("导出失败")
            } else {
                shareFile(zip, "application/zip")
            }
        }
    }

    fun runInTermux() {
        saveCurrent {
            terminalMode = TerminalMode.TERMUX
            terminalCwd = runtime.workspace
            screen = AppScreen.TERMINAL
            toast("已切换到 Termux 模式，请输入命令")
        }
    }

    fun switchToDocument(doc: OpenDocument) {
        val currentKey = fileDocKey(currentUri, currentFile)
        if (doc.key == currentKey) {
            showDrawer = false
            return
        }
        if (openDocuments.none { it.key == doc.key }) {
            openDocuments.add(doc)
        }
        saveCurrent {
            editorLoadedKey = null
            currentUri = doc.uri
            currentFile = doc.path
            showDrawer = false
        }
    }

    fun openFile(name: String) {
        switchToDocument(OpenDocument(null, name, name))
    }

    fun openExternalFile(uri: Uri, name: String) {
        switchToDocument(OpenDocument(uri.toString(), name, name))
    }

    fun closeTab(doc: OpenDocument) {
        if (openDocuments.size <= 1) return
        val idx = openDocuments.indexOfFirst { it.key == doc.key }
        if (idx < 0) return
        if (doc.key != fileDocKey(currentUri, currentFile)) {
            openDocuments.removeAt(idx)
            return
        }
        saveCurrent {
            openDocuments.removeAt(idx)
            val next = openDocuments.getOrNull(idx) ?: openDocuments.getOrNull(idx - 1)
                ?: openDocuments.firstOrNull()
            if (next != null) {
                editorLoadedKey = null
                currentUri = next.uri
                currentFile = next.path
            }
        }
    }

    fun createFile() {
        val raw = newFileName.trim()
        if (raw.isEmpty()) return
        if (raw.contains('/') || raw.contains('\\') || raw.contains("..")) {
            toast("文件名不能包含路径")
            return
        }
        val name = if (raw.contains('.')) raw else "$raw.py"
        saveCurrent {
            val ok = runCatching { runtime.createFile(name) }.isSuccess
            if (ok) {
                val doc = OpenDocument(null, name, name)
                if (openDocuments.none { it.key == doc.key }) openDocuments.add(doc)
                newFileName = ""
                editorLoadedKey = null
                currentUri = null
                currentFile = name
                showDrawer = false
            } else {
                toast("创建文件失败")
            }
        }
    }

    fun runCurrentFile() {
        val file = currentFile
        val ext = currentUri
        saveCurrent {
            if (ext != null) {
                // The embedded Python process cannot read SAF content URIs directly,
                // so copy the current external file into an internal temp folder first.
                val text = runCatching { readExternalText(context, Uri.parse(ext)) }.getOrDefault("")
                val tempDir = File(runtime.workspace, ".andpy_external").apply { mkdirs() }
                val safeName = file.substringAfterLast('/').substringAfterLast('\\').ifBlank { "main.py" }
                val temp = File(tempDir, safeName)
                runCatching { temp.writeText(text, Charsets.UTF_8) }
                terminalMode = TerminalMode.LOCAL
                terminalCwd = tempDir
                screen = AppScreen.TERMINAL
                runLocal("python " + ShellUtil.quote(temp.name))
            } else {
                terminalMode = TerminalMode.LOCAL
                terminalCwd = runtime.workspace
                screen = AppScreen.TERMINAL
                runLocal("python " + ShellUtil.quote(file))
            }
        }
    }

    fun toggleTreeNode(node: FileTreeNode) {
        if (expandedTreeDirs.contains(node.id)) {
            expandedTreeDirs = expandedTreeDirs - node.id
            return
        }
        expandedTreeDirs = expandedTreeDirs + node.id
        if (treeChildren.containsKey(node.id)) return
        val mode = fileTreeMode
        val uri = externalTreeUri?.let(Uri::parse)
        scope.launch {
            val children = withContext(Dispatchers.IO) {
                when {
                    mode == FileTreeMode.WORKSPACE -> loadWorkspaceChildren(runtime, node.id)
                    uri != null -> loadExternalChildren(context, uri, node.id)
                    else -> emptyList()
                }
            }
            if (fileTreeMode == mode) {
                treeChildren = treeChildren + (node.id to children)
            }
        }
    }

    fun openTreeNode(node: FileTreeNode) {
        if (node.isDir) {
            toggleTreeNode(node)
            return
        }
        if (fileTreeMode == FileTreeMode.WORKSPACE) {
            switchToDocument(OpenDocument(null, node.id, node.name))
        } else {
            val treeUri = externalTreeUri?.let(Uri::parse) ?: return
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, node.id)
            switchToDocument(OpenDocument(uri.toString(), node.name, node.name))
        }
    }

    fun switchScreen(target: AppScreen) {
        if (target == screen) return
        val from = screen
        showDrawer = false
        // Hide the keyboard/focus of the layer we are leaving so the newly
        // visible layer starts clean.
        try { focusManager.clearFocus(force = true) } catch (_: Exception) { }
        // Switch immediately; save runs asynchronously and no longer depends on
        // the WebView staying on screen (the editor WebView is kept alive now).
        screen = target
        if (from == AppScreen.EDITOR) {
            saveCurrent()
        }
    }

    // Load the current file into CodeMirror whenever the editor page becomes ready
    // or the current file changes.
    LaunchedEffect(loaded, jsReady, currentFile, currentUri) {
        if (loaded && jsReady) {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    val ext = currentUri
                    if (ext != null) readExternalText(context, Uri.parse(ext)) else runtime.readFile(currentFile)
                }.getOrDefault("")
            }
            val targetKey = fileDocKey(currentUri, currentFile)
            holder.webView?.evaluateJavascript(
                "AndPyEditor.setTextBase64('${encodeEditorBase64(text)}')"
            ) { editorLoadedKey = targetKey }
            val cfg = withContext(Dispatchers.IO) { runtime.readCompletionConfig() }
            if (cfg.isNotEmpty()) {
                holder.webView?.evaluateJavascript(
                    "AndPyEditor.setConfigBase64('${encodeEditorBase64(cfg)}')", null
                )
            }
            holder.webView?.evaluateJavascript("AndPyEditor.setShowSpaces($showSpaces)", null)
            holder.webView?.evaluateJavascript("AndPyEditor.setWrapLines($wrapLines)", null)
            pushCompletionSettings()
        }
    }

    // Load the file tree whenever the dialog opens or the selected root changes.
    LaunchedEffect(showDrawer, fileTreeMode, externalTreeUri) {
        if (!showDrawer) return@LaunchedEffect
        val mode = fileTreeMode
        val uri = externalTreeUri?.let(Uri::parse)
        if (mode == FileTreeMode.EXTERNAL && uri == null) return@LaunchedEffect
        treeLoading = true
        treeChildren = emptyMap()
        expandedTreeDirs = emptySet()
        val loaded = withContext(Dispatchers.IO) {
            if (mode == FileTreeMode.WORKSPACE) {
                mapOf(TREE_ROOT_KEY to loadWorkspaceChildren(runtime, TREE_ROOT_KEY))
            } else if (uri != null) {
                mapOf(TREE_ROOT_KEY to loadExternalChildren(context, uri, TREE_ROOT_KEY))
            } else {
                emptyMap()
            }
        }
        if (mode == FileTreeMode.EXTERNAL && uri != null) {
            externalTreeName = withContext(Dispatchers.IO) {
                queryDocumentName(context, uri, DocumentsContract.getTreeDocumentId(uri))
            }
        }
        if (fileTreeMode == mode) {
            treeChildren = loaded
            treeLoading = false
        }
    }

    // Open a file picked outside the tree (single document SAF picker).
    LaunchedEffect(pendingExternalFile) {
        val uri = pendingExternalFile ?: return@LaunchedEffect
        val name = withContext(Dispatchers.IO) { queryOpenDocumentName(context, uri) }
        openExternalFile(uri, name)
        pendingExternalFile = null
    }

    // Periodically auto-save the active file while the editor is visible.
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            if (screen == AppScreen.EDITOR && loaded && jsReady &&
                editorLoadedKey == fileDocKey(currentUri, currentFile)
            ) {
                saveCurrent()
            }
        }
    }

    // If the WebView never finishes loading (or CodeMirror never starts), show
    // the error inside the native UI so it can be reported without logcat.
    LaunchedEffect(screen, loaded, jsReady, editorGeneration) {
        if (screen == AppScreen.EDITOR && (!loaded || !jsReady)) {
            delay(10000)
            if (!loaded) {
                AppLog.log("editor", "timeout: page not loaded after 10s")
                editorError = editorError ?: "编辑器页面在 10 秒内没有完成加载。"
            } else if (!jsReady) {
                AppLog.log("editor", "timeout: page loaded but JS not ready after 10s")
                editorError = editorError ?: "编辑器页面已加载，但 CodeMirror 脚本没有初始化。"
            }
        }
    }

    // Results from Termux have no streaming channel; they arrive when the command ends.
    LaunchedEffect(Unit) {
        TermuxBridge.results.collect { r ->
            if (!pendingTermux) return@collect
            pendingTermux = false
            running = false
            val sb = StringBuilder()
            if (r.stdout.isNotEmpty()) sb.append(r.stdout)
            if (r.stderr.isNotEmpty()) sb.append(r.stderr)
            if (r.errorCode != -1) {
                sb.append("\n[Termux 错误 ${r.errorCode}] ${r.errorMessage}\n")
            } else if (r.errorMessage.isNotEmpty()) {
                sb.append("\n${r.errorMessage}\n")
            }
            sb.append("\n[退出码 ${r.exitCode}]\n")
            appendTerm(sb.toString())
        }
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (screen == AppScreen.EDITOR) {
                        IconButton(onClick = { showDrawer = true }) {
                            Icon(Icons.Default.Menu, contentDescription = "文件树")
                        }
                    }
                },
                title = {
                    if (screen == AppScreen.EDITOR) {
                        Column {
                            Text("AndPy", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(
                                currentFile + if (currentUri != null) " · 外部" else "",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Column {
                            Text("终端", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(
                                if (terminalMode == TerminalMode.LOCAL) "本地环境" else "Termux 环境",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    if (screen == AppScreen.EDITOR) {
                        TextButton(onClick = {
                            saveCurrent { toast("已保存 $currentFile") }
                        }) { Text("保存") }
                        IconButton(onClick = { runCurrentFile() }) {
                            Icon(Icons.Default.PlayArrow, contentDescription = "运行")
                        }
                        Box {
                            IconButton(onClick = { menuOpen = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "更多")
                            }
                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                DropdownMenuItem(
                                    text = { Text("分享日志") },
                                    onClick = { menuOpen = false; shareLogs() }
                                )
                                DropdownMenuItem(
                                    text = { Text("备份工作区") },
                                    onClick = { menuOpen = false; backupWorkspaceNow() }
                                )
                                DropdownMenuItem(
                                    text = { Text("导出工作区") },
                                    onClick = { menuOpen = false; exportWorkspace() }
                                )
                                DropdownMenuItem(
                                    text = { Text("在 Termux 中运行") },
                                    onClick = { menuOpen = false; runInTermux() }
                                )
                                DropdownMenuItem(
                                    text = { Text("设置") },
                                    onClick = { menuOpen = false; settingsPage = SettingsPage.ROOT }
                                )
                            }
                        }
                    } else {
                        TextButton(onClick = { terminalLog = "" }) { Text("清空") }
                        TextButton(onClick = { shareLogs() }) { Text("日志") }
                        TextButton(onClick = { showTermuxHelp = true }) { Text("说明") }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = screen == AppScreen.EDITOR,
                    onClick = { switchScreen(AppScreen.EDITOR) },
                    icon = { Icon(Icons.Default.Edit, contentDescription = "编辑器") },
                    label = { Text("编辑器") }
                )
                NavigationBarItem(
                    selected = screen == AppScreen.TERMINAL,
                    onClick = { switchScreen(AppScreen.TERMINAL) },
                    icon = { Text(">_", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold) },
                    label = { Text("终端") }
                )
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).background(EditorBg)) {
            // Keep both layers composed. Switching tabs only changes z-order and
            // alpha; the WebView is never detached/recreated, so CodeMirror state
            // and terminal output/scroll position survive fast tab switching.
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(if (screen == AppScreen.EDITOR) 2f else 0f)
                    .graphicsLayer { alpha = if (screen == AppScreen.EDITOR) 1f else 0f }
            ) {
                    val assetLoader = remember {
                        WebViewAssetLoader.Builder()
                            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(context))
                            .build()
                    }
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .background(Color(0xFF11161D))
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            openDocuments.forEach { doc ->
                                val active = doc.key == fileDocKey(currentUri, currentFile)
                                Row(
                                    Modifier
                                        .height(36.dp)
                                        .clickable { switchToDocument(doc) }
                                        .background(if (active) Color(0xFF182233) else Color.Transparent)
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        doc.name,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (active) Color(0xFFE6EDF3) else Color(0xFF8B98A5),
                                        maxLines = 1
                                    )
                                    if (openDocuments.size > 1) {
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            "×",
                                            fontSize = 14.sp,
                                            color = Color(0xFF8B98A5),
                                            modifier = Modifier
                                                .clickable { closeTab(doc) }
                                                .padding(horizontal = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                        key(editorGeneration) {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { ctx ->
                                    AppLog.log("editor", "creating WebView")
                                    val wv = AndPyWebView(ctx).apply {
                                        settings.javaScriptEnabled = true
                                        settings.domStorageEnabled = true
                                        settings.allowFileAccess = true
                                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                                        settings.builtInZoomControls = false
                                        settings.displayZoomControls = false
                                        setBackgroundColor(android.graphics.Color.parseColor("#0E1116"))
                                        visibility = if (screen == AppScreen.EDITOR) View.VISIBLE else View.INVISIBLE
                                        addJavascriptInterface(editorHost, "AndPyHost")
                                        webChromeClient = object : WebChromeClient() {
                                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                                if (consoleMessage != null &&
                                                    consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR
                                                ) {
                                                    editorHost.onError?.invoke(
                                                        "JS console: ${consoleMessage.message()} " +
                                                            "(${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})"
                                                    )
                                                }
                                                return true
                                            }
                                        }
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldInterceptRequest(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): WebResourceResponse? {
                                                return request?.let { assetLoader.shouldInterceptRequest(it.url) }
                                            }

                                            override fun onPageFinished(view: WebView?, url: String?) {
                                                super.onPageFinished(view, url)
                                                AppLog.log("editor", "onPageFinished: $url")
                                                loaded = true
                                            }

                                            override fun onReceivedError(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                                error: WebResourceError?
                                            ) {
                                                if (request?.isForMainFrame == true) {
                                                    AppLog.log(
                                                        "editor",
                                                        "onReceivedError: ${error?.description ?: ""} (code ${error?.errorCode})"
                                                    )
                                                    editorHost.onError?.invoke(
                                                        "WebView 加载失败: ${error?.description ?: ""} " +
                                                            "(code ${error?.errorCode})"
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    holder.webView = wv
                                    // Load only after the native view has real dimensions. Loading while
                                    // it is 0x0 can make the HTML viewport height collapse to 0, leaving
                                    // a blank (black) page even though CodeMirror initialized.
                                    wv.viewTreeObserver.addOnGlobalLayoutListener(
                                        object : ViewTreeObserver.OnGlobalLayoutListener {
                                            override fun onGlobalLayout() {
                                                if (wv.width > 0 && wv.height > 0) {
                                                    wv.viewTreeObserver.removeOnGlobalLayoutListener(this)
                                                    AppLog.log("editor", "layout ${wv.width}x${wv.height}, loading editor page")
                                                    wv.loadUrl("https://appassets.androidplatform.net/assets/editor/index.html")
                                                }
                                            }
                                        }
                                    )
                                    wv
                                },
                                update = { wv ->
                                    holder.webView = wv
                                    wv.visibility = if (screen == AppScreen.EDITOR) View.VISIBLE else View.INVISIBLE
                                }
                            )
                        }

                        if (editorError != null) {
                            Column(
                                Modifier.fillMaxSize().background(EditorBg).padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(
                                    "编辑器没有正常加载",
                                    color = Color(0xFFF7768E),
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    editorError!!,
                                    color = Color(0xFFD6DEE8),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                                )
                                Text(
                                    "详细日志：/sdcard/Android/data/canner.andpy/files/logs/andpy.log",
                                    color = Color(0xFF8B98A5),
                                    fontSize = 11.sp
                                )
                                Button(onClick = {
                                    AppLog.log("editor", "retry requested")
                                    editorError = null
                                    loaded = false
                                    jsReady = false
                                    editorLoadedKey = null
                                    holder.webView = null
                                    editorGeneration++
                                }) { Text("重试") }
                            }
                        }
                    }
                    }
            }

            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(if (screen == AppScreen.TERMINAL) 2f else 1f)
                    .graphicsLayer { alpha = if (screen == AppScreen.TERMINAL) 1f else 0f }
            ) {
                Column(
                        Modifier.fillMaxSize().imePadding()
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (terminalMode == TerminalMode.LOCAL) {
                                Button(onClick = { if (!running) terminalMode = TerminalMode.LOCAL }) { Text("内置") }
                                OutlinedButton(onClick = { if (!running) terminalMode = TerminalMode.TERMUX }) { Text("Termux") }
                            } else {
                                OutlinedButton(onClick = { if (!running) terminalMode = TerminalMode.LOCAL }) { Text("内置") }
                                Button(onClick = { if (!running) terminalMode = TerminalMode.TERMUX }) { Text("Termux") }
                            }
                            if (running) {
                                Text("运行中…", color = Color(0xFFE0AF68), fontSize = 12.sp)
                            }
                        }

                        if (terminalMode == TerminalMode.TERMUX) {
                            Text(
                                "命令级桥接：需要 Termux ≥ 0.109、allow-external-apps=true 和 RUN_COMMAND 权限",
                                color = Color(0xFF8B98A5),
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 14.dp)
                            )
                        }

                        val scroll = rememberScrollState()
                        LaunchedEffect(terminalLog, scroll.maxValue) {
                            scroll.scrollTo(scroll.maxValue)
                        }
                        Box(
                            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                                .background(TerminalBg, RoundedCornerShape(10.dp))
                        ) {
                            SelectionContainer {
                                Text(
                                    terminalLog,
                                    color = Color(0xFFD6DEE8),
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(10.dp)
                                )
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val canSend = command.isNotBlank() &&
                                (!running || (terminalMode == TerminalMode.LOCAL && currentProcess != null))
                            OutlinedTextField(
                                value = command,
                                onValueChange = { command = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = {
                                    Text(
                                        if (running && terminalMode == TerminalMode.LOCAL && currentProcess != null)
                                            "输入内容并发送到程序…"
                                        else "输入命令…",
                                        fontSize = 13.sp
                                    )
                                },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 13.sp
                                ),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false),
                                keyboardActions = KeyboardActions(onSend = { sendTerminal() })
                            )
                            if (running) {
                                OutlinedButton(onClick = { stopCurrent() }) { Text("停止") }
                            }
                            Button(onClick = { sendTerminal() }, enabled = canSend) { Text("发送") }
                        }
                    }
            }

            if (showTermuxHelp) {
                AlertDialog(
                    onDismissRequest = { showTermuxHelp = false },
                    title = { Text("连接 Termux") },
                    text = {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            Text(
                                "1. 安装 Termux（建议 F-Droid 版，版本 ≥ 0.109）。\n\n" +
                                    "2. 在 Termux 中执行：\n" +
                                    "mkdir -p ~/.termux && echo 'allow-external-apps=true' >> ~/.termux/termux.properties && termux-reload-settings\n\n" +
                                    "3. 系统设置 → 应用 → AndPy → 权限 → 授予“在 Termux 环境中运行命令”。\n\n" +
                                    "4. 在 AndPy 切到 Termux 模式后输入命令。\n\n" +
                                    "注意：输出在命令结束后一次性回传；vim/top 等交互式程序请直接在 Termux 中运行。",
                                fontSize = 13.sp,
                                lineHeight = 19.sp
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val launch = context.packageManager.getLaunchIntentForPackage("com.termux")
                            if (launch != null) {
                                context.startActivity(launch)
                            } else {
                                toast("未安装 Termux")
                            }
                        }) { Text("打开 Termux") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showTermuxHelp = false }) { Text("关闭") }
                    }
                )
            }
        }
    }
        // Slide-out file tree drawer from the left. It overlays the editor (does
        // not squeeze or resize the WebView) and closes on a tap outside.
        if (showDrawer || drawerProgress.value > 0f) {
            val drawerWidth = (LocalConfiguration.current.screenWidthDp * 0.86f).dp
            val visibleNodes = remember(treeChildren, expandedTreeDirs) {
                val result = ArrayList<VisibleFileNode>()
                fun add(parentKey: String, depth: Int) {
                    val children = treeChildren[parentKey] ?: return
                    for (child in children) {
                        result.add(VisibleFileNode(depth, child))
                        if (child.isDir && expandedTreeDirs.contains(child.id)) {
                            add(child.id, depth + 1)
                        }
                    }
                }
                add(TREE_ROOT_KEY, 0)
                result
            }
            val rootAbsPath = if (fileTreeMode == FileTreeMode.WORKSPACE) {
                runtime.workspace.absolutePath
            } else {
                externalTreeUri?.let { uriDisplayPath(Uri.parse(it)) } ?: ""
            }
            val currentAbsPath = if (currentUri != null) {
                uriDisplayPath(Uri.parse(currentUri))
            } else {
                File(runtime.workspace, currentFile).absolutePath
            }
            Box(Modifier.fillMaxSize().zIndex(2.5f)) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f * drawerProgress.value))
                        .clickable { showDrawer = false }
                )
                Column(
                    Modifier
                        .fillMaxHeight()
                        .width(drawerWidth)
                        .graphicsLayer {
                            translationX = -(1f - drawerProgress.value) * size.width
                        }
                        .background(Color(0xFF11161D))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("文件", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = Color(0xFFE6EDF3))
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { showDrawer = false }) {
                            Icon(Icons.Default.Close, contentDescription = "关闭", tint = Color(0xFF8B98A5))
                        }
                    }
                    Text(
                        "根目录：$rootAbsPath",
                        color = Color(0xFF8B98A5),
                        fontSize = 10.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "当前文件：$currentAbsPath",
                        color = Color(0xFF8B98A5),
                        fontSize = 10.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        TextButton(onClick = { filePicker.launch(arrayOf("*/*")) }) {
                            Text("打开外部文件", fontSize = 12.sp)
                        }
                        TextButton(onClick = { folderPicker.launch(null) }) {
                            Text("打开外部目录", fontSize = 12.sp)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { fileTreeMode = FileTreeMode.WORKSPACE }) {
                            Text(
                                if (fileTreeMode == FileTreeMode.WORKSPACE) "● 工作区" else "工作区",
                                fontSize = 12.sp
                            )
                        }
                        if (externalTreeUri != null) {
                            TextButton(onClick = { fileTreeMode = FileTreeMode.EXTERNAL }) {
                                Text(
                                    if (fileTreeMode == FileTreeMode.EXTERNAL) "● 外部目录" else "外部目录",
                                    fontSize = 12.sp
                                )
                            }
                            if (fileTreeMode == FileTreeMode.EXTERNAL) {
                                TextButton(onClick = { folderPicker.launch(null) }) {
                                    Text("更换…", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    Text(
                        if (fileTreeMode == FileTreeMode.WORKSPACE) "工作区"
                        else "外部目录：$externalTreeName",
                        color = Color(0xFF7AA2F7),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (fileTreeMode == FileTreeMode.WORKSPACE) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = newFileName,
                                onValueChange = { newFileName = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                placeholder = { Text("新文件名", fontSize = 12.sp) },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp)
                            )
                            Spacer(Modifier.width(6.dp))
                            TextButton(onClick = { createFile() }, enabled = newFileName.isNotBlank()) {
                                Text("新建", fontSize = 12.sp)
                            }
                        }
                    } else {
                        Text(
                            "外部目录暂不支持新建文件，可直接打开编辑并保存",
                            color = Color(0xFF8B98A5),
                            fontSize = 10.sp,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    if (treeLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF7AA2F7)
                        )
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        if (!treeLoading && visibleNodes.isEmpty()) {
                            item {
                                Text(
                                    if (fileTreeMode == FileTreeMode.EXTERNAL)
                                        "无法读取该目录，请重新选择外部目录"
                                    else "工作区为空",
                                    color = Color(0xFF8B98A5),
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(vertical = 12.dp)
                                )
                            }
                        }
                        items(visibleNodes) { item ->
                            val node = item.node
                            Row(
                                Modifier.fillMaxWidth().clickable { openTreeNode(node) }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Spacer(Modifier.width((item.depth * 14).dp))
                                Text(
                                    when {
                                        !node.isDir -> "  "
                                        expandedTreeDirs.contains(node.id) -> "▾ "
                                        else -> "▸ "
                                    },
                                    color = Color(0xFF7AA2F7),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                val isCurrent = currentUri == null &&
                                    fileTreeMode == FileTreeMode.WORKSPACE &&
                                    node.id == currentFile
                                Text(
                                    (if (isCurrent) "● " else "") + node.name,
                                    color = if (isCurrent) Color(0xFF7AA2F7)
                                    else MaterialTheme.colorScheme.onSurface,
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        // Full-screen settings screen with horizontal slide transition.
        // The settings layer is the last child of the outer Box so it covers
        // the Scaffold; it slides in from the right and out to the right.
        val settingsVisible = settingsPage != null
        val slide = remember { Animatable(0f) }
        val settingsDepth = settingsPageDepth(settingsPage)
        var lastDepth by remember { mutableStateOf(1) }
        LaunchedEffect(settingsDepth) {
            if (settingsDepth == 0) {
                // Leaving settings: slide the current page to the right.
                if (slide.value < 1f) slide.animateTo(1f, tween(220))
                lastDepth = 1
            } else {
                val goingDeeper = settingsDepth >= lastDepth
                lastDepth = settingsDepth
                // Entering/deepening: slide in from the right. Going back: slide
                // in from the left, giving the same horizontal motion feel.
                slide.snapTo(if (goingDeeper) 1f else -0.35f)
                slide.animateTo(0f, tween(220))
            }
        }
        if (settingsVisible || slide.value < 1f) {
            val page = settingsPage
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(3f)
                    .graphicsLayer { translationX = slide.value * size.width }
                    .background(EditorBg)
            ) {
                if (page != null) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(onClick = {
                                settingsPage = when (page) {
                                    SettingsPage.ROOT -> null
                                    SettingsPage.DISPLAY -> SettingsPage.ROOT
                                    SettingsPage.DISPLAY_EDITOR -> SettingsPage.DISPLAY
                                    SettingsPage.COMPLETION -> SettingsPage.ROOT
                                }
                            }) { Text("‹ 返回", fontSize = 15.sp) }
                            Row(
                                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                when (page) {
                                    SettingsPage.ROOT -> Text("设置", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                    SettingsPage.DISPLAY -> SettingsBreadcrumb(listOf<Pair<String, (() -> Unit)?>>(
                                        "设置" to { settingsPage = SettingsPage.ROOT },
                                        "显示" to null
                                    ))
                                    SettingsPage.DISPLAY_EDITOR -> SettingsBreadcrumb(listOf<Pair<String, (() -> Unit)?>>(
                                        "设置" to { settingsPage = SettingsPage.ROOT },
                                        "显示" to { settingsPage = SettingsPage.DISPLAY },
                                        "编辑器" to null
                                    ))
                                    SettingsPage.COMPLETION -> SettingsBreadcrumb(listOf<Pair<String, (() -> Unit)?>>(
                                        "设置" to { settingsPage = SettingsPage.ROOT },
                                        "代码补全" to null
                                    ))
                                }
                            }
                        }
                        Box(Modifier.fillMaxSize()) {
                            when (page) {
                                SettingsPage.ROOT -> SettingsRootPage(
                                    onDisplay = { settingsPage = SettingsPage.DISPLAY },
                                    onCompletion = { settingsPage = SettingsPage.COMPLETION }
                                )
                                SettingsPage.DISPLAY -> SettingsCategoryPage(
                                    cardTitle = "编辑器",
                                    cardSubtitle = "空格、自动折行等编辑器显示选项",
                                    onClick = { settingsPage = SettingsPage.DISPLAY_EDITOR }
                                )
                                SettingsPage.DISPLAY_EDITOR -> {
                                    Column(Modifier.verticalScroll(rememberScrollState())) {
                                        SettingsSwitchRow(
                                            title = "显示空格符",
                                            subtitle = "用半透明小圆点显示空格位置",
                                            checked = showSpaces,
                                            onChange = {
                                                showSpaces = it
                                                prefs.edit().putBoolean("show_spaces", it).apply()
                                                holder.webView?.evaluateJavascript(
                                                    "AndPyEditor.setShowSpaces($it)", null
                                                )
                                            }
                                        )
                                        SettingsSwitchRow(
                                            title = "自动折行",
                                            subtitle = "关闭后选中文本或移动光标不会让编辑器横向跳动",
                                            checked = wrapLines,
                                            onChange = {
                                                wrapLines = it
                                                prefs.edit().putBoolean("wrap_lines", it).apply()
                                                holder.webView?.evaluateJavascript(
                                                    "AndPyEditor.setWrapLines($it)", null
                                                )
                                            }
                                        )
                                    }
                                }
                                SettingsPage.COMPLETION -> {
                                    Column(Modifier.verticalScroll(rememberScrollState())) {
                                        SettingsSwitchRow(
                                            title = "启用代码补全",
                                            subtitle = "关闭后输入时不再弹出补全提示",
                                            checked = completionEnabled,
                                            onChange = {
                                                completionEnabled = it
                                                prefs.edit().putBoolean("completion_enabled", it).apply()
                                                pushCompletionSettings()
                                            }
                                        )
                                        if (completionEnabled) {
                                            SettingsSectionLabel("补全范围")
                                            SettingsSwitchRow(
                                                title = "Python 标准库与关键字",
                                                subtitle = "print、len、range 等内置名和标准库模块",
                                                checked = completionStdlib,
                                                onChange = {
                                                    completionStdlib = it
                                                    prefs.edit().putBoolean("completion_stdlib", it).apply()
                                                    pushCompletionSettings()
                                                }
                                            )
                                            SettingsSwitchRow(
                                                title = "第三方库",
                                                subtitle = "requests、numpy、pandas 等库及成员补全",
                                                checked = completionThirdParty,
                                                onChange = {
                                                    completionThirdParty = it
                                                    prefs.edit().putBoolean("completion_thirdparty", it).apply()
                                                    pushCompletionSettings()
                                                }
                                            )
                                            SettingsSwitchRow(
                                                title = "代码片段",
                                                subtitle = "def、for、if 等自动展开模板",
                                                checked = completionSnippets,
                                                onChange = {
                                                    completionSnippets = it
                                                    prefs.edit().putBoolean("completion_snippets", it).apply()
                                                    pushCompletionSettings()
                                                }
                                            )
                                            SettingsSwitchRow(
                                                title = "文件中的名字",
                                                subtitle = "当前文件出现过的变量、函数、类名",
                                                checked = completionLocal,
                                                onChange = {
                                                    completionLocal = it
                                                    prefs.edit().putBoolean("completion_local", it).apply()
                                                    pushCompletionSettings()
                                                }
                                            )
                                        }
                                        Spacer(Modifier.height(12.dp))
                                        Text(
                                            "补全词典：/sdcard/Android/data/canner.andpy/files/config/completions.json\n" +
                                                "可编辑此文件增删词条，修改后重启应用生效。",
                                            color = Color(0xFF8B98A5),
                                            fontSize = 11.sp,
                                            lineHeight = 16.sp,
                                            modifier = Modifier.padding(horizontal = 16.dp)
                                        )
                                        Spacer(Modifier.height(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private suspend fun pump(input: InputStream, emit: (String) -> Unit) {
    try {
        InputStreamReader(input, Charsets.UTF_8).use { reader ->
            val buf = CharArray(2048)
            while (true) {
                val n = reader.read(buf)
                if (n < 0) break
                if (n > 0) {
                    withContext(Dispatchers.Main.immediate) {
                        emit(String(buf, 0, n))
                    }
                }
            }
        }
    } catch (_: Exception) {
        // The process was killed or the pipe closed.
    }
}

@Composable
private fun SettingsBreadcrumb(items: List<Pair<String, (() -> Unit)?>>) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { index, item ->
            if (index > 0) {
                Text(
                    ">",
                    color = Color(0xFF52606D),
                    fontSize = 15.sp,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }
            val isLast = index == items.lastIndex
            Text(
                item.first,
                fontSize = if (isLast) 17.sp else 14.sp,
                fontWeight = if (isLast) FontWeight.Bold else FontWeight.Normal,
                color = if (isLast) Color(0xFFE6EDF3) else Color(0xFF7AA2F7),
                maxLines = 1,
                softWrap = false,
                modifier = if (item.second != null) {
                    Modifier.clickable { item.second?.invoke() }.padding(vertical = 4.dp)
                } else {
                    Modifier.padding(vertical = 4.dp)
                }
            )
        }
    }
}

@Composable
private fun SettingsRootPage(onDisplay: () -> Unit, onCompletion: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsCategoryCard(
            title = "显示",
            subtitle = "界面与编辑器显示选项",
            onClick = onDisplay
        )
        SettingsCategoryCard(
            title = "代码补全",
            subtitle = "开关补全、选择补全范围",
            onClick = onCompletion
        )
    }
}

@Composable
private fun SettingsCategoryPage(
    cardTitle: String,
    cardSubtitle: String,
    onClick: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsCategoryCard(title = cardTitle, subtitle = cardSubtitle, onClick = onClick)
    }
}

@Composable
private fun SettingsCategoryCard(title: String, subtitle: String, onClick: () -> Unit) {
    androidx.compose.material3.Card(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color(0xFFE6EDF3))
                Spacer(Modifier.height(4.dp))
                Text(subtitle, fontSize = 12.sp, color = Color(0xFF8B98A5))
            }
            Text("›", fontSize = 22.sp, color = Color(0xFF8B98A5))
        }
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text,
        color = Color(0xFF7AA2F7),
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 4.dp)
    )
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    androidx.compose.material3.Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = Color(0xFF161B22)),
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 15.sp, color = Color(0xFFE6EDF3))
                Spacer(Modifier.height(3.dp))
                Text(subtitle, fontSize = 12.sp, color = Color(0xFF8B98A5))
            }
            Switch(checked = checked, onCheckedChange = onChange)
        }
    }
}


private fun settingsPageDepth(page: SettingsPage?): Int = when (page) {
    null -> 0
    SettingsPage.ROOT -> 1
    SettingsPage.DISPLAY, SettingsPage.COMPLETION -> 2
    SettingsPage.DISPLAY_EDITOR -> 3
}

private fun loadWorkspaceChildren(runtime: PythonRuntime, parentId: String): List<FileTreeNode> {
    val dir = if (parentId == TREE_ROOT_KEY) runtime.workspace else File(runtime.workspace, parentId)
    return dir.listFiles()
        ?.filter { !it.name.startsWith(".") }
        ?.map { f ->
            FileTreeNode(
                id = if (parentId == TREE_ROOT_KEY) f.name else "$parentId/${f.name}",
                name = f.name,
                isDir = f.isDirectory
            )
        }
        ?.sortedWith(compareBy<FileTreeNode>({ !it.isDir }, { it.name.lowercase() }))
        ?: emptyList()
}

private fun loadExternalChildren(context: Context, treeUri: Uri, parentDocId: String): List<FileTreeNode> {
    val docId = if (parentDocId == TREE_ROOT_KEY) {
        DocumentsContract.getTreeDocumentId(treeUri)
    } else {
        parentDocId
    }
    val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
    val result = ArrayList<FileTreeNode>()
    try {
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            ),
            null, null, null
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                val name = cursor.getString(1) ?: id
                val mime = cursor.getString(2) ?: ""
                result.add(
                    FileTreeNode(
                        id = id,
                        name = name,
                        isDir = mime == DocumentsContract.Document.MIME_TYPE_DIR
                    )
                )
            }
        }
    } catch (e: Exception) {
        AppLog.log("tree", "query failed: ${e.message}")
    }
    return result.sortedWith(compareBy<FileTreeNode>({ !it.isDir }, { it.name.lowercase() }))
}

private fun queryDocumentName(context: Context, treeUri: Uri, docId: String): String {
    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
    try {
        context.contentResolver.query(
            docUri,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) return cursor.getString(0) ?: "外部目录"
        }
    } catch (e: Exception) {
        AppLog.log("tree", "name query failed: ${e.message}")
    }
    return "外部目录"
}

private fun readExternalText(context: Context, uri: Uri): String {
    return context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
        it.readText()
    } ?: ""
}

private fun writeExternalText(context: Context, uri: Uri, text: String) {
    val stream = context.contentResolver.openOutputStream(uri)
        ?: throw IllegalStateException("无法打开外部文件写入流")
    stream.bufferedWriter(Charsets.UTF_8).use { it.write(text) }
}

private fun persistUriPermission(context: Context, uri: Uri) {
    val resolver = context.contentResolver
    try {
        resolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
    } catch (e: Exception) {
        AppLog.log("tree", "persist read/write failed: ${e.message}")
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e2: Exception) {
            AppLog.log("tree", "persist read failed: ${e2.message}")
        }
    }
}

private fun queryOpenDocumentName(context: Context, uri: Uri): String {
    try {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getString(0)?.let { if (it.isNotBlank()) return it }
            }
        }
    } catch (e: Exception) {
        AppLog.log("tree", "open name query failed: ${e.message}")
    }
    return uri.lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "外部文件"
}

private fun documentIdToDisplayPath(docId: String): String {
    val parts = docId.split(":", limit = 2)
    if (parts.size < 2) return docId
    val volume = parts[0]
    val rel = parts[1].trimStart('/')
    if (volume == "primary") {
        val base = Environment.getExternalStorageDirectory().absolutePath.trimEnd('/')
        return if (rel.isEmpty()) base else "$base/$rel"
    }
    return if (rel.isEmpty()) "/storage/$volume" else "/storage/$volume/$rel"
}

private fun uriDisplayPath(uri: Uri): String {
    return try {
        val docId = if (DocumentsContract.isTreeUri(uri)) {
            DocumentsContract.getTreeDocumentId(uri)
        } else {
            DocumentsContract.getDocumentId(uri)
        }
        documentIdToDisplayPath(docId)
    } catch (e: Exception) {
        uri.toString()
    }
}

private fun normalizeTerminalCommand(command: String): String =
    command.replace('\u201C', '"').replace('\u201D', '"')
        .replace('\u2018', '\'').replace('\u2019', '\'')
        .replace('\u00A0', ' ')

private fun encodeEditorBase64(text: String): String =
    Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

private fun decodeEditorBase64(jsResult: String?): String {
    if (jsResult == null || jsResult == "null") return ""
    return try {
        val value = JSONTokener(jsResult).nextValue()
        if (value is String) {
            String(Base64.decode(value, Base64.DEFAULT), Charsets.UTF_8)
        } else {
            ""
        }
    } catch (_: Exception) {
        ""
    }
}
