package com.muzhou.droidagent.agent.tool

import com.muzhou.droidagent.agent.util.formatBytes
import kotlinx.serialization.json.JsonObject

private const val MAX_TOOL_OUTPUT = 60_000

class ReadFileTool : AgentTool {
    override val name = "read_file"
    override val description =
        "Read a text file inside the workspace. Returns content with line numbers. " +
            "Use offset/limit to read large files in chunks."
    override val parameters = Schemas.objectSchema(
        mapOf(
            "path" to Schemas.string("File path relative to the workspace root"),
            "offset" to Schemas.integer("Starting line number (1-based)", 1),
            "limit" to Schemas.integer("Maximum number of lines to read", 2000),
        ),
        required = listOf("path"),
    )

    override fun summarize(arguments: JsonObject): String =
        "Read ${arguments.optionalString("path").orEmpty()}"

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val path = arguments.stringArg("path")
        val offset = arguments.intArg("offset", 1).coerceAtLeast(1)
        val limit = arguments.intArg("limit", 2000).coerceIn(1, 5000)
        val text = ctx.vfs.readText(path)
        val strings = ctx.settings.strings
        if (text.indexOf('\u0000') >= 0) {
            return ToolResult(strings.fileBinary(path), isError = true)
        }
        val lines = text.split('\n')
        val total = lines.size
        if (offset > total) {
            return ToolResult(strings.fileRange(path, total, offset), isError = true)
        }
        val end = minOf(total, offset + limit - 1)
        val out = StringBuilder()
        out.append(strings.fileReadHeader(path, total, offset, end))
        var truncated = false
        for (index in offset..end) {
            val line = lines[index - 1].removeSuffix("\r")
            val prefix = index.toString().padStart(6) + "  "
            if (out.length + prefix.length + line.length + 1 > MAX_TOOL_OUTPUT) {
                val available = (MAX_TOOL_OUTPUT - out.length - prefix.length - 1).coerceAtLeast(0)
                out.append(prefix).append(line.take(available))
                out.append(strings.outputTruncatedReadMore())
                truncated = true
                break
            }
            out.append(prefix).append(line).append('\n')
        }
        if (!truncated && end < total) out.append(strings.remainingLines(total - end))
        return ToolResult(out.toString())
    }
}

class WriteFileTool : AgentTool {
    override val name = "write_file"
    override val description =
        "Create or overwrite a text file inside the workspace. Parent directories are created automatically. " +
            "Prefer edit_file when modifying an existing file."
    override val parameters = Schemas.objectSchema(
        mapOf(
            "path" to Schemas.string("File path relative to the workspace root"),
            "content" to Schemas.string("Full file content to write"),
        ),
        required = listOf("path", "content"),
    )
    override val mutating = true

    override fun summarize(arguments: JsonObject): String =
        "Write ${arguments.optionalString("path").orEmpty()}"

    override suspend fun approvalPreview(arguments: JsonObject, ctx: ToolContext): ApprovalPreview {
        val path = arguments.stringArg("path")
        val content = arguments.stringArg("content")
        val exists = runCatching { ctx.vfs.exists(path) }.getOrDefault(false)
        val lines = content.lines()
        val diff = lines.take(250).joinToString("\n") { "+ $it" } +
            if (lines.size > 250) "\n… (${lines.size - 250} more lines omitted)" else ""
        return ApprovalPreview(
            title = "Write file",
            detail = "$path\n${lines.size} lines · ${formatBytes(content.toByteArray().size.toLong())}" +
                if (exists) "\n⚠️ File already exists and will be fully overwritten" else "\nA new file will be created",
            diff = diff,
        )
    }

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val path = arguments.stringArg("path")
        val content = arguments.stringArg("content")
        val strings = ctx.settings.strings
        if (content.toByteArray().size > 2 * 1024 * 1024) {
            return ToolResult(strings.contentTooLarge(), isError = true)
        }
        ctx.vfs.writeText(path, content)
        return ToolResult(
            strings.fileWritten(path, content.lines().size, formatBytes(content.toByteArray().size.toLong())),
            summary = strings.summaryWritten(path),
        )
    }
}

class EditFileTool : AgentTool {
    override val name = "edit_file"
    override val description =
        "Replace an exact segment of text in a file. old_string must match the file content exactly (including indentation). " +
            "If old_string occurs more than once, set replace_all=true. Call read_file first before modifying."
    override val parameters = Schemas.objectSchema(
        mapOf(
            "path" to Schemas.string("File path"),
            "old_string" to Schemas.string("Original text to replace (must match exactly)"),
            "new_string" to Schemas.string("Replacement text; may be an empty string to delete"),
            "replace_all" to Schemas.boolean("Whether to replace every match", false),
        ),
        required = listOf("path", "old_string", "new_string"),
    )
    override val mutating = true

