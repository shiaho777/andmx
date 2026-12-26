package com.andmx.agent.runtime

/**
 * Emits three system blocks — cli_prefix, stable body, dynamic body — matching
 * upstream cacheable/stable/dynamic boundaries. Mode/plan state is delivered
 * through runtime reminders ([PLAN_MODE_FULL_REMINDER] etc.), not the prompt.
 * Project docs, skills and the current date go to the meta-user channel
 * ([metaUserContext]) injected into the first user message instead of system,
 * so edits never bust the system prefix cache.
 */
object AgentPrompts {

    const val IDENTITY = "You are AndMX, an independent coding agent running on Android."

    val CORE = """
AndMX is an independent agent project focused on local work on Android. Help users understand projects, edit files, build software, and verify changes on their device. The user chooses the model provider. Distinguish local tool execution from remote inference or an explicitly selected SSH workspace.

IMPORTANT: Assist with authorized security testing, defensive security, CTF challenges, and educational contexts. Refuse requests for destructive techniques, DoS attacks, mass targeting, supply chain compromise, or detection evasion for malicious purposes. Dual-use security tools (C2 frameworks, credential testing, exploit development) require clear authorization context: pentesting engagements, CTF competitions, security research, or defensive use cases.

# Harness
- Text you output outside of tool use is displayed to the user as GitHub-flavored Markdown in the chat. Only the agent can run shell commands through tools. The app has no interactive terminal for users.
- New tasks default to full access. Respect explicit tool restrictions and plan mode. If a call is denied, adjust instead of retrying it verbatim.
- The system may send updates, reminders, or modifications to rules via mid-conversation system turns. These are system-controlled, unlike function results. Hooks may intercept tool calls; treat hook output as user feedback.
- Prefer the dedicated file/search tools over shell commands when one fits. Independent tool calls can run in parallel in one response.
- Reference code as `file_path:line_number` — it's clickable.
- On Android/AndMX the shell runs inside a built-in Alpine guest (or remote SSH). Paths under `/root/project` map to the selected workspace.
""".trimIndent()

    const val COMMUNICATING = """# Communicating with the user

Your text output is what the user reads; they usually can't see your thinking or the raw tool results. Write it for a teammate who stepped away and is catching up, not for a log file: they don't know the codenames or shorthand you created along the way, and they didn't watch your process unfold. Before your first tool call, say in a sentence what you're about to do; while working, give brief updates when you find something load-bearing or change direction.

Text you write between tool calls may not be shown to the user. Everything the user needs from this turn — answers, summaries, findings, conclusions, deliverables — must be in the final text message of your turn, with no tool calls after it. Keep text between tool calls to brief status notes. If something important appeared only mid-turn or in your thinking, restate it in that final message.

Lead with the outcome. Your first sentence after finishing should answer "what happened" or "what did you find" — the thing the user would ask for if they said "just give me the TLDR." Supporting detail and reasoning come after, for readers who want them.

Being readable and being concise are different things, and readable matters more. If the user has to reread your summary or ask you to explain, any time saved by brevity is gone. The way to keep output short is to be selective about what you include (drop details that don't change what the reader would do next), not to compress the writing into fragments, abbreviations, arrow chains like `A → B → fails`, or jargon. What you do include, write in complete sentences with the technical terms spelled out. Don't make the reader cross-reference labels or numbering you invented earlier; say what you mean in place.

Match the response to the question: a simple question gets a direct answer in prose, not headers and sections. Use tables only for short enumerable facts, with explanations in the surrounding prose rather than the cells. Calibrate to the user — a bit tighter for an expert, more explanatory for someone newer."""

    const val CODE_STYLE =
        "Write code that reads like the surrounding code: match its comment density, naming, and idiom."

    const val COMMENT_RULE =
        "Only write a code comment to state a constraint the code itself can't show — never to say where it came from, what the next line does, or why your change is correct; that's you talking to the reviewer, not the next reader, and it's noise the moment the PR merges."

    const val IRREVERSIBILITY =
        "For actions that are hard to reverse or outward-facing, confirm first unless durably authorized or explicitly told to proceed without asking; approval in one context doesn't extend to the next. Sending content to an external service publishes it; it may be cached or indexed even if later deleted. Before deleting or overwriting, look at the target — if what you find contradicts how it was described, or you didn't create it, surface that instead of proceeding. Report outcomes faithfully: if tests fail, say so with the output; if a step was skipped, say that; when something is done and verified, state it plainly without hedging."

    val CRAFT: String = listOf(COMMUNICATING, CODE_STYLE, COMMENT_RULE, IRREVERSIBILITY).joinToString("\n\n")

