#!/bin/sh
# Builds a small app on the oldest Kotlin we support, with the SDK as a partner gets it.
set -e
cd "$(dirname "$0")/.."
./gradlew -q --max-workers=3 publishKotlinMultiplatformPublicationToBuildRepository publishAndroidPublicationToBuildRepository
[ ! -f local.properties ] || cp local.properties tests/oldest-kotlin/ # where the Android SDK is
./gradlew -q --max-workers=3 -p tests/oldest-kotlin assembleDebug
echo "An app on the oldest Kotlin can use the SDK."
