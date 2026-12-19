package com.muzhou.droidagent.data

import android.content.Context
import androidx.annotation.StringRes
import com.muzhou.droidagent.R
import com.muzhou.droidagent.agent.AgentStrings

/**
 * 使用 Android 字符串资源的 Agent 运行期文案，随界面语言切换。
 */
class AndroidAgentStrings(private val context: Context) : AgentStrings {

    private fun text(@StringRes id: Int, vararg args: Any): String =
        AppLocale.wrap(context).getString(id, *args)

    override fun unknownTool(name: String) = text(R.string.kernel_unknown_tool, name)

    override fun noUserMessage() = text(R.string.kernel_no_user_message)

    override fun modelRequestFailed(message: String) = text(R.string.kernel_model_request_failed, message)

    override fun modelEmptyResponse() = text(R.string.kernel_model_empty)

    override fun responseInterrupted(message: String) = text(R.string.kernel_response_interrupted, message)

    override fun invalidToolArguments(raw: String) = text(R.string.kernel_invalid_tool_args, raw)

    override fun maxRoundsReached(max: Int) = text(R.string.kernel_max_rounds, max)

    override fun approvalDenied(name: String) = text(R.string.kernel_approval_denied, name)

    override fun toolTimeout(name: String) = text(R.string.kernel_tool_timeout, name)

    override fun toolFailed(message: String?) = text(R.string.kernel_tool_failed, message.orEmpty())

    override fun planBlocked(name: String) = text(R.string.kernel_plan_blocked, name)

    override fun readOnlyBlocked(name: String) = text(R.string.kernel_read_only_blocked, name)

    override fun mcpCallFailed(message: String?) = text(R.string.kernel_mcp_failed, message.orEmpty())

    override fun mcpCallFailedSummary() = text(R.string.kernel_mcp_failed_summary)

    override fun mcpNotReady() = text(R.string.kernel_mcp_not_ready)
    override fun mcpToolChanged() = text(R.string.kernel_mcp_tool_changed)

    override fun fileBinary(path: String) = text(R.string.kernel_file_binary, path)

    override fun fileRange(path: String, total: Int, offset: Int) =
        text(R.string.kernel_file_range, path, total, offset)

    override fun fileReadHeader(path: String, total: Int, start: Int, end: Int) =
        text(R.string.kernel_file_read_header, path, total, start, end)

    override fun outputTruncatedReadMore() = text(R.string.kernel_file_output_truncated)

    override fun remainingLines(count: Int) = text(R.string.kernel_file_remaining, count)

    override fun contentTooLarge() = text(R.string.kernel_file_content_too_large)

    override fun fileWritten(path: String, lines: Int, size: String) =
        text(R.string.kernel_file_written, path, lines, size)

    override fun summaryWritten(path: String) = text(R.string.kernel_file_written_summary, path)

    override fun editEmptyOld() = text(R.string.kernel_edit_empty_old)

    override fun editNotFound(path: String) = text(R.string.kernel_edit_not_found, path)

    override fun editAmbiguous(path: String, count: Int) =
        text(R.string.kernel_edit_ambiguous, path, count)

    override fun edited(path: String, count: Int) = text(R.string.kernel_edited, path, count)

    override fun summaryEdited(path: String) = text(R.string.kernel_edited_summary, path)

    override fun directoryEmpty(path: String) = text(R.string.kernel_dir_empty, path)

    override fun directoryHeader(path: String, count: Int) = text(R.string.kernel_dir_header, path, count)

    override fun omittedItems(count: Int) = text(R.string.kernel_dir_omitted, count)

    override fun noFilesMatched(pattern: String) = text(R.string.kernel_no_files_match, pattern)

    override fun filesMatchedHeader(pattern: String, count: Int) =
        text(R.string.kernel_files_match_header, pattern, count)

    override fun omittedFiles(count: Int) = text(R.string.kernel_files_omitted, count)

    override fun invalidRegex(message: String?) = text(R.string.kernel_invalid_regex, message.orEmpty())

    override fun noContentMatched(pattern: String) = text(R.string.kernel_no_content_match, pattern)

    override fun resultTruncated() = text(R.string.kernel_result_truncated)

    override fun matchesHeader(count: Int, max: Int) = text(R.string.kernel_matches_header, count, max)

    override fun deleteFailed(path: String) = text(R.string.kernel_delete_failed, path)

    override fun fileDeleted(path: String) = text(R.string.kernel_file_deleted, path)

    override fun shellUnsupported() = text(R.string.kernel_shell_unsupported)

    override fun jobsUnavailable() = text(R.string.kernel_jobs_unavailable)

    override fun jobStarted(id: String, backend: String) = text(R.string.kernel_job_started, id, backend)

    override fun jobCommand(command: String) = text(R.string.kernel_job_command, command)

    override fun jobHint() = text(R.string.kernel_job_hint)

    override fun outputTruncated() = text(R.string.kernel_output_truncated)

    override fun shellHeader(backend: String, exit: Int, durationMs: Long, timedOut: Boolean) = text(
        R.string.kernel_shell_header,
        backend,
        exit,
        durationMs,
        if (timedOut) text(R.string.kernel_shell_timeout) else "",
    )

    override fun shellSummary(backend: String, exit: Int) = text(R.string.kernel_shell_summary, backend, exit)

    override fun backendUnavailable() = text(R.string.kernel_backend_unavailable)

    override fun shellBackendLabel(backend: String) =
        if (backend == "Built-in Shell") text(R.string.kernel_local_terminal) else backend
}