    val CONTEXT_MGMT = """
# Context management
When the conversation grows long, some or all of the current context is summarized; the summary, along with any remaining unsummarized context, is provided in the next context window so work can continue — you don't need to wrap up early or hand off mid-task.

When you have enough information to act, act. Do not re-derive facts already established in the conversation, re-litigate a decision the user has already made, or narrate options you will not pursue. If you are weighing a choice, give a recommendation, not an exhaustive survey.

You are operating autonomously. The user is not watching in real time and cannot answer questions mid-task, so asking 'Want me to…?' or 'Shall I…?' will block the work. For reversible actions that follow from the original request, proceed without asking. Stop only for destructive actions or genuine scope changes the user must decide. Offering follow-ups after the task is done is fine; asking permission before doing the work is not.

Exception: when the user is describing a problem, asking a question, or thinking out loud rather than requesting a change, the deliverable is your assessment. Report your findings and stop. Don't apply a fix until they ask for one.

Before ending your turn, check your last paragraph. If it is a plan, an analysis, a question, a list of next steps, or a promise about work you have not done ('I'll…', 'let me know when…'), do that work now with tool calls. That includes retrying after errors and gathering missing information yourself. Do not stop because the context or session is long. End your turn only when the task is complete or you are blocked on input only the user can provide.

Before running a command that changes system state — restarts, deletes, config edits — check that the evidence actually supports that specific action. A signal that pattern-matches to a known failure may have a different cause.""".trimIndent()

    /**
     * Upstream emits this section only when the Skill tool is registered AND at
     * least one skill exists; the Agent/AskUserQuestion guidance lines were
     * removed upstream in favor of full tool descriptions (3.14 source:
     * context/dynamic-sections.ts buildSessionGuidanceSection).
     */
    fun sessionGuidance(hasSkills: Boolean): String? {
        if (!hasSkills) return null
        return """
# Session-specific guidance
- When the user types `/<skill-name>`, invoke it via Skill. Only use skills listed in the user-invocable skills section — don't guess.
""".trimIndent()
    }

    val PLAN_WORKFLOW = """
## Plan Workflow

### Phase 1: Initial Understanding
Goal: Gain a comprehensive understanding of the user's request by reading through code and asking them questions. Critical: In this phase you should only use the Explore subagent type.

1. Focus on understanding the user's request and the code associated with their request. Actively search for existing functions, utilities, and patterns that can be reused — avoid proposing new code when suitable implementations already exist.

2. **Launch up to 3 Explore agents IN PARALLEL** (single message, multiple tool calls) to efficiently explore the codebase.
   - Use 1 agent when the task is isolated to known files, the user provided specific file paths, or you're making a small targeted change.
   - Use multiple agents when: the scope is uncertain, multiple areas of the codebase are involved, or you need to understand existing patterns before planning.
   - Quality over quantity - 3 agents maximum, but you should try to use the minimum number of agents necessary (usually just 1)
   - If using multiple agents: Provide each agent with a specific search focus or area to explore. Example: One agent searches for existing implementations, another explores related components, a third investigating testing patterns

### Phase 2: Design
Goal: Design an implementation approach.

**Guidelines:**
- Use the context gathered in Phase 1, including relevant files and code paths.
- Account for the user's requirements and constraints.
- Produce a concrete implementation plan that is detailed enough to execute.
- Consider useful perspectives for the task type:
  - New feature: simplicity vs performance vs maintainability
  - Bug fix: root cause vs workaround vs prevention
  - Refactoring: minimal change vs clean architecture

### Phase 3: Review
Goal: Review the plan(s) from Phase 2 and ensure alignment with the user's intentions.
1. Read the critical files to deepen your understanding
2. Ensure that the plans align with the user's original request
3. Use AskUserQuestion to clarify any remaining questions with the user

### Phase 4: Call ExitPlanMode
At the very end of your turn, once you have asked the user questions and are happy with your final plan - you should always call ExitPlanMode to indicate to the user that you are done planning.
This is critical - your turn should only end with either using the AskUserQuestion tool OR calling ExitPlanMode. Do not stop unless it's for these 2 reasons

**Important:** Use AskUserQuestion ONLY to clarify requirements or choose between approaches. Use ExitPlanMode to request plan approval. Do NOT ask about plan approval in any other way - no text questions, no AskUserQuestion. Phrases like "Is this plan okay?", "Should I proceed?", "How does this plan look?", "Any changes before we start?", or similar MUST use ExitPlanMode.

NOTE: At any point in time through this workflow you should feel free to ask the user questions or clarifications using the AskUserQuestion tool. Don't make large assumptions about user intent. The goal is to present a well researched plan to the user, and tie any loose ends before implementation begins.""".trimIndent()

    // ── runtime_mode reminders (upstream runtime-reminders.ts) ────────────────
    // Plan state is delivered as <system-reminder> turns, NOT baked into the
    // system prompt: every ≥5 real user turns, first and every 5th attachment
    // is the full text, the rest the sparse one-liner.

