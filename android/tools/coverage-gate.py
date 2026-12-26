#!/usr/bin/env python3
"""Coverage gate over the merged (JVM + instrumented) JaCoCo report.

Every file this repository writes has to be at 100 on all four measures —
instructions, branches, functions and lines — with no exclusions and no ignore
list. There is no baseline to record and nothing to raise: the only ways to
green are to write the test or to delete the code a test cannot reach.

This file used to be coverage-gate.py and kept a record of each file's
covered counts, failing when a figure dropped and again when it rose without
the record following. That record is gone. The name was the last thing still
saying otherwise (Irvan, 2026-12-26: "why do we still have ratchets").

Two figures are printed and both are gated:
  - total, over every measured file including the tests;
  - product-only, with the test files taken out, which is the number a reader
    means by "the code is covered".

    python3 tools/coverage-gate.py                        # the gate
    python3 tools/coverage-gate.py --report path/to/x.xml  # a different report

This reads a report; it does not produce one. The workflow runs the tests and
the JaCoCo report first, then this.
"""

import argparse
import os
import sys
import xml.etree.ElementTree as ET

DEFAULT_REPORT = "app/build/reports/jacoco/jacocoTestReport/jacocoTestReport.xml"

MEASURES = (
    ("INSTRUCTION", "instructions"),
    ("BRANCH", "branches"),
    ("METHOD", "functions"),
    ("LINE", "lines"),
)

PRODUCT_ROOTS = ("app/src/main/java",)


def read_report(path):
    """Missed and covered counts for each measure, per source file and for the whole run."""
    root = ET.parse(path).getroot()
    files = {}
    totals = {label: (0, 0) for _, label in MEASURES}
    seen = set()
    for pkg in root.iter("package"):
        pkg_name = pkg.get("name", "")
        for sf in pkg.iter("sourcefile"):
            counts = {}
            for c in sf:
                kind = c.get("type")
                if kind in dict(MEASURES):
                    counts[kind] = (int(c.get("missed") or 0), int(c.get("covered") or 0))
            key = pkg_name + "/" + sf.get("name")
            per_file = {}
            for kind, label in MEASURES:
                if kind not in counts:
                    continue
                seen.add(label)
                # A file with no instances of a measure carries no counter for it; it is not a
                # file at zero. Only a file that has them and covers none is.
                if sum(counts[kind]) > 0:
                    per_file[label] = counts[kind]
            files[key] = per_file
    for c in root:
        kind = c.get("type")
        if kind in dict(MEASURES):
            totals[dict(MEASURES)[kind]] = (
                int(c.get("missed") or 0),
                int(c.get("covered") or 0),
            )
    return files, totals, seen


def is_product(key):
    """True when that report key is product code, by where the file sits in the tree."""
    pkg, _, name = key.rpartition("/")
    return any(os.path.exists(os.path.join(root, pkg, name)) for root in PRODUCT_ROOTS)


def gate_shortfalls(files, label):
    """Every counter of every file at 100, or the gate fails naming what is missed.

    No baseline, no record to update, nothing to lower: the only ways to green are to write the
    test or to delete the code a test cannot reach.
    """
    short = []
    for name in sorted(files):
        for measure, (missed, covered) in sorted(files[name].items()):
            if missed:
                short.append(f"{name} {measure}: {missed} of {missed + covered} not covered")
    if short:
        print(f"coverage gate FAILED on {label}: not every measure is fully covered")
        for message in short[:40]:
            print("  " + message)
        if len(short) > 40:
            print(f"  ... and {len(short) - 40} more")
        print(
            "All four measures are required at 100 on every file this repository writes: write "
            "the test, or delete the code a test cannot reach."
        )
        return 1
    print(f"coverage gate ok on {label}: every measure is fully covered")
    return 0


def both_figures(files, label):
    """The gate the whole repository must pass, and the product on its own beside it.

    The two come from one report and one pass, so they cannot disagree. The total is the one the
    rule is stated over - every file this repository writes, tests included - and the product
    figure is what says what the app itself leaves unproven.
    """
    product = {n: c for n, c in files.items() if is_product(n)}
    total_ok = gate_shortfalls(files, label + ", tests included")
    product_ok = gate_shortfalls(product, label + ", product only")
    return 0 if total_ok == 0 and product_ok == 0 else 1


def summary(totals):
    return ", ".join(
        f"{totals[label][1]}/{totals[label][0] + totals[label][1]} {label}"
        for _, label in MEASURES
    )


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--report", default=DEFAULT_REPORT)
    args = ap.parse_args()

    if not os.path.exists(args.report):
        print(f"no merged report at {args.report}: the device step produced nothing to check")
        return 1
    files, totals, seen = read_report(args.report)
    missing = [label for _, label in MEASURES if label not in seen]
    if missing:
        print(
            "the report has no " + ", ".join(missing) + " measure: the gate lost part of its scope"
        )
        return 1

    print(f"coverage gate: {summary(totals)}, {len(files)} files")
    return both_figures(files, "the merged report")


if __name__ == "__main__":
    sys.exit(main())
