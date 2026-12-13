package app.briefready.core

/**
 * The brief, spec and question documents built on the phone from the project itself. Used for
 * previews (nothing is stored on the server) and when the server is older than this app.
 * The checklist, proposal and history need the server, so they stay empty here.
 */
object LocalDocuments {
    fun build(p: ProjectView): ProjectDocuments {
        val byStatus = p.requirements.groupBy { it.status }
        fun reqs(list: List<Requirement>?) = list.orEmpty().joinToString("\n") { r ->
            "- **${r.title}**" + (if (r.description.isNotBlank()) ": ${r.description}" else "")
        }
        val open = p.questions.filter { it.isOpen }
        val questions = open.mapIndexed { i, q -> "${i + 1}. ${q.question}" }.joinToString("\n")

        val brief = buildString {
            appendLine("# ${p.name}"); appendLine()
            if (p.summary.isNotBlank()) { appendLine("## Overview"); appendLine(p.summary); appendLine() }
            RequirementStatus.entries.forEach { s ->
                val list = byStatus[s] ?: return@forEach
                appendLine("## ${s.wire.replaceFirstChar { it.uppercase() }}"); appendLine(reqs(list)); appendLine()
            }
            if (open.isNotEmpty()) { appendLine("## Open questions"); appendLine(questions) }
        }.trim()
        val spec = buildString {
            appendLine("# ${p.name}: requirements"); appendLine()
            p.requirements.groupBy { it.category.ifBlank { "General" } }.forEach { (c, list) ->
                appendLine("## $c"); appendLine(reqs(list)); appendLine()
            }
        }.trim()
        val summary = "# ${p.name}\n\n${p.summary.ifBlank { "No summary yet." }}\n\n" +
            "${p.requirements.size} requirements, ${open.size} open questions."
        val asks = "# Questions for ${p.name}\n\n" + questions.ifBlank { "No open questions." }
        val request = "# Client request\n\n${p.requestText}"

        fun doc(title: String, md: String) = DocumentText(title, md, plain(md))
        fun ex(scope: String, title: String, md: String) = ExportDoc(scope, title, md, plain(md))
        return ProjectDocuments(
            exports = listOf(
                ex("complete_brief", "${p.name} brief", brief),
                ex("complete_srs", "${p.name} requirements", spec),
                ex("clarification_questions", "${p.name} questions", asks),
                ex("project_summary", "${p.name} summary", summary),
                ex("client_request", "${p.name} client request", request),
            ),
            brief = doc("${p.name} brief", brief),
            spec = doc("${p.name} requirements", spec),
            summary = doc("${p.name} summary", summary),
        )
    }

    private fun plain(md: String) = md.lines().joinToString("\n") {
        it.replace(Regex("^#+\\s*"), "").replace("**", "")
    }
}