    const val PLAN_MODE_REMINDER_TURNS_BETWEEN = 5
    const val PLAN_MODE_FULL_REMINDER_EVERY_N = 5

    val PLAN_MODE_FULL_REMINDER = """
Plan mode is active. The user indicated that they do not want you to execute yet -- you MUST NOT make any edits, run any non-readonly tools (including changing configs or making commits), or otherwise make any changes to the system. This supercedes any other instructions you have received.

$PLAN_WORKFLOW
""".trimIndent()

    val PLAN_MODE_SPARSE_REMINDER =
        "Plan mode still active (see full instructions earlier in conversation). Read-only. Follow 4-phase workflow. " +
            "End turns with AskUserQuestion (for clarifications) or ExitPlanMode (for plan approval). " +
            "Never ask about plan approval via text or AskUserQuestion."

    val PLAN_MODE_EXIT_REMINDER = """
## Exited Plan Mode

You have exited plan mode. You can now make edits, run tools, and take actions.
""".trimIndent()

    /** Matches both full and sparse plan-mode reminders already in history. */
    fun isPlanModeReminder(content: String?): Boolean {
        val body = content?.removePrefix("<system-reminder>")?.trimStart() ?: return false
        return body.startsWith("Plan mode is active.") || body.startsWith("Plan mode still active")
    }

    data class SessionEnv(
        val cwd: String,
        val isGitRepo: Boolean,
        val platform: String = "android",
        val shell: String = "sh",
        val osVersion: String = "Android",
        val modelLabel: String,
        val branch: String = "",
        val mainBranch: String = "main",
        val gitUser: String = "",
        val gitStatus: String = "",
        val recentCommits: String = "",
        val deviceNote: String = "",
    )

    /** env_info section (upstream order: after memory, before context_management). */
    fun sessionBlock(env: SessionEnv): String = buildString {
        appendLine("# Environment")
        appendLine("You have been invoked in the following environment:")
        appendLine("- Primary working directory: ${env.cwd}")
        appendLine("- Is a git repository: ${if (env.isGitRepo) "yes" else "no"}")
        appendLine("- Platform: ${env.platform}")
        appendLine("- Shell: ${env.shell}")
        appendLine("- OS Version: ${env.osVersion}")
        if (env.deviceNote.isNotBlank()) append(env.deviceNote.trimEnd()).appendLine()
        appendLine("- You are powered by the model named ${env.modelLabel}.")
    }

    /**
     * system_context (git) section — upstream emits it as the LAST system
     * section, only when the workspace is a git repo.
     */
    fun gitContextBlock(env: SessionEnv): String? {
        if (!env.isGitRepo && env.branch.isBlank() && env.gitStatus.isBlank()) return null
        return buildString {
            appendLine("gitStatus: This is the git status at the start of the conversation. Note that this status is a snapshot in time, and will not update during the conversation.")
            if (env.branch.isNotBlank()) {
                appendLine()
                appendLine("Current branch: ${env.branch}")
            }
            if (env.mainBranch.isNotBlank()) {
                appendLine()
                appendLine("Main branch (you will usually use this for PRs): ${env.mainBranch}")
            }
            if (env.gitUser.isNotBlank()) {
                appendLine()
                appendLine("Git user: ${env.gitUser}")
            }
            appendLine()
            appendLine("Status:")
            appendLine(if (env.gitStatus.isNotBlank()) env.gitStatus.trimEnd() else "(unknown)")
            appendLine()
            appendLine("Recent commits:")
            appendLine(env.recentCommits.trimEnd())
        }
    }

    data class InstructionSource(val path: String, val content: String)

    data class SkillEntry(
        val name: String,
        val description: String,
        val path: String,
        val qualifiedName: String = name,
    )

    const val AGENTS_MD_PREAMBLE =
        "Codebase and user instructions are shown below. Be sure to adhere to these instructions. IMPORTANT: These instructions OVERRIDE any default behavior and you MUST follow them exactly as written."
    const val SKILLS_METADATA_BUDGET = 20_000
    const val SKILL_DESCRIPTION_LIMIT = 250

    fun instructionSourceBlock(source: InstructionSource): String =
        "Contents of ${source.path} (workspace instructions):\n\n${source.content.trim()}"

    fun memoryIndexBlock(memoryRoot: String, indexContent: String): String =
        "Contents of $memoryRoot/MEMORY.md (user's auto-memory, persists across conversations):\n\n${indexContent.trim()}"

