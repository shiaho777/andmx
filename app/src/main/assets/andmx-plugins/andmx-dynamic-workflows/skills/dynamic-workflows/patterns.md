# Workflow patterns

Use a single actor for follow-up questions that share context. Use distinct actors for independent work. Set `max_concurrency` to bound parallel requests.

If a run is interrupted, inspect its status and use ResumeWorkflowRun when available. Starting a fresh run may repeat work. A compile error requires correcting the script before retrying.
