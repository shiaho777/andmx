import argparse
from collections import Counter
import json
import os
from pathlib import Path
import re
import subprocess
import xml.etree.ElementTree as ET

from device_tests import test_inventory
from verify_release import ROOT, require, versions


def translation_keys():
    def keys(locale):
        return {node.get("name") for path in (ROOT / "app/src/main/res" / locale).glob("*.xml")
                for node in ET.parse(path).getroot().findall("string") if node.get("name", "").startswith("str_")}
    default, english = keys("values"), keys("values-en")
    require(default and default == english, f"Unpaired AppStrings keys: {sorted(default ^ english)}")
    return default


def lint_counts(report, limits, translations=()):
    warnings = Counter()
    seen_updates = set()
    for issue in ET.parse(report).getroot():
        require(issue.get("severity") not in {"Error", "Fatal"}, f"Lint error: {issue.get('message')}")
        if issue.get("severity") == "Warning":
            rule = issue.attrib["id"]
            if rule in {"AndroidGradlePluginVersion", "NewerVersionAvailable"}:
                location = issue.find("location")
                message = issue.get("message", "")
                update = re.fullmatch(r"A newer version of (\S+) than (\S+) is available: \S+", message)
                if update and location is not None:
                    path = Path(location.get("file", ""))
                    if rule == "NewerVersionAvailable":
                        declaration = "/".join(path.parts[-2:])
                        rule = f"{rule}:{declaration}:{update[1]}:{update[2]}"
                    elif path.match("gradle/wrapper/gradle-wrapper.properties" if update[1] == "Gradle"
                                    else "gradle/libs.versions.toml"):
                        rule = f"{rule}:{update[1]}:{update[2]}"
                    key = (rule, path, location.get("line"), location.get("column"), message)
                    if key in seen_updates:
                        continue
                    seen_updates.add(key)
            if rule == "UnusedResources":
                match = re.search(r"R\.string\.(str_\w+)\b", issue.get("message", ""))
                if match and match[1] in translations:
                    rule = "AppStrings"
            warnings[rule] += 1
    over = {key: count for key, count in warnings.items() if key != "AppStrings" and count > limits.get(key, 0)}
    require(not over, f"Lint warning limits exceeded: {over}")
    return warnings


def check_schema():
    directory = ROOT / "app/schemas/com.andmx.data.AndmxDatabase"
    source = (ROOT / "app/src/main/java/com/andmx/data/AndmxDatabase.kt").read_text()
    current = int(re.search(r"\bversion\s*=\s*(\d+)", source)[1])
    files = sorted(int(p.stem) for p in directory.glob("*.json"))
    require(files == list(range(25, current + 1)), f"Expected Room snapshots 25 through {current}")
    for version in files:
        db = json.loads((directory / f"{version}.json").read_text())["database"]
        require(db["version"] == version and db["entities"], f"Invalid schema {version}")
    return current


def check_history(base):
    def git(*args):
        return subprocess.check_output(["git", *args], cwd=ROOT, text=True)
    require(re.fullmatch("[a-f0-9]{40}", base), "Expected base commit")
    changes = git("diff", "--name-only", "--diff-filter=MDTR", base, "HEAD", "--", "app/schemas")
    require(not changes, f"Do not rewrite Room history: {changes}")
    path = "release/versions.properties"
    if git("ls-tree", base, "--", path):
        previous = git("show", f"{base}:{path}").splitlines()
        require((ROOT / path).read_text().splitlines()[:len(previous)] == previous,
                "Version history must be append-only")


