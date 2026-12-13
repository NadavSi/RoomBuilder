package com.roombuilder.app.engine

import com.roombuilder.app.model.BuildPlan

sealed class PlanResult {
    data class Ok(val plan: BuildPlan) : PlanResult()
    /** No template matched and no API key: let the user choose a template. */
    data object NeedsChoice : PlanResult()
    data class Error(val message: String) : PlanResult()
}

/**
 * "Both" mode: offline templates when the idea matches one, Claude for anything else
 * (or when the user explicitly asks for Claude).
 */
object PlanRouter {
    suspend fun generate(
        req: BuildRequest,
        apiKey: String,
        model: String,
        forceClaude: Boolean = false,
        forceTemplateId: String? = null,
    ): PlanResult {
        if (req.idea.isBlank() && forceTemplateId == null) return PlanResult.Error("Describe what you want to build first.")

        forceTemplateId?.let { id ->
            val tpl = Templates.byId(id) ?: return PlanResult.Error("Unknown template")
            return PlanResult.Ok(tpl.build(req))
        }

        val tpl = if (forceClaude) null else Templates.match(req.idea)
        if (tpl != null) return PlanResult.Ok(tpl.build(req))

        if (apiKey.isBlank()) {
            return if (forceClaude) PlanResult.Error("Add your Anthropic API key in Settings to use Claude.")
            else PlanResult.NeedsChoice
        }
        return try {
            PlanResult.Ok(ClaudePlanner(apiKey, model).plan(req))
        } catch (e: Exception) {
            PlanResult.Error(e.message ?: "Couldn't reach Claude. Check your internet connection.")
        }
    }
}
