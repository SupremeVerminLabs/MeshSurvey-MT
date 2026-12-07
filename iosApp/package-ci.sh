#!/usr/bin/env bash
set -euo pipefail

out=ios-out
device="$out/device/Build/Products/Release-iphoneos/MeshSurvey.app"
simulator="$out/simulator/Build/Products/Release-iphonesimulator/MeshSurvey.app"
test -x "$device/MeshSurvey"
test -x "$simulator/MeshSurvey"
lipo -verify_arch arm64 "$device/MeshSurvey"
xcrun vtool -show-build "$device/MeshSurvey" | tee "$out/device-platform.log"
grep -Eq 'platform IOS$' "$out/device-platform.log"
xcrun vtool -show-build "$simulator/MeshSurvey" | tee "$out/simulator-platform.log"
grep -Eq 'platform IOSSIMULATOR$' "$out/simulator-platform.log"

mkdir -p "$out/artifacts" "$out/staging/Payload"
ditto "$device" "$out/staging/Payload/MeshSurvey.app"
artifacts="$(cd "$out/artifacts" && pwd)"
(cd "$out/staging" && zip -qry "$artifacts/MeshSurvey-iPhone-unsigned.ipa" Payload)
ditto -c -k --keepParent "$simulator" "$artifacts/MeshSurvey-iOS-Simulator.zip"
(cd "$artifacts" && shasum -a 256 *.ipa *.zip | tee SHA256SUMS.txt)