def jvm_report():
    modules = {"app": ROOT / "app/build/test-results/testDebugUnitTest"}
    for name in ("agent", "llm", "diff", "model"):
        modules[name] = ROOT / f"core/{name}/build/test-results/test"
    tests = {}
    required = {"com.andmx.data.StageOneTest.upgradePublishedAndDevelopmentSchemas",
                "com.andmx.data.AndmxMigrationTest.productionMigrationRegistrationPreservesVersionOneRows"}
    for name, directory in modules.items():
        count = 0
        for path in directory.glob("TEST-*.xml"):
            suite = ET.parse(path).getroot()
            require(all(int(suite.attrib[k]) == 0 for k in ("failures", "errors", "skipped")),
                    f"Failed or skipped tests in {path}")
            for case in suite.findall("testcase"):
                required.discard(case.attrib["classname"] + "." + case.attrib["name"])
                count += 1
        require(count, f"No tests for {name}")
        tests[name] = count
    require(not required, f"Missing Room migration tests: {required}")
    warnings = lint_counts(ROOT / "app/build/reports/lint-results-debug.xml",
                           json.loads((ROOT / "config/lint-limits.json").read_text()), translation_keys())
    return {"passed": sum(tests.values()), "modules": tests, "lintErrors": 0,
            "lintWarnings": sum(warnings.values()), "warningsByRule": warnings}


def history_metrics(path):
    output = ET.parse(path).findtext("system-out") or ""
    row = re.search(r"^AndMXBenchmark p50/p95\(us\) (.+)$", output, re.MULTILINE)
    require(row, "Missing history benchmark output")
    data = dict(re.findall(r"(\w+)=(\d+(?:/\d+)?)", row[1]))
    require(data.get("rows") == "100000" and "backfillMs" in data, "Incomplete search benchmark")
    result = {"rows": int(data["rows"]), "backfillMs": int(data["backfillMs"])}
    for key in ("history", "page", "missScan", "missIndex", "hitScan", "hitIndex"):
        require(key in data and "/" in data[key], f"Missing percentiles for {key}")
        p50, p95 = map(int, data[key].split("/"))
        require(0 < p50 <= p95, f"Invalid percentiles for {key}")
        result[key] = {"p50Us": p50, "p95Us": p95}
    return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--base")
    parser.add_argument("--jvm", action="store_true")
    args = parser.parse_args()
    if args.base and args.base != "0" * 40:
        check_history(args.base)
    name, code = versions()[-1]
    result = {"version": name, "code": int(code), "schema": check_schema(), "instrumentationInventory": test_inventory()}
    lines = [f"### AndMX {name} ({code})", f"- Room snapshots 25 → {result['schema']}",
             "- Device inventory: " + ", ".join(f"{key} {n}" for key, n in result["instrumentationInventory"].items())]
    if args.jvm:
        result.update(jvm_report())
        lines += [f"- JVM: {result['passed']} passed, no skipped tests (including both Room migration paths)",
                  f"- Lint: 0 errors, {result['lintWarnings']} warnings within per-rule limits",
                  f"- Includes {result['warningsByRule']['AppStrings']} dynamically loaded bilingual strings"]
        if os.environ.get("ANDMX_BENCHMARK") == "1":
            metrics = history_metrics(ROOT / "app/build/test-results/testDebugUnitTest/TEST-com.andmx.data.HistorySearchTest.xml")
            result["historyBenchmark"] = metrics
            lines += ["", "### Room P50 / P95 (ms)", "",
                      f"Indexed {metrics['rows']} messages in {metrics['backfillMs']} ms.", "",
                      "| Scenario | Original | Current |", "|---|---:|---:|"]
            for label, original, current in (("History", "history", "page"), ("Miss", "missScan", "missIndex"),
                                             ("Dense hit", "hitScan", "hitIndex")):
                values = [f"{metrics[k]['p50Us']/1000:.3f} / {metrics[k]['p95Us']/1000:.3f}" for k in (original, current)]
                lines.append(f"| {label} | {values[0]} | {values[1]} |")
    folder = ROOT / "build/quality"
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "quality.json").write_text(json.dumps(result, indent=2, sort_keys=True) + "\n")
    (folder / "quality.md").write_text("\n".join(lines) + "\n")
    print("\n".join(lines))


if __name__ == "__main__":
    main()
