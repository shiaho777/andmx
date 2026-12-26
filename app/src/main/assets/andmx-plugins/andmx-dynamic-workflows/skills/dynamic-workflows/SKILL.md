---
name: dynamic-workflows
description: "Use the AndMX workflow tools for explicit workflow requests when available. If a name is not in the tool list, do not call it."
when_to_use: "Only after you have checked the tool list. If CreateWorkflow is absent, do not call it and do not load this skill in order to launch a run. A single delegation belongs to the Agent tool."
---

# Dynamic workflow tools

AndMX checks workflow scripts on the device. A successful check alone does not confirm execution. Report a launch only when the tool returns a run ID. If a result says NOT executed, explain the reported reason.

Call a tool only when its name is in the tool list. If it is absent, it is not registered in this session. Do not call it. Do not invent a substitute name.

## CreateWorkflow

Pass exactly one source:

- `script` — the script text, inline.
- `saved` — an object `{ "name": "<saved name>" }`, with optional `args` and `scope` (`project` or `global`).
- `path` — a script file. `args` belongs only to this source.

Optional `name` is a display label, not a source. Optional `max_concurrency` is a positive integer. Optional `subagent_model` is a non-empty string.

Do not pass `spec`, `task`, or a bare `name` as the workflow source. A `saved`-only call does not need this skill. A `script` or `path` call does.

## AmendWorkflow

Required `run_id`. Pass at most one of `script` or `path`. Omit both to leave the previous script unchanged. Optional `name`, `max_concurrency` (number or null), and `subagent_model` (string or null). A `script` or `path` call needs this skill. Track the replacement run using the returned ID.

## SaveWorkflow

Required `name` (letters, digits, `.`, `-`, `_`, at most 64 characters), `description`, and `scope` (`project` or `global`). Pass exactly one of `script` or `script_path`. Optional `whenToUse`, `args`, and `run_id`. This skill is required. Saving a script does not start it.

## EvalWorkflowSnippet

Pass exactly one of `code` or `path`. Optional `timeoutMs` is an integer from 1000 to 600000. This skill is required. Check the returned value or diagnostics.

## ListWorkflowRuns

Optional `limit` (integer 1–50, default 20) and `statuses` (`completed`, `errored`, `pending`, `running`, `stopped`). If the runner is unavailable, do not infer that the project is empty.

## GetWorkflowRun

Required `run_id`. Read the current status before reporting progress.

## ResumeWorkflowRun

Required `run_id`. Check the result to confirm the run resumed.

## ResolveWorkflowQuestion

Required `question_id` and `answer`.

## FillWorkflowHole

Required `run_id` and `hole_id`. Pass exactly one of `script` or `path`. This skill is required.

## ListSavedWorkflows

No arguments. Use a returned name and scope with CreateWorkflow to start a saved script.

## Actor tools

`submit_result` takes `result` and, on success, ends the turn. `escalate` takes `question` and optional `context` and returns answer text. Neither starts a workflow. Do not use them from the main session unless they are in the tool list.

Do not use `/expert` in place of these tools.
