package com.roombuilder.app.engine

import com.roombuilder.app.model.BuildPlan

sealed class PlanResult {
    /** [note]: how it was planned, when that's worth saying (Athena was down, so the API key was used). */
    data class Ok(val plan: BuildPlan, val note: String? = null) : PlanResult()
    /** No template matched and no API key: let the user choose a template. */
    data object NeedsChoice : PlanResult()
    data class Error(val message: String) : PlanResult()
}

/**
 * "Both" mode: offline templates when the idea matches one, Claude for anything else
 * (or when the user explicitly asks for Claude). Claude goes through Athena on the user's
 * subscription when this phone is paired with it, and through the API key when it isn't or
 * when Athena can't be reached.
 */
object PlanRouter {
    suspend fun generate(
        req: BuildRequest,
        apiKey: String,
        model: String,
        forceClaude: Boolean = false,
        forceTemplateId: String? = null,
        athenaUrl: String = "",
        athenaToken: String = "",
        /** Think longer over it (through Athena). */
        careful: Boolean = false,
        onStatus: (String) -> Unit = {},
    ): PlanResult {
        if (req.idea.isBlank() && forceTemplateId == null) return PlanResult.Error("Describe what you want to build first.")

        forceTemplateId?.let { id ->
            val tpl = Templates.byId(id) ?: return PlanResult.Error("Unknown template")
            return PlanResult.Ok(tpl.build(req))
        }

        // a change to a plan is Claude's: the templates only build from scratch
        val tpl = if (forceClaude || req.previous != null) null else Templates.match(req.idea)
        if (tpl != null) return PlanResult.Ok(tpl.build(req))

        val paired = athenaUrl.isNotBlank() && athenaToken.isNotBlank()
        if (!paired && apiKey.isBlank()) {
            return if (forceClaude) PlanResult.Error("Pair with Athena or add your Anthropic API key in Settings to use Claude.")
            else PlanResult.NeedsChoice
        }
        var note: String? = null
        if (paired) {
            try {
                return PlanResult.Ok(AthenaPlanner(athenaUrl, athenaToken, model, if (careful) "high" else "medium").plan(req, onStatus))
            } catch (e: AthenaUnavailable) {
                if (apiKey.isBlank()) return PlanResult.Error("${e.message} Add an API key in Settings to plan without Athena.")
                note = "Athena couldn't plan it (${e.message?.trimEnd('.')}), so your API key was used."
                onStatus("Athena isn't available – using your API key…")
            } catch (e: Exception) {
                return PlanResult.Error(e.message ?: "Athena's plan couldn't be read.")
            }
        }
        return try {
            val plan = ClaudePlanner(apiKey, model).plan(req) { chars -> onStatus("Claude is drawing up the plan… ${chars / 1024} KB") }
            PlanResult.Ok(plan, note)
        } catch (e: Exception) {
            PlanResult.Error(e.message ?: "Couldn't reach Claude. Check your internet connection.")
        }
    }
}
