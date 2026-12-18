package canner.andpy

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.util.concurrent.atomic.AtomicInteger

data class TermuxResult(
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val errorCode: Int,
    val errorMessage: String
)

/**
 * Command-level bridge to Termux (>= 0.109) using the RUN_COMMAND intent.
 * Output is returned when the command finishes, not streamed.
 */
object TermuxBridge {
    private const val TERMUX_PACKAGE = "com.termux"
    private const val RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
    private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
    private const val EXTRA_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"
    private const val EXTRA_SESSION_ACTION = "com.termux.RUN_COMMAND_SESSION_ACTION"
    private const val EXTRA_COMMAND_LABEL = "com.termux.RUN_COMMAND_COMMAND_LABEL"
    private const val EXTRA_COMMAND_DESCRIPTION = "com.termux.RUN_COMMAND_COMMAND_DESCRIPTION"
    private const val EXTRA_PENDING_INTENT = "com.termux.RUN_COMMAND_PENDING_INTENT"
    private const val EXTRA_RESULT_BUNDLE = "result"
    private const val EXTRA_STDOUT = "stdout"
    private const val EXTRA_STDERR = "stderr"
    private const val EXTRA_EXIT_CODE = "exit_code"
    private const val EXTRA_ERR = "err"
    private const val EXTRA_ERRMSG = "errmsg"

    const val RUN_COMMAND_PERMISSION = "com.termux.permission.RUN_COMMAND"

    private val ids = AtomicInteger(1000)
    private val _results = MutableSharedFlow<TermuxResult>(extraBufferCapacity = 8)
    val results: SharedFlow<TermuxResult> = _results

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(RUN_COMMAND_PERMISSION) == PackageManager.PERMISSION_GRANTED

    /** Returns null on success, otherwise a user-facing error string. */
    fun send(context: Context, command: String): String? {
        if (!isInstalled(context)) {
            return "未安装 Termux（需要 Termux 0.109 或更高版本）"
        }
        if (!hasPermission(context)) {
            return "缺少 Termux 运行命令权限：请在系统设置 → 应用 → AndPy → 权限中授予"
        }

        val id = ids.getAndIncrement()
        val resultIntent = Intent(context, TermuxResultReceiver::class.java)
            .putExtra("execution_id", id)
        var flags = PendingIntent.FLAG_ONE_SHOT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            flags = flags or PendingIntent.FLAG_MUTABLE
        }
        val pendingIntent = PendingIntent.getBroadcast(context, id, resultIntent, flags)

        val intent = Intent().apply {
            setClassName(TERMUX_PACKAGE, RUN_COMMAND_SERVICE)
            action = ACTION_RUN_COMMAND
            putExtra(EXTRA_PATH, "/data/data/com.termux/files/usr/bin/bash")
            putExtra(EXTRA_ARGUMENTS, arrayOf("-c", command))
            putExtra(EXTRA_WORKDIR, "/data/data/com.termux/files/home")
            putExtra(EXTRA_BACKGROUND, true)
            putExtra(EXTRA_SESSION_ACTION, "0")
            putExtra(EXTRA_COMMAND_LABEL, "AndPy command")
            putExtra(EXTRA_COMMAND_DESCRIPTION, "Command sent by AndPy")
            putExtra(EXTRA_PENDING_INTENT, pendingIntent)
        }
        return try {
            context.startService(intent)
            null
        } catch (e: Exception) {
            "无法向 Termux 发送命令：${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun onResult(intent: Intent) {
        val bundle = intent.getBundleExtra(EXTRA_RESULT_BUNDLE)
        if (bundle == null) {
            _results.tryEmit(
                TermuxResult(
                    stdout = "",
                    stderr = "",
                    exitCode = -1,
                    errorCode = -2,
                    errorMessage = "Termux 未回传结果。请确认 Termux 已开启 allow-external-apps，并已授予 RUN_COMMAND 权限。"
                )
            )
            return
        }
        _results.tryEmit(
            TermuxResult(
                stdout = bundle.getString(EXTRA_STDOUT).orEmpty(),
                stderr = bundle.getString(EXTRA_STDERR).orEmpty(),
                exitCode = bundle.getInt(EXTRA_EXIT_CODE, -1),
                errorCode = bundle.getInt(EXTRA_ERR, 0),
                errorMessage = bundle.getString(EXTRA_ERRMSG).orEmpty()
            )
        )
    }
}

class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent != null) TermuxBridge.onResult(intent)
    }
}
