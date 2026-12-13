package com.muzhou.droidagent.data.shell

import android.content.Context
import android.content.Intent
import android.os.Environment
import com.muzhou.droidagent.agent.shell.ShellExecutor
import com.muzhou.droidagent.agent.shell.ShellResult
import com.muzhou.droidagent.agent.shell.killProcessTree
import com.muzhou.droidagent.agent.workspace.Workspace
import com.muzhou.droidagent.agent.workspace.WorkspaceKind
import com.muzhou.droidagent.data.workspace.WorkspaceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class LocalShellExecutor(
    private val root: File,
    private val tempDir: File? = null,
) : ShellExecutor {
    override val available: Boolean
        get() = root.isDirectory && root.exists()
    override val backendName: String = "Built-in Shell"

    override suspend fun run(command: String, timeoutMs: Long): ShellResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        if (!available) {
            return@withContext ShellResult(1, "", "Workspace is not accessible: ${root.absolutePath}", backend = backendName)
        }
        val maxCapture = 400_000
        val pidFile = File(tempDir ?: root, ".droidagent_pid_${UUID.randomUUID().toString().take(8)}")
        runCatching { pidFile.delete() }
        val wrapped = "echo \$\$ > ${shellQuote(pidFile.absolutePath)}; $command"
        val process = try {
            ProcessBuilder("/system/bin/sh", "-c", wrapped)
                .directory(root)
                .redirectErrorStream(false)
                .also { prepared ->
                    val env = prepared.environment()
                    env["HOME"] = root.absolutePath
                    tempDir?.let {
                        it.mkdirs()
                        env["TMPDIR"] = it.absolutePath
                    }
                    env["TERM"] = "dumb"
                    env["PATH"] = "/system/bin:/system/xbin:/vendor/bin:/product/bin:${env["PATH"].orEmpty()}"
                }
                .start()
        } catch (e: Exception) {
            runCatching { pidFile.delete() }
            return@withContext ShellResult(1, "", "Failed to start shell: ${e.message}", backend = backendName)
        }
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
            runCatching { process.destroyForcibly() }
            val pid = runCatching { pidFile.readText().trim().toLongOrNull() }.getOrNull()
                ?: pidOf(process)
            if (pid > 0) {
                killProcessTree(pid) { value -> android.os.Process.sendSignal(value.toInt(), 9) }
            }
        }
        try {
        val pidFromFile = runCatching {
            repeat(30) {
                pidFile.takeIf { it.exists() }?.readText()?.trim()?.toLongOrNull()?.let { pid ->
                    if (pid > 0) return@runCatching pid
                }
                Thread.sleep(10)
            }
            null
        }.getOrNull()
        // StringBuffer: pump 线程可能在 join 超时后仍存活，主线程读取时必须线程安全。
        val stdout = StringBuffer()
        val stderr = StringBuffer()
        fun pump(source: java.io.InputStream, target: StringBuffer) {
            runCatching {
                source.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (target.length < maxCapture) target.append(line).append('\n')
                    }
                }
            }
        }
        val outThread = thread(name = "droidagent-stdout", isDaemon = true) {
            pump(process.inputStream, stdout)
        }
        val errThread = thread(name = "droidagent-stderr", isDaemon = true) {
            pump(process.errorStream, stderr)
        }
        val finished = try {
            if (timeoutMs <= 0) {
                process.waitFor()
                true
            } else {
                process.waitFor(timeoutMs.coerceIn(1_000, 900_000), TimeUnit.MILLISECONDS)
            }
        } catch (e: InterruptedException) {
            false
        }
        val timedOut = !finished
        val shellPid = pidFromFile ?: pidOf(process)
        if (!finished) {
            killProcessTree(shellPid) { pid -> android.os.Process.sendSignal(pid.toInt(), 9) }
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
            process.destroy()
            runCatching { process.waitFor(2, TimeUnit.SECONDS) }
            process.destroyForcibly()
        }
        outThread.join(2_000)
        errThread.join(2_000)
        if (outThread.isAlive || errThread.isAlive) {
            killProcessTree(shellPid) { pid -> android.os.Process.sendSignal(pid.toInt(), 9) }
            runCatching { process.inputStream.close() }
            runCatching { process.errorStream.close() }
            outThread.join(500)
            errThread.join(500)
        }
        ShellResult(
            exitCode = if (timedOut) -1 else runCatching { process.exitValue() }.getOrDefault(-1),
            stdout = stdout.toString(),
            stderr = stderr.toString() + if (timedOut) "\nCommand timed out; the process tree was terminated." else "",
            timedOut = timedOut,
            backend = backendName,
            durationMs = System.currentTimeMillis() - started,
        )
        } finally {
            cancelHandle.dispose()
            runCatching { process.outputStream.close() }
            runCatching { pidFile.delete() }
        }
    }

    private fun shellQuote(value: String): String =
        "'" + value.replace("'", "'\\''") + "'"

    private fun pidOf(process: Process): Long {
        runCatching {
            process.javaClass.getMethod("pid").invoke(process) as? Long
        }.getOrNull()?.let { return it }
        return Regex("pid=(\\d+)").find(process.toString())
            ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: -1L
    }
}

