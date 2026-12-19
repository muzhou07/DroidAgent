package com.muzhou.droidagent.agent.tool

import com.muzhou.droidagent.agent.AgentEvent
import com.muzhou.droidagent.agent.AgentMode
import com.muzhou.droidagent.agent.ReasoningEffort
import com.muzhou.droidagent.agent.TodoItem
import com.muzhou.droidagent.agent.util.oneLine
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull

class WebSearchTool : AgentTool {
    override val name = "web_search"
    override val description =
        "Search the internet and return titles, URLs, and short snippets. Extract 2-5 keywords from the conversation " +
            "(subject, product, version, error code), then compose a short query from those keywords yourself. " +
            "Never paste the user's message, paragraphs, or page text into the query; use web_fetch to read a page in depth. " +
            "Search operators such as quoted phrases, site:, and filetype: are passed through unchanged."
    override val parameters = Schemas.objectSchema(
        mapOf(
            "query" to Schemas.string("Short keyword query you composed from the conversation (2-5 terms, subject first)"),
            "max_results" to Schemas.integer("Maximum number of results", 5),
        ),
        required = listOf("query"),
    )

    override fun summarize(arguments: JsonObject): String =
        "Search ${arguments.optionalString("query").orEmpty()}"

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val query = arguments.stringArg("query")
        val max = arguments.intArg("max_results", 5).coerceIn(1, 10)
        return try {
            ToolResult(ctx.web.search(query, max, ctx.settings.tavilyApiKey))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            ToolResult("Search failed: ${e.message}", isError = true)
        }
    }
}

class WebFetchTool : AgentTool {
    override val name = "web_fetch"
    override val description = "Fetch a web page and extract its readable body text, for reading docs, articles, or search result pages. Lower max_chars when you only need a section."
    override val parameters = Schemas.objectSchema(
        mapOf(
            "url" to Schemas.string("http/https URL to fetch"),
            "max_chars" to Schemas.integer("Maximum number of characters to return", 12000),
        ),
        required = listOf("url"),
    )

    override fun summarize(arguments: JsonObject): String =
        "Fetch ${arguments.optionalString("url").orEmpty()}"

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val url = arguments.stringArg("url")
        val maxChars = arguments.intArg("max_chars", 12000).coerceIn(1000, 200_000)
        return try {
            ToolResult(ctx.web.fetch(url, maxChars))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            ToolResult("Fetch failed: ${e.message}", isError = true)
        }
    }
}

class TodoWriteTool : AgentTool {
    override val name = "todo_write"
    override val description =
        "For tasks with two or more steps, call this first and again after each step or plan change. Pass the complete latest list, which replaces the previous one."
    override val parameters = Schemas.objectSchema(
        mapOf("items" to Schemas.array("Todo list", Schemas.todoItem())),
        required = listOf("items"),
    )