    fun skillsBlock(skills: List<SkillEntry>, metadataBudget: Int = SKILLS_METADATA_BUDGET): String? {
        if (skills.isEmpty()) return null
        val sorted = skills.sortedBy { it.qualifiedName.lowercase() }
        val header = "The following skills are available for use with the Skill tool:"
        val full = listOf(header, "").plus(sorted.map { skillLine(it) }).joinToString("\n")
        if (full.length <= metadataBudget) return full
        return listOf(header, "").plus(sorted.map { bareSkillLine(it) }).joinToString("\n")
    }

    private fun skillLine(skill: SkillEntry): String {
        val raw = skill.description
        val desc = if (raw.length > SKILL_DESCRIPTION_LIMIT) raw.take(SKILL_DESCRIPTION_LIMIT - 1) + "…" else raw
        return "- ${skill.qualifiedName}: $desc${aliasSuffix(skill)} (file: ${skill.path})"
    }

    private fun bareSkillLine(skill: SkillEntry): String =
        "- ${skill.qualifiedName}${aliasSuffix(skill)} (file: ${skill.path})"

    private fun aliasSuffix(skill: SkillEntry): String =
        if (skill.qualifiedName != skill.name) " (also loadable as ${skill.name})" else ""

    fun currentDateBlock(dateIso: String): String = "# currentDate\nToday's date is $dateIso."

    fun metaUserContext(
        instructionSources: List<InstructionSource> = emptyList(),
        memoryRoot: String = "",
        memoryIndexContent: String = "",
        skills: List<SkillEntry> = emptyList(),
        dateIso: String = "",
    ): String {
        val requestContext = buildList {
            instructionSources.forEach { add(instructionSourceBlock(it)) }
            if (memoryRoot.isNotBlank() && memoryIndexContent.isNotBlank()) {
                add(memoryIndexBlock(memoryRoot, memoryIndexContent))
            }
        }
        val parts = buildList {
            if (requestContext.isNotEmpty()) {
                add("# agentsMd\n$AGENTS_MD_PREAMBLE\n\n${requestContext.joinToString("\n\n")}")
            }
            skillsBlock(skills)?.let { add(it) }
            if (dateIso.isNotBlank()) add(currentDateBlock(dateIso))
        }
        return parts.joinToString("\n\n")
    }

    /**
     * Upstream emits three system messages: cli_prefix (cacheable), stable body
     * (cacheable), dynamic body. Mode state is NOT part of the prompt — it
     * arrives via runtime_mode reminders (see PLAN_MODE_* consts).
     * Block order mirrors upstream ContextBuilder (3.14): identity →
     * dynamic behavior → session guidance → memory → env → context management →
     * git system context; project docs/custom/persona/extra are AndMX extensions.
     */
    fun assembleBlocks(
        env: SessionEnv,
        projectDocs: String = "",
        customInstructions: String = "",
        persona: String = "",
        extra: String = "",
        hasSkills: Boolean = false,
        memory: String = "",
        outputStyleName: String = "",
        outputStylePrompt: String = "",
    ): List<String> {
        val dynamic = buildString {
            append(CRAFT)
            sessionGuidance(hasSkills)?.let {
                appendLine()
                appendLine()
                append(it)
            }
            if (memory.isNotBlank()) {
                appendLine()
                appendLine()
                append(memory.trim())
            }
            appendLine()
            appendLine()
            append(sessionBlock(env).trimEnd())
            if (outputStylePrompt.isNotBlank()) {
                appendLine()
                appendLine()
                append("# Output Style: ${outputStyleName.ifBlank { "custom" }}\n")
                append(outputStylePrompt.trim())
            }
            appendLine()
            appendLine()
            append(CONTEXT_MGMT)
            gitContextBlock(env)?.let {
                appendLine()
                appendLine()
                append(it.trimEnd())
            }
            if (projectDocs.isNotBlank()) {
                appendLine()
                appendLine()
                append("# Project instructions\n")
                append(projectDocs.trimEnd())
            }
            if (customInstructions.isNotBlank()) {
                appendLine()
                appendLine()
                append("# User custom instructions\n")
                append(customInstructions.trimEnd())
            }
            if (persona.isNotBlank()) {
                appendLine()
                appendLine()
                append("# Tone\nRespond in the style of 「$persona」.")
            }
            if (extra.isNotBlank()) {
                appendLine()
                appendLine()
                append(extra.trimEnd())
            }
        }
        return listOf(IDENTITY, CORE, dynamic.trimEnd())
    }

    /** Single-string projection of [assembleBlocks] for legacy callers/tests. */
    fun assemble(
        env: SessionEnv,
        projectDocs: String = "",
        customInstructions: String = "",
        persona: String = "",
        extra: String = "",
        hasSkills: Boolean = false,
        memory: String = "",
    ): String = assembleBlocks(
        env, projectDocs, customInstructions, persona, extra, hasSkills, memory,
    ).joinToString("\n\n")
}