/**
 * 通过 Termux RUN_COMMAND 服务执行命令。仅适用于双方都能访问的共享存储路径。
 */
class TermuxShellExecutor(
    private val context: Context,
    private val root: File,
) : ShellExecutor {
    override val available: Boolean
        get() = root.isDirectory &&
            isTermuxInstalled() &&
            context.checkSelfPermission(PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED
    override val backendName: String = "Termux Shell"
    override val jobRoot: File get() = File(root, ".droidagent_jobs")

    override suspend fun run(command: String, timeoutMs: Long): ShellResult = withContext(Dispatchers.IO) {
        val started = System.currentTimeMillis()
        if (!available) {
            return@withContext ShellResult(1, "", "Termux unavailable (not installed or RUN_COMMAND not granted)", backend = backendName)
        }
        val token = UUID.randomUUID().toString().take(8)
        val marker = "__DROIDAGENT_EXIT_${token}__"
        val log = File(root, ".droidagent_exec_$token.log")
        runCatching { log.delete() }
        val script = buildString {
            append("cd ").append(shellQuote(root.absolutePath)).append(" || exit 97\n")
            append("( ").append(command).append("\n) > ").append(shellQuote(log.absolutePath)).append(" 2>&1\n")
            append("__rc=$?\n")
            append("printf '\\n").append(marker).append("%s\\n' \"\$__rc\" >> ").append(shellQuote(log.absolutePath))
        }
        val intent = Intent(ACTION_RUN_COMMAND).apply {
            setClassName(TERMUX_PACKAGE, RUN_COMMAND_SERVICE)
            putExtra("$TERMUX_PACKAGE.RUN_COMMAND_PATH", "/data/data/$TERMUX_PACKAGE/files/usr/bin/bash")
            putExtra("$TERMUX_PACKAGE.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", script))
            putExtra("$TERMUX_PACKAGE.RUN_COMMAND_WORKDIR", root.absolutePath)
            putExtra("$TERMUX_PACKAGE.RUN_COMMAND_BACKGROUND", true)
            putExtra("$TERMUX_PACKAGE.RUN_COMMAND_SESSION_ACTION", "0")
            putExtra("$TERMUX_PACKAGE.RUN_COMMAND_COMMAND_LABEL", "DroidAgent")
        }
        val startResult = runCatching { context.startService(intent) }
        if (startResult.isFailure) {
            val error = startResult.exceptionOrNull()
            return@withContext ShellResult(
                1,
                "",
                buildString {
                    append("Failed to start the Termux command service: ")
                    append(error?.javaClass?.simpleName ?: "unknown error")
                    error?.message?.takeIf { it.isNotBlank() }?.let { append(" (").append(it).append(")") }
                    append("\nMake sure Termux has allow-external-apps=true enabled and has been restarted,")
                    append(" and that DroidAgent has been granted the RUN_COMMAND permission.")
                },
                backend = backendName,
            )
        }
        val deadline = if (timeoutMs > 0) {
            System.currentTimeMillis() + timeoutMs.coerceIn(1_000, 900_000)
        } else {
            Long.MAX_VALUE
        }
        try {
        var content = ""
        var exit: Int? = null
        var sawLog = false
        while (timeoutMs <= 0 || System.currentTimeMillis() < deadline) {
            delay(200)
            if (!log.exists()) {
                if (System.currentTimeMillis() - started > 10_000) {
                    return@withContext ShellResult(
                        1,
                        "",
                        "Termux did not start the command. Please check:\n" +
                            "1. allow-external-apps=true is enabled in Termux and Termux has been restarted;\n" +
                            "2. termux-setup-storage has been run in Termux and storage permission granted;\n" +
                            "3. DroidAgent has been granted the RUN_COMMAND permission.",
                        backend = backendName,
                    )
                }
                continue
            }
            sawLog = true
            content = readTail(log)
            val markerIndex = content.lastIndexOf(marker)
            if (markerIndex >= 0) {
                val exitText = content.substring(markerIndex + marker.length).trim().takeWhile { it.isDigit() || it == '-' }
                exit = exitText.toIntOrNull()
                content = content.substring(0, markerIndex)
                break
            }
        }
        val timedOut = exit == null
        val cleaned = content.trimEnd()
        ShellResult(
            exitCode = exit ?: -1,
            stdout = cleaned,
            stderr = if (timedOut) {
                if (sawLog) "Termux command timed out (the background task may still be running)"
                else "Termux did not start the command. Check allow-external-apps and storage permission."
            } else {
                ""
            },
            timedOut = timedOut,
            backend = backendName,
            durationMs = System.currentTimeMillis() - started,
        )
        } finally {
            runCatching { log.delete() }
        }
    }

    /** 只读取日志尾部，避免大输出把整个文件读进内存。 */
    private fun readTail(file: File, maxBytes: Int = 512 * 1024): String {
        if (!file.exists()) return ""
        return runCatching {
            java.io.RandomAccessFile(file, "r").use { raf ->
                val length = raf.length()
                val start = (length - maxBytes).coerceAtLeast(0L)
                raf.seek(start)
                val bytes = ByteArray((length - start).toInt())
                raf.readFully(bytes)
                var offset = 0
                while (offset < bytes.size && (bytes[offset].toInt() and 0xC0) == 0x80) offset++
                String(bytes, offset, bytes.size - offset, Charsets.UTF_8)
            }
        }.getOrDefault("")
    }

    private fun isTermuxInstalled(): Boolean = runCatching {
        context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        true
    }.getOrDefault(false)

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    companion object {
        private const val TERMUX_PACKAGE = "com.termux"
        private const val RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
        private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
        const val PERMISSION = "com.termux.permission.RUN_COMMAND"
    }
}

class ShellProvider(
    private val context: Context,
    private val termuxEnabled: Boolean,
) {
    fun forWorkspace(workspace: Workspace): ShellExecutor? {
        val real = WorkspaceFactory.realPath(workspace)
        if (real == null) return null
        val root = if (workspace.kind == WorkspaceKind.LOCAL) {
            workspace.path?.let(::File) ?: return null
        } else {
            real
        }
        if (!root.exists()) return null
        val sharedRoot = Environment.getExternalStorageDirectory().absolutePath
        val isShared = root.absolutePath.startsWith(sharedRoot)
        if (termuxEnabled && isShared) {
            val termux = TermuxShellExecutor(context, root)
            if (termux.available) return termux
        }
        val local = LocalShellExecutor(root, File(context.cacheDir, "shell-tmp"))
        return local.takeIf { it.available }
    }
}
