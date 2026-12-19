package com.muzhou.droidagent.agent.tool

import com.muzhou.droidagent.agent.shell.ShellJobInfo
import kotlinx.serialization.json.JsonObject

class JobListTool : AgentTool {
    override val name = "job_list"
    override val description =
        "List the background shell jobs of the current session and their status. Background jobs are used for long-running commands such as wget/curl downloads, builds and installs."
    override val parameters = Schemas.objectSchema(emptyMap())

    override fun summarize(arguments: JsonObject): String = "Show background jobs"

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val manager = ctx.jobs ?: return ToolResult(ctx.settings.strings.jobsUnavailable(), isError = true)
        val strings = ctx.settings.strings
        val jobs = manager.list(ctx.session.backgroundJobOwnerId)
        if (jobs.isEmpty()) return ToolResult("No background jobs.")
        return ToolResult(
            jobs.joinToString("\n\n") { job ->
                buildString {
                    append("- ").append(job.id).append(" · ").append(status(job))
                    append(" · ").append(duration((job.finishedAt ?: System.currentTimeMillis()) - job.startedAt))
                    append(" · ").append(strings.shellBackendLabel(job.backend))
                    append('\n').append("  ").append(job.command.lineSequence().firstOrNull().orEmpty().take(100))
                    job.error?.let { append('\n').append("  ").append(it.take(200)) }
                }
            },
        )
    }

    private fun status(job: ShellJobInfo): String = when {
        job.running -> "Running"
        job.killed -> "Killed"
        job.exitCode == 0 -> "Finished"
        job.exitCode != null -> "Failed (exit ${job.exitCode})"
        else -> "Ended"
    }

    private fun duration(ms: Long): String = when {
        ms < 1_000 -> "${ms}ms"
        ms < 60_000 -> "${ms / 1_000}s"
        else -> "${ms / 60_000}m ${(ms % 60_000) / 1_000}s"
    }
}

class JobOutputTool : AgentTool {
    override val name = "job_output"
    override val description =
        "Read new output from a background job. Returns immediately by default; with wait=true it waits up to timeout_ms for new output or job completion. " +
            "Only wait when you actually need the result; do not poll with sleep."
    override val parameters = Schemas.objectSchema(
        mapOf(
            "job_id" to Schemas.string("Background job ID, e.g. job_ab12cd34"),
            "wait" to Schemas.boolean("Whether to wait for completion or new output", false),
            "timeout_ms" to Schemas.integer("Maximum wait time in milliseconds when wait=true", 30000),
        ),
        required = listOf("job_id"),
    )

    override fun summarize(arguments: JsonObject): String =
        "Read background job ${arguments.optionalString("job_id").orEmpty()}"

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val manager = ctx.jobs ?: return ToolResult(ctx.settings.strings.jobsUnavailable(), isError = true)
        val strings = ctx.settings.strings
        val id = arguments.stringArg("job_id")
        val wait = arguments.boolArg("wait", false)
        val timeout = arguments.intArg("timeout_ms", 30_000).coerceIn(0, 60_000).toLong()
        val output = manager.output(ctx.session.backgroundJobOwnerId, id, wait, timeout)
            ?: return ToolResult("Background job not found: $id", isError = true)
        val header = buildString {
            append("[").append(output.id)
            append(" · ").append(
                when {
                    output.running -> "Running"
                    output.killed -> "Killed"
                    output.exitCode == 0 -> "Finished"
                    output.exitCode != null -> "Failed (exit ${output.exitCode})"
                    else -> "Ended"
                },
            )
            append("]")
        }
        val body = output.text.ifEmpty {
            if (output.running) "(no new output)" else "(no more output)"
        }
        val footer = when {
            output.running -> "\n\nThe job is still running. Continue other work and read it later, or use wait=true when you actually need the result."
            output.killed -> "\n\nThe job was killed."
            else -> ""
        }
        output.error?.let { error ->
            return ToolResult("$header\n\n$body\n\nError: $error$footer", isError = true)
        }
        return ToolResult("$header\n\n$body$footer")
    }
}

class JobKillTool : AgentTool {
    override val name = "job_kill"
    override val description =
        "Terminate the given background job and its child processes. Only call it once the job is confirmed unnecessary."
    override val parameters = Schemas.objectSchema(
        mapOf("job_id" to Schemas.string("Background job ID to terminate")),
        required = listOf("job_id"),
    )
    override val mutating: Boolean = true

    override fun summarize(arguments: JsonObject): String =
        "Terminate background job ${arguments.optionalString("job_id").orEmpty()}"

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val manager = ctx.jobs ?: return ToolResult(ctx.settings.strings.jobsUnavailable(), isError = true)
        val id = arguments.stringArg("job_id")
        val result = manager.kill(ctx.session.backgroundJobOwnerId, id)
            ?: return ToolResult("Background job not found: $id", isError = true)
        return ToolResult(result)
    }
}