    override fun summarize(arguments: JsonObject): String = "Update todo list"

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val raw = arguments["items"] as? JsonArray ?: throw ToolException("Missing items array")
        val items = raw.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val content = (obj["content"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val status = (obj["status"] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                ?: "pending"
            TodoItem(content.trim(), status.takeIf { it in setOf("pending", "in_progress", "completed") } ?: "pending")
        }
        ctx.session.todos.clear()
        ctx.session.todos.addAll(items)
        ctx.events(AgentEvent.TodoUpdated(items.toList()))
        if (items.isEmpty()) return ToolResult("Todo list cleared.")
        val text = buildString {
            append("Todo list updated:\n")
            items.forEach { item ->
                val mark = when (item.status) {
                    "completed" -> "[x]"
                    "in_progress" -> "[~]"
                    else -> "[ ]"
                }
                append(mark).append(' ').append(item.content).append('\n')
            }
        }
        return ToolResult(text, summary = "Todos ${items.count { it.status == "completed" }}/${items.size}")
    }
}

class TaskTool(
    private val targets: List<SubagentTarget> = emptyList(),
    private val generalModels: List<String> = emptyList(),
    private val allowModeSelection: Boolean = false,
) : AgentTool {
    override val name = "task"
    override val description: String = buildString {
        append(
            "Start a subagent to handle an independent subtask (code exploration, batch analysis, etc.). " +
                "It uses its own context and returns a result summary. Use it for subtasks that can run in parallel " +
                "or carry a lot of context; do not use it in place of simple file reads.",
        )
        if (targets.isNotEmpty()) {
            append(" Compare the task with the listed specialties. Always choose the best matching specialist by exact name if one fits. Otherwise omit subagent to use the general agent.")
            append(" Available custom subagents:")
            targets.forEach { target ->
                append("\n- ")
                    .append(target.name)
                    .append(": ")
                    .append(target.description.oneLine(200))
            }
        }
    }

    override val parameters: JsonObject = Schemas.objectSchema(
        buildMap {
            put("description", Schemas.string("Short task title (3-8 words)"))
            put("prompt", Schemas.string("Full task instructions for the subagent, including background, goals, and expected output"))
            put(
                "reasoning_effort",
                Schemas.string(
                    "Choose effort based on complexity. Prefer low for simple tasks. " +
                        "Omit to inherit your current effort. Fixed user settings take precedence.",
                    enum = ReasoningEffort.entries.map { it.apiValue },
                ),
            )
            if (generalModels.isNotEmpty()) {
                put(
                    "general_model",
                    Schemas.string(
                        "For the general agent only, choose a suitable text model for this task. " +
                            "Prefer economical models for simple tasks. Omit to keep the caller model.",
                        enum = generalModels,
                    ),
                )
            }
            if (allowModeSelection) {
                put(
                    "mode",
                    Schemas.string(
                        "For subagents whose mode is chosen by the caller, use plan for read-only investigation " +
                            "or action for implementation. Omit to inherit your mode. Fixed user settings take precedence.",
                        enum = AgentMode.entries.map { it.apiValue },
                    ),
                )
            }
            if (targets.isNotEmpty()) {
                put(
                    "subagent",
                    Schemas.string(
                        "Exact name of the custom subagent to use; omit for the built-in general subagent",
                        enum = targets.map { it.name },
                    ),
                )
            }
        },
        required = listOf("description", "prompt"),
    )

    override fun summarize(arguments: JsonObject): String =
        "Subagent ${arguments.optionalString("description").orEmpty()}"

    override suspend fun execute(arguments: JsonObject, ctx: ToolContext): ToolResult {
        val description = arguments.stringArg("description")
        val prompt = arguments.stringArg("prompt")
        val target = arguments.optionalString("subagent")?.trim()?.takeIf { it.isNotBlank() }
        if (ctx.session.depth >= 2) {
            return ToolResult("Subagent nesting limit reached (2 levels). Complete this task directly.", isError = true)
        }
        if (target != null && targets.none { it.name == target }) {
            return ToolResult(
                "Unknown subagent: $target. Omit subagent to use the built-in general subagent.",
                isError = true,
                summary = "Subagent unavailable",
            )
        }
        val generalModel = if (target == null && generalModels.isNotEmpty()) {
            arguments.optionalString("general_model")?.also {
                if (it !in generalModels) return ToolResult("Unknown general_model. Choose a listed model.", isError = true)
            }
        } else null
        val effort = arguments.optionalString("reasoning_effort")?.let { value ->
            ReasoningEffort.entries.firstOrNull { it.apiValue == value.trim().lowercase() }
                ?: return ToolResult("Invalid reasoning_effort. Use none, low, high or max.", isError = true)
        }
        val mode = if (allowModeSelection && ctx.settings.agentMode == AgentMode.ACTION) {
            arguments.optionalString("mode")?.let { value ->
                AgentMode.entries.firstOrNull { it.apiValue == value.trim().lowercase() }
                    ?: return ToolResult("Invalid mode. Use plan or action.", isError = true)
            }
        } else {
            null
        }
        val runner = ctx.subAgentRunner
            ?: return ToolResult("Subagents are not enabled in this environment.", isError = true)
        return try {
            val result = runner(
                SubAgentRequest(
                    target = target,
                    description = description,
                    prompt = prompt,
                    depth = ctx.session.depth + 1,
                    reasoningEffort = effort,
                    generalModel = generalModel,
                    mode = mode,
                ),
            )
            val runInfo = result.runInfo
            val outcome = if (result.isError) "failed" else "finished"
            ToolResult(
                content = "Subagent \"${runInfo.agentName}\" (${runInfo.modelLabel}) $outcome \"$description\":\n\n" +
                    result.content.take(60_000),
                isError = result.isError,
                subagentRun = runInfo,
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            ToolResult(
                "Subagent failed: ${e.message ?: e.javaClass.simpleName}",
                isError = true,
                summary = "Subagent failed",
            )
        }
    }
}
