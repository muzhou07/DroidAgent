package com.muzhou.droidagent.agent.shell

data class ShellResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val timedOut: Boolean = false,
    val backend: String = "shell",
    val durationMs: Long = 0L,
) {
    fun combined(): String = buildString {
        if (stdout.isNotBlank()) append(stdout.trimEnd())
        if (stderr.isNotBlank()) {
            if (isNotEmpty()) append("\n\n")
            append("[stderr]\n").append(stderr.trimEnd())
        }
        if (isEmpty()) append("(command succeeded with no output)")
    }
}

interface ShellExecutor {
    val available: Boolean
    val backendName: String
    suspend fun run(command: String, timeoutMs: Long = 120_000): ShellResult
}
