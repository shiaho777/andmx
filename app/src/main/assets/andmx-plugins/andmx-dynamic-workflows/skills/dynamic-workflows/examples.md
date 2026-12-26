# Starting a workflow

If CreateWorkflow is not in the tool list, do not call it. Load the skill before submitting a script. For example, to ask a reviewer for a summary, pass this object to CreateWorkflow.

```json
{"script":"const reviewer = agent('reviewer'); return await reviewer.ask('Summarize the latest changes.');"}
```

Use the returned run ID with GetWorkflowRun when available.
