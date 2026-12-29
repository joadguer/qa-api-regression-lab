#!/usr/bin/env python3
"""Render a Markdown test summary from the JUnit XML and benchmark JSON in target/.

Used by CI to fill the GitHub Actions job summary ($GITHUB_STEP_SUMMARY); also handy locally:
    python3 scripts/ci_summary.py
"""
import json
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent / "target"


def suites():
    files = sorted((ROOT / "karate-reports" / "junit-xml").glob("*.xml"))
    files += [f for f in sorted((ROOT / "surefire-reports").glob("TEST-*.xml"))
              if "RegressionTest" not in f.name]  # Karate scenarios are already listed individually
    for f in files:
        yield ET.parse(f).getroot()


def main():
    lines, tags, total, failed = [], Counter(), 0, 0
    rows = []
    for suite in suites():
        cases = suite.findall("testcase")
        bad = [c for c in cases if c.find("failure") is not None or c.find("error") is not None]
        total, failed = total + len(cases), failed + len(bad)
        for case in cases:
            for prop in case.iter("property"):
                if prop.get("name") == "tags":
                    tags.update(t for t in prop.get("value", "").split(",") if t)
        rows.append(f"| {suite.get('name')} | {len(cases)} | {len(cases) - len(bad)} | {len(bad)} |")
        rows += [f"| &nbsp;&nbsp;❌ `{c.get('name')}` | | | |" for c in bad]

    if total:
        status = "✅ all passed" if failed == 0 else f"❌ {failed} failed"
        lines += [f"## API regression: {total} tests, {status}", "",
                  "| Suite | Tests | Passed | Failed |", "|---|---:|---:|---:|", *rows, ""]
        if tags:
            lines += ["**Scenarios by tag:** " + ", ".join(f"`{t}` {n}" for t, n in sorted(tags.items())), ""]

    bench = ROOT / "benchmark" / "results.json"
    if bench.exists():
        r = json.loads(bench.read_text(encoding="utf-8"))
        lines += [f"## Regression execution benchmark ({r['scenarioCount']} scenarios)", "",
                  "| Workers | Median wall clock (ms) | Samples (ms) |", "|---:|---:|---|",
                  f"| {r['sequentialThreads']} | {r['sequentialWallClockMsMedian']} | {r['sequentialWallClockMsSamples']} |",
                  f"| {r['parallelThreads']} | {r['parallelWallClockMsMedian']} | {r['parallelWallClockMsSamples']} |", "",
                  f"Median speedup **{r['medianSpeedup']}×** (theoretical max {r['theoreticalMaxSpeedup']}×) · "
                  f"Java {r['javaVersion']}, {r['availableProcessors']} CPUs, {r['osName']}. Synthetic local workload.", ""]

    print("\n".join(lines) if lines else "No test output found under target/.")


if __name__ == "__main__":
    main()
