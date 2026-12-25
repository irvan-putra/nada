#!/bin/sh
# The coverage gate self-test, run in the same job as the gate it proves.
#
# A gate that cannot go red is not a gate. The ratchet has three ways to fail and this proves each
# one against copies of the real report and baseline, in this job, on this run: a report it cannot
# read, a figure below the record, and a figure above it. Every case must exit non-zero; a case
# that passes fails this step, because a check that cannot turn the run red is not a check.
#
#     sh tools/coverage-gate-selftest.sh [report] [baseline]
set -u
report=${1:-app/build/reports/jacoco/jacocoTestReport/jacocoTestReport.xml}
baseline=${2:-tools/coverage-baseline.json}
work=$(mktemp -d)
failed=0

expect_red() {  # name, report, baseline
	name=$1
	if python3 tools/coverage-ratchet.py --report "$2" --baseline "$3" >"$work/$name.log" 2>&1; then
		echo "::error::self-test $name passed; the ratchet did not notice, so it cannot be trusted to fail"
		tail -20 "$work/$name.log"
		failed=$((failed + 1))
	else
		echo "self-test $name: red as it should be -- $(head -1 "$work/$name.log")"
	fi
}

# 1. A report that is not there. The ratchet must say so, not pass.
expect_red missing-report "$work/absent.xml" "$baseline"

# The other two need the real report and baseline to doctor.
if [ -f "$report" ] && [ -f "$baseline" ]; then
	python3 - "$baseline" "$work" <<'PY'
import json, sys
baseline, work = sys.argv[1], sys.argv[2]
data = json.load(open(baseline))

def bump(delta, out):
    d = json.loads(json.dumps(data))
    for measure in ("lines", "branches"):
        per_file = (d.get("files") or {}).get(measure) or {}
        for key in sorted(per_file):
            per_file[key] = max(0, per_file[key] + delta)
            d["totals"][measure] = d["totals"].get(measure, 0) + delta
            json.dump(d, open(out, "w"), indent=1, sort_keys=True)
            return
    raise SystemExit("no per-file figure to move in " + baseline)

bump(+1, work + "/baseline-high.json")   # a run that covers fewer than the record
bump(-1, work + "/baseline-low.json")    # a run that covers more than the record
PY
	expect_red baseline-above-measurement "$report" "$work/baseline-high.json"
	expect_red baseline-below-measurement "$report" "$work/baseline-low.json"
else
	echo "::error::self-test cannot doctor the baseline: $report or $baseline is missing"
	failed=$((failed + 1))
fi

rm -rf "$work"
if [ "$failed" -ne 0 ]; then
	echo "coverage gate self-test: $failed case(s) did not go red"
	exit 1
fi
echo "coverage gate self-test: every case went red, so the gate can still fail"