    override fun summarize(arguments: JsonObject): String =
        "Edit ${arguments.optionalString("path").orEmpty()}"

    private fun countOccurrences(text: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var index = text.indexOf(needle)
        while (index >= 0) {
            count++
            index = text.indexOf(needle, index + needle.length)
        }
        return count
    }

    override suspend fun approvalPreview(arguments: JsonObject, ctx: ToolContext): ApprovalPreview {
        val path = arguments.stringArg("path")
        val oldString = arguments.stringArg("old_string")
        val newString = arguments.stringArg("new_string")
        val replaceAll = arguments.boolArg("replace_all", false)
        val original = runCatching { ctx.vfs.readText(path) }.getOrNull()
            ?: return ApprovalPreview("Edit file", "$path\n(Unable to read the original file)")
        val index = original.indexOf(oldString)
        val count = countOccurrences(original, oldString)
        val lines = if (index < 0) {
            "Replacement text not found"
        } else {
            val before = original.substring(0, index)
            val startLine = before.count { it == '\n' }
            val oldLines = oldString.lines()
            val newLines = newString.lines()
            val context = original.lines()
            buildString {
                val from = (startLine - 3).coerceAtLeast(0)
                for (i in from until startLine) append("  ").append(context[i]).append('\n')
                oldLines.forEach { append("- ").append(it).append('\n') }
                newLines.forEach { append("+ ").append(it).append('\n') }
                val after = startLine + oldLines.size
                for (i in after until minOf(context.size, after + 3)) {
                    append("  ").append(context[i]).append('\n')
                }
            }
        }
        return ApprovalPreview(
            title = "Edit file",
            detail = "$path\nMatches found: $count" + if (replaceAll) " (replace all)" else "",
            diff = lines.take(12_000),
        )
    }

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val path = arguments.stringArg("path")
        val oldString = arguments.stringArg("old_string")
        val newString = arguments.stringArg("new_string")
        val replaceAll = arguments.boolArg("replace_all", false)
        val strings = ctx.settings.strings
        if (oldString.isEmpty()) return ToolResult(strings.editEmptyOld(), isError = true)
        val original = ctx.vfs.readText(path)
        val count = countOccurrences(original, oldString)
        if (count == 0) {
            return ToolResult(strings.editNotFound(path), isError = true)
        }
        if (count > 1 && !replaceAll) {
            return ToolResult(strings.editAmbiguous(path, count), isError = true)
        }
        val updated = if (replaceAll) original.replace(oldString, newString)
        else original.replaceFirst(oldString, newString)
        ctx.vfs.writeText(path, updated)
        return ToolResult(
            strings.edited(path, if (replaceAll) count else 1),
            summary = strings.summaryEdited(path),
        )
    }
}

class ListDirTool : AgentTool {
    override val name = "list_dir"
    override val description = "List direct children (directories and files) of a directory in the workspace."
    override val parameters = Schemas.objectSchema(
        mapOf("path" to Schemas.string("Directory path, defaults to the workspace root", default = ".")),
    )

    override fun summarize(arguments: JsonObject): String =
        "List ${arguments.optionalString("path") ?: "."}"

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val path = arguments.optionalString("path") ?: "."
        val strings = ctx.settings.strings
        val entries = ctx.vfs.list(path)
        if (entries.isEmpty()) return ToolResult(strings.directoryEmpty(path))
        val out = StringBuilder(strings.directoryHeader(path, entries.size))
        entries.take(400).forEach { entry ->
            if (entry.isDirectory) {
                out.append("[DIR ] ").append(entry.name).append('/')
            } else {
                out.append("[FILE] ").append(entry.name).append("  ").append(formatBytes(entry.size))
            }
            out.append('\n')
        }
        if (entries.size > 400) out.append(strings.omittedItems(entries.size - 400))
        return ToolResult(out.toString())
    }
}

class GlobTool : AgentTool {
    override val name = "glob"
    override val description =
        "Find files by glob pattern, e.g. \"**/*.kt\", \"src/**/*.ts\", \"*.md\". Returns matching relative paths."
    override val parameters = Schemas.objectSchema(
        mapOf(
            "pattern" to Schemas.string("Glob pattern supporting *, **, ?"),
            "path" to Schemas.string("Directory to start searching from", default = "."),
        ),
        required = listOf("pattern"),
    )

