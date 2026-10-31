package com.jetbrains.acadus.implementation

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.jetbrains.acadus.adapters.kb.AcadusKbMcpClient
import com.jetbrains.acadus.engine.kb.KnowledgeBaseException
import com.jetbrains.acadus.engine.kb.KnowledgeBaseService
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

enum class DraftKind(val wire: String) { EDIT("ideation-edit"), SUGGEST("ideation-suggest") }

/**
 * A proposal for the knowledge base that the plugin drafted from an implementation's summary. A
 * person reads each one, edits or drops it, and only then does [FeedbackService.file] send it.
 */
data class ProposalDraft(
    val kind: DraftKind,
    val ideaId: String,
    /** For a suggestion: the type (question, idea, hypothesis, assumption, or decision). */
    val type: String,
    /** For a suggestion: the title. */
    val label: String,
    /** For an edit: the new statement of the idea. For a suggestion: the statement of the new item. */
    val statement: String,
    val rationale: String
)

data class FiledProposal(val draft: ProposalDraft, val id: String)

/** Drafts proposals from a summary and files confirmed ones through `acadus-kb serve mcp` (`idea_edit`, `idea_suggest`). */
@Service(Service.Level.PROJECT)
class FeedbackService(private val project: Project) {

    /**
     * What changed becomes one `ideation-edit` when the agent proposed a new statement (the rationale
     * lists the assumptions that changed and the deviations). Without a new statement, each changed
     * assumption becomes an `ideation-suggest` of type `assumption`. Each thing that was hard becomes an
     * `ideation-suggest` of type `question`. Nothing is filed here.
     */
    fun draft(plan: Plan, summary: ImplementationSummary): List<ProposalDraft> {
        val drafts = mutableListOf<ProposalDraft>()
        val implemented = "Implementing plan ${plan.id} for ${plan.idea.short}"
        if (summary.revisedStatement.isNotBlank()) {
            val why = buildList {
                add("$implemented changed what we know.")
                summary.assumptionsChanged.forEach { add("Assumption changed: $it") }
                summary.deviations.forEach { add("Deviation from the plan: $it") }
            }.joinToString(" ")
            drafts += ProposalDraft(DraftKind.EDIT, plan.idea.idea, "", "", summary.revisedStatement, why)
        } else {
            summary.assumptionsChanged.forEach { a ->
                drafts += ProposalDraft(
                    DraftKind.SUGGEST, plan.idea.idea, "assumption", shorten(a, 80), a,
                    "$implemented showed this assumption differs from what the idea took for granted."
                )
            }
        }
        summary.hard.forEach { h ->
            drafts += ProposalDraft(
                DraftKind.SUGGEST, plan.idea.idea, "question", shorten(h, 80), h,
                "$implemented found this hard; it may be worth recording as an open question."
            )
        }
        return drafts
    }

    /**
     * Files [drafts] (the ones a person confirmed) and returns the proposal ids acadus-kb gave. A
     * draft acadus-kb says it did not file (a duplicate of a dropped one) has no id and is left out.
     */
    fun file(drafts: List<ProposalDraft>): List<FiledProposal> {
        if (drafts.isEmpty()) return emptyList()
        return KnowledgeBaseService.getInstance(project).withMcp { client ->
            drafts.mapNotNull { d ->
                val answer = try {
                    when (d.kind) {
                        DraftKind.EDIT -> client.callTool("idea_edit", buildJsonObject {
                            put("idea_id", d.ideaId); put("statement", d.statement); put("rationale", d.rationale)
                        })
                        DraftKind.SUGGEST -> client.callTool("idea_suggest", buildJsonObject {
                            put("type", d.type.ifBlank { "question" }); put("label", d.label); put("statement", d.statement); put("rationale", d.rationale)
                        })
                    }
                } catch (e: AcadusKbMcpClient.McpException) {
                    throw KnowledgeBaseException("Filing the proposal '${d.label.ifBlank { d.ideaId }}' failed: ${e.message}")
                }
                val id = (answer["proposal"] as? JsonPrimitive)?.contentOrNull
                val filed = (answer["filed"] as? JsonPrimitive)?.contentOrNull != "false"
                if (id != null && filed) FiledProposal(d, id) else null
            }
        }
    }

    private fun shorten(text: String, max: Int): String {
        val line = text.lines().first().trim()
        return if (line.length <= max) line else line.take(max - 1).trimEnd() + "..."
    }

    companion object {
        fun getInstance(project: Project): FeedbackService = project.service()
    }
}
