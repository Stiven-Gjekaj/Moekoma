#!/bin/sh
# Runs the full device suite on the connected emulator or device, with the test server and the live sources.
# It prints the number of tests that passed, that failed, and that did not run. Run it on the release commit before a tag.
set -eu

cd "$(dirname "$0")/.."
results=app/build/outputs/androidTest-results/connected/debug

# The tests of the trackers and of Komga ask the test server at 127.0.0.1:8765 of the device.
log=$(mktemp)
python3 scripts/test-server.py >/dev/null 2>"$log" &
server=$!
trap 'kill $server 2>/dev/null || true; rm -f "$log"' EXIT
# The server ends at once when another program uses the port.
sleep 1
if ! kill -0 $server 2>/dev/null; then
  cat "$log" >&2
  echo "The test server did not start." >&2
  exit 1
fi
adb reverse tcp:8765 tcp:8765 >/dev/null

rm -rf "$results"
status=0
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.live=1 \
  -Pandroid.testInstrumentationRunnerArguments.server=1 || status=$?

python3 -I - "$results" <<'PY'
import glob, sys, xml.etree.ElementTree as E
seen, failed, skipped = set(), set(), set()
for path in glob.glob(sys.argv[1] + "/*.xml"):
    for case in E.parse(path).iter("testcase"):
        name = case.get("classname") + "." + case.get("name")
        seen.add(name)
        fault = case.find("failure") if case.find("failure") is not None else case.find("error")
        # A test whose condition is not true, such as no answer of GitHub, comes as a failure in the file.
        if case.find("skipped") is not None or fault is not None and "AssumptionViolatedException" in (fault.text or "").split("\n")[0]:
            skipped.add(name)
        elif fault is not None:
            failed.add(name)
print(f"{len(seen)} tests, {len(seen - failed - skipped)} passed, {len(failed)} failed, {len(skipped)} skipped")
for name in sorted(failed):
    print("FAILED " + name)
for name in sorted(skipped):
    print("SKIPPED " + name)
# Gradle succeeds when the device goes away before the first test.
if not seen:
    sys.exit("No test ran.")
PY
exit $status