    override fun summarize(arguments: JsonObject): String =
        "Find ${arguments.optionalString("pattern").orEmpty()}"

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val pattern = arguments.stringArg("pattern").trim().removePrefix("./")
        val start = arguments.optionalString("path") ?: "."
        val strings = ctx.settings.strings
        val regex = globToRegex(pattern)
        val entries = ctx.vfs.walk(start, maxDepth = 20, maxEntries = 20000)
        val matches = entries.filter { entry ->
            if (entry.isDirectory) false
            else regex.matches(entry.relPath) || (!pattern.contains('/') && regex.matches(entry.name))
        }.sortedBy { it.relPath }
        if (matches.isEmpty()) return ToolResult(strings.noFilesMatched(pattern))
        return ToolResult(
            buildString {
                append(strings.filesMatchedHeader(pattern, matches.size))
                matches.take(400).forEach { append(it.relPath).append("  (").append(formatBytes(it.size)).append(")\n") }
                if (matches.size > 400) append(strings.omittedFiles(matches.size - 400))
            },
        )
    }

    companion object {
        fun globToRegex(glob: String): Regex {
            val sb = StringBuilder("^")
            var i = 0
            while (i < glob.length) {
                val c = glob[i]
                when (c) {
                    '*' -> {
                        if (i + 1 < glob.length && glob[i + 1] == '*') {
                            i += 2
                            if (i < glob.length && glob[i] == '/') {
                                // **/ 表示零层或多层目录：a/**/b 同时匹配 a/b 与 a/x/b。
                                sb.append("(?:.*/)?")
                                i++
                            } else {
                                sb.append(".*")
                            }
                            continue
                        }
                        sb.append("[^/]*")
                    }
                    '?' -> sb.append("[^/]")
                    in ".+()|^\$@%{}[]\\" -> sb.append('\\').append(c)
                    else -> sb.append(c)
                }
                i++
            }
            sb.append('$')
            return Regex(sb.toString())
        }
    }
}

class GrepTool : AgentTool {
    override val name = "grep"
    override val description =
        "Search workspace files with a regular expression, returning file:line:content. Use include to narrow by file type."
    override val parameters = Schemas.objectSchema(
        mapOf(
            "pattern" to Schemas.string("Regular expression"),
            "path" to Schemas.string("Directory to search", default = "."),
            "include" to Schemas.string("Filename glob filter, e.g. *.kt, *.ts"),
            "case_sensitive" to Schemas.boolean("Whether matching is case sensitive", false),
            "max_results" to Schemas.integer("Maximum number of results to return", 100),
        ),
        required = listOf("pattern"),
    )

    override fun summarize(arguments: JsonObject): String =
        "Search ${arguments.optionalString("pattern").orEmpty()}"

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val pattern = arguments.stringArg("pattern")
        val start = arguments.optionalString("path") ?: "."
        val include = arguments.optionalString("include")?.takeIf { it.isNotBlank() }
        val caseSensitive = arguments.boolArg("case_sensitive", false)
        val maxResults = arguments.intArg("max_results", 100).coerceIn(1, 500)
        val strings = ctx.settings.strings
        val regex = try {
            Regex(pattern, if (caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE))
        } catch (e: Exception) {
            return ToolResult(strings.invalidRegex(e.message), isError = true)
        }
        val includeRegex = include?.let { GlobTool.globToRegex(it.removePrefix("./")) }
        val files = ctx.vfs.walk(start, maxDepth = 20, maxEntries = 20000)
            .filter { !it.isDirectory && it.size <= 2L * 1024 * 1024 }
            .filter { entry -> includeRegex == null || includeRegex.matches(entry.name) || includeRegex.matches(entry.relPath) }
        val out = StringBuilder()
        var count = 0
        outer@ for (file in files) {
            val text = try {
                ctx.vfs.readText(file.relPath, maxBytes = 2 * 1024 * 1024)
            } catch (_: Exception) {
                continue
            }
            if (text.indexOf('\u0000') >= 0) continue
            for ((index, line) in text.lineSequence().withIndex()) {
                if (count >= maxResults) break@outer
                if (regex.containsMatchIn(line)) {
                    out.append(file.relPath).append(':').append(index + 1).append(": ")
                        .append(line.trim().take(400)).append('\n')
                    count++
                }
            }
        }
        if (count == 0) return ToolResult(strings.noContentMatched(pattern))
        val header = strings.matchesHeader(count, maxResults)
        val budget = (MAX_TOOL_OUTPUT - header.length).coerceAtLeast(0)
        return if (out.length > budget) {
            ToolResult(header + out.take(budget) + strings.resultTruncated())
        } else {
            ToolResult(header + out)
        }
    }
}

