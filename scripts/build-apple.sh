#!/bin/sh
# Builds the one Kotlin binary the Swift package uses.
set -e
cd "$(dirname "$0")/.."
./gradlew :apple:assembleTraceSourceKitReleaseXCFramework "$@"
