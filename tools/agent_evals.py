import json
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def evaluate(scenarios, reports):
    cases = {}
    for path in reports:
        for row in ET.parse(path).findall("testcase"):
            name = row.attrib["classname"] + "." + row.attrib["name"]
            if name in cases:
                raise ValueError(f"Duplicate result {name}")
            cases[name] = row
    results = []
    if not scenarios or len(set(s["id"] for s in scenarios)) != len(scenarios):
        raise ValueError("Empty or duplicated scenario list")
    for task in scenarios:
        if not all(task.get(field) for field in ("fixture", "task", "accept", "checks")):
            raise ValueError(f"Incomplete scenario {task['id']}")
        checks = []
        for name in task["checks"]:
            row = cases.get("com.andmx." + name)
            state, ms = "missing", None
            if row is not None:
                state = next((tag for tag in ("failure", "error", "skipped") if row.find(tag) is not None), "passed")
                ms = round(float(row.attrib["time"]) * 1000)
            checks.append(dict(test=name, state=state, ms=ms))
        results.append(dict(id=task["id"], passed=all(c["state"] == "passed" for c in checks),
                            durationMs=sum(c["ms"] or 0 for c in checks), checks=checks))
    return dict(passed=sum(r["passed"] for r in results), total=len(results), scenarios=results)


def workload_metrics(path):
    output = ET.parse(path).findtext("system-out") or ""
    rows = [json.loads(line.removeprefix("ANDMX_WORKLOAD ")) for line in output.splitlines()
            if line.startswith("ANDMX_WORKLOAD ")]
    if len(rows) != 1:
        raise ValueError("Missing or duplicate workload metrics")
    row = rows[0]
    if not row["completed"] or not 0 <= row["cachedTokens"] <= row["inputTokens"] or row["inputTokens"] == 0:
        raise ValueError("Invalid workload result")
    row["cacheHitPercent"] = round(100 * row["cachedTokens"] / row["inputTokens"], 2)
    return row


def report():
    scenarios = json.loads((ROOT / "evals/scenarios.json").read_text())
    result = evaluate(scenarios, (ROOT / "app/build/test-results/testDebugUnitTest").glob("TEST-*.xml"))
    fixture = ROOT / "app/build/test-results/testDebugUnitTest/TEST-com.andmx.agent.AgentWorkloadTest.xml"
    if fixture.exists() and result["passed"] == result["total"]:
        result["screenshotLoop"] = workload_metrics(fixture)
    folder = ROOT / "build/quality"
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "agent-evals.json").write_text(json.dumps(result, indent=2) + "\n")
    lines = [f"### Agent scenarios (offline) {result['passed']}/{result['total']}", "",
             "| Scenario | Checks | Duration (ms) | Result |", "|---|---:|---:|---|"]
    for task in result["scenarios"]:
        bad = ", ".join(c["test"] + " " + c["state"] for c in task["checks"] if c["state"] != "passed")
        lines.append(f"| {task['id']} | {len(task['checks'])} | {task['durationMs']} | {bad or 'passed'} |")
    if "screenshotLoop" in result:
        row = result["screenshotLoop"]
        lines += ["", "### Screenshot loop over local HTTP", "",
                  f"- Completed {row['completed']}, model calls {row['modelCalls']}, tool calls {row['toolCalls']}, "
                  f"approval checks {row['approvalChecks']}, manual interventions {row['manualInterventions']}",
                  f"- Sent {row['images']} images, total request bodies {row['requestBytes']} bytes",
                  f"- First visible token {row['firstTokenUs']} µs, elapsed {row['elapsedUs']} µs, "
                  f"sampled JVM heap high {row['heapSampleMaxBytes']} bytes",
                  f"- Simulated usage only, input {row['inputTokens']}, output {row['outputTokens']}, "
                  f"cache hit {row['cacheHitPercent']}%"]
    (folder / "agent-evals.md").write_text("\n".join(lines) + "\n")
    print("\n".join(lines))
    if result["passed"] != result["total"]:
        raise ValueError("Incomplete or failed Agent scenarios")
    return result


if __name__ == "__main__":
    report()
