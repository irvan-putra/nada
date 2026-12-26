#!/bin/sh
# The coverage gate's self-test, run in the same job as the gate it proves.
#
# A gate that cannot go red is not a gate. This proves the gate fails for each
# reason it can fail, against the report this job just produced, and that it
# passes on that same report untouched - a gate that is red for the wrong reason
# is no more trustworthy than one that cannot be red.
#
#     sh tools/coverage-gate-selftest.sh [report]
set -u
report=${1:-app/build/reports/jacoco/jacocoTestReport/jacocoTestReport.xml}
work=$(mktemp -d)
failed=0

expect_red() {  # name, report
	name=$1
	if python3 tools/coverage-gate.py --report "$2" >"$work/$name.log" 2>&1; then
		echo "::error::self-test $name passed; the gate did not notice, so it cannot be trusted to fail"
		tail -20 "$work/$name.log"
		failed=$((failed + 1))
	else
		echo "self-test $name: red as it should be -- $(head -1 "$work/$name.log")"
	fi
}

# 1. A report that is not there. The gate must say so, not pass.
expect_red missing-report "$work/absent.xml"

if [ ! -f "$report" ]; then
	echo "::error::self-test cannot run: there is no report at $report, so the gate proved nothing"
	exit 1
fi

# 2. A report with one covered line taken away: the gate must name that file.
python3 - "$report" "$work/doctored.xml" <<'PY'
import sys
import xml.etree.ElementTree as ET

source, out = sys.argv[1], sys.argv[2]
tree = ET.parse(source)
root = tree.getroot()
changed = False
for pkg in root.iter("package"):
    for sf in pkg.iter("sourcefile"):
        for counter in sf:
            if counter.get("type") == "LINE" and int(counter.get("covered") or 0) > 0:
                counter.set("covered", str(int(counter.get("covered")) - 1))
                counter.set("missed", str(int(counter.get("missed") or 0) + 1))
                changed = True
                break
        if changed:
            break
    if changed:
        break
if not changed:
    sys.exit("no covered line to take away, so this case proves nothing")
tree.write(out, encoding="utf-8", xml_declaration=True)
PY
expect_red one-line-short "$work/doctored.xml"

# 3. The real report, untouched: the gate must pass, or it is red for a reason nobody named.
if python3 tools/coverage-gate.py --report "$report" >"$work/real.log" 2>&1; then
	echo "self-test real-report: green, as the job's own gate is"
else
	echo "::error::self-test real-report failed; the gate is red on the report this job produced"
	tail -20 "$work/real.log"
	failed=$((failed + 1))
fi

if [ "$failed" -ne 0 ]; then
	echo "::error::the coverage gate self-test failed $failed case(s)"
	exit 1
fi
echo "coverage gate self-test: every case behaved"
