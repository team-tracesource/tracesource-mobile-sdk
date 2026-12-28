#!/bin/sh
# Tests the Swift package on this Mac, against the mock server. It needs no simulator.
# Run scripts/build-apple.sh first. Extra arguments go to `swift test`.
set -e
cd "$(dirname "$0")/.."
./gradlew -q --max-workers=3 :mock-server:installDist
log=$(mktemp)
mock-server/build/install/mock-server/bin/mock-server 0 > "$log" &
mock=$!
trap 'kill $mock; rm -f "$log"' EXIT
for _ in $(seq 50); do grep -q 'Token address' "$log" && break; sleep 0.2; done
TRACESOURCE_MOCK=$(sed -n 's|.*\(http://[0-9.:]*\)/api/v1|\1|p' "$log")
export TRACESOURCE_MOCK
swift test "$@"