class DeleteFileTool : AgentTool {
    override val name = "delete_file"
    override val description = "Delete a file or directory inside the workspace. Directories are deleted recursively by default; use with care."
    override val parameters = Schemas.objectSchema(
        mapOf(
            "path" to Schemas.string("Path to delete"),
            "recursive" to Schemas.boolean("Whether to delete directories recursively", true),
        ),
        required = listOf("path"),
    )
    override val mutating = true

    override fun summarize(arguments: JsonObject): String =
        "Delete ${arguments.optionalString("path").orEmpty()}"

    override suspend fun approvalPreview(arguments: JsonObject, ctx: ToolContext): ApprovalPreview {
        val path = arguments.stringArg("path")
        val recursive = arguments.boolArg("recursive", true)
        return ApprovalPreview("Delete file", "$path\n" + if (recursive) "Will be deleted recursively (cannot be undone)" else "Only removes an empty directory or a file")
    }

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val path = arguments.stringArg("path")
        val recursive = arguments.boolArg("recursive", true)
        val deleted = ctx.vfs.delete(path, recursive)
        val strings = ctx.settings.strings
        return if (deleted) ToolResult(strings.fileDeleted(path), summary = strings.fileDeleted(path))
        else ToolResult(strings.deleteFailed(path), isError = true)
    }
}

class ShellTool : AgentTool {
    override val name = "run_shell"
    override val description =
        "Run a shell command in the workspace directory. The Android environment has limited commands (toybox): " +
            "ls/cat/grep/find/sed etc. are available. HOME points to the workspace. For long downloads/builds/installs " +
            "set run_in_background=true to get a job ID immediately, then use job_output to read output, " +
            "job_list to check status, and job_kill to terminate."
    override val parameters = Schemas.objectSchema(
        mapOf(
            "command" to Schemas.string("Shell command to run"),
            "run_in_background" to Schemas.boolean("Run in the background (suited to wget/curl downloads, builds, installs)", false),
            "timeout_ms" to Schemas.integer("Timeout for foreground commands in milliseconds; background jobs are not limited by it", 120000),
        ),
        required = listOf("command"),
    )
    override val mutating = true

    override fun approvalIdentity(ctx: ToolContext): Any = ctx.shell?.backendName.orEmpty()

    override fun summarize(arguments: JsonObject): String = buildString {
        append("Run ").append(arguments.optionalString("command").orEmpty().take(60))
        if (arguments.boolArg("run_in_background", false)) append(" (background)")
    }

    override suspend fun approvalPreview(arguments: JsonObject, ctx: ToolContext): ApprovalPreview {
        val command = arguments.stringArg("command")
        val background = arguments.boolArg("run_in_background", false)
        val strings = ctx.settings.strings
        return ApprovalPreview(
            title = if (background) "Run shell command in background" else "Run shell command",
            detail = "Backend: ${ctx.shell?.let { strings.shellBackendLabel(it.backendName) } ?: strings.backendUnavailable()}\n\n$command",
        )
    }

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val command = arguments.stringArg("command")
        val strings = ctx.settings.strings
        val shell = ctx.shell
            ?: return ToolResult(strings.shellUnsupported(), isError = true)
        if (arguments.boolArg("run_in_background", false)) {
            val manager = ctx.jobs
                ?: return ToolResult(strings.jobsUnavailable(), isError = true)
            val job = manager.start(ctx.session.backgroundJobOwnerId, command, shell, ctx.session.backgroundJobRunId)
            return ToolResult(
                buildString {
                    append(strings.jobStarted(job.id, shell.backendName))
                    append(strings.jobCommand(command.take(200)))
                    append(strings.jobHint())
                },
                summary = "Background ${job.id}",
            )
        }
        val timeout = arguments.intArg("timeout_ms", 120_000).coerceIn(1_000, 600_000).toLong()
        val result = shell.run(command, timeout)
        val output = result.combined()
        val clipped = if (output.length > MAX_TOOL_OUTPUT) {
            output.take(MAX_TOOL_OUTPUT) + strings.outputTruncated()
        } else {
            output
        }
        val header = strings.shellHeader(
            strings.shellBackendLabel(result.backend),
            result.exitCode,
            result.durationMs,
            result.timedOut,
        )
        return ToolResult(
            "$header\n\n$clipped",
            isError = result.exitCode != 0 || result.timedOut,
            summary = strings.shellSummary(strings.shellBackendLabel(result.backend), result.exitCode),
        )
    }
}
