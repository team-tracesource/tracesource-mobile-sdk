#!/bin/sh
# Notices breaking changes in the public Swift API. Run scripts/build-apple.sh first.
# It reads the Mac build, so it does not see TraceSightView and AVCameraSource, which are only on iPhone.
#   scripts/check-swift-api.sh           compare with swift/api
#   scripts/check-swift-api.sh --update  accept the API as it is now
set -e
cd "$(dirname "$0")/.."
swift build --product TraceSourceSchedulingUI
swift build --product TraceSightUI
swift build --target TraceSourceHelpUI
built=$(swift build --show-bin-path)
kit=apple/build/XCFrameworks/release/TraceSourceKit.xcframework/macos-arm64
now=$(mktemp -d)
trap 'rm -rf "$now"' EXIT
broken=0
for module in TraceSourceCore TraceSourceUI TraceSourceScheduling TraceSourceSchedulingUI TraceSight TraceSightUI TraceSourceHelp TraceSourceHelpUI; do
    xcrun swift-api-digester -dump-sdk -module "$module" -o "$now/$module.json" \
        -sdk "$(xcrun --sdk macosx --show-sdk-path)" -target arm64-apple-macosx13.0 \
        -I "$built/Modules" -F "$kit" -avoid-location -avoid-tool-args
    if [ "$1" = "--update" ]; then
        mkdir -p swift/api && cp "$now/$module.json" "swift/api/$module.json"
        continue
    fi
    changes=$(xcrun swift-api-digester -diagnose-sdk -print-module \
        -input-paths "swift/api/$module.json" -input-paths "$now/$module.json" 2>&1 | grep -v '^/\*.*\*/$' | grep . || true)
    if [ -n "$changes" ]; then
        echo "$changes"
        broken=1
    fi
done
[ "$1" = "--update" ] || [ $broken -eq 1 ] || echo "The Swift API has no breaking change."
exit $broken
