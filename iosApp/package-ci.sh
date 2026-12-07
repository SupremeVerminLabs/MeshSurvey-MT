#!/usr/bin/env bash
set -euo pipefail

out=ios-out
device="$out/device/Build/Products/Release-iphoneos/MeshSurvey.app"
simulator="$out/simulator/Build/Products/Release-iphonesimulator/MeshSurvey.app"
test -x "$device/MeshSurvey"
test -x "$simulator/MeshSurvey"
test ! -e "$device/embedded.mobileprovision"
lipo -verify_arch arm64 "$device/MeshSurvey"
lipo -verify_arch arm64 "$simulator/MeshSurvey"
xcrun vtool -show-build "$device/MeshSurvey" | tee "$out/device-platform.log"
grep -Eq 'platform IOS$' "$out/device-platform.log"
xcrun vtool -show-build "$simulator/MeshSurvey" | tee "$out/simulator-platform.log"
grep -Eq 'platform IOSSIMULATOR$' "$out/simulator-platform.log"

mkdir -p "$out/artifacts"
staging=$(mktemp -d "$out/staging.XXXXXX")
trap 'rm -rf -- "$staging"' EXIT
mkdir -p "$staging/Payload"
staged_app="$staging/Payload/MeshSurvey.app"
ditto "$device" "$staged_app"
# The linker may leave an ad-hoc signature even when Xcode signing is disabled.
if codesign --display "$staged_app" >/dev/null 2>&1; then
    codesign --remove-signature "$staged_app"
fi
artifacts="$(cd "$out/artifacts" && pwd)"
rm -f -- "$artifacts/MeshSurvey-iPhone-unsigned.ipa"
(cd "$staging" && zip -qry "$artifacts/MeshSurvey-iPhone-unsigned.ipa" Payload)
ditto -c -k --keepParent "$simulator" "$artifacts/MeshSurvey-iOS-Simulator.zip"
(cd "$artifacts" && shasum -a 256 *.ipa *.zip | tee SHA256SUMS.txt)
