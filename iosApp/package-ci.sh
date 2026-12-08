#!/usr/bin/env bash
set -euo pipefail

out=ios-out

case "${1:-}" in
    device)
        app="$out/device/Build/Products/Release-iphoneos/MeshSurvey.app"
        platform=IOS
        ;;
    simulator)
        app="$out/simulator/Build/Products/Release-iphonesimulator/MeshSurvey.app"
        platform=IOSSIMULATOR
        ;;
    *)
        echo "Usage: $0 device|simulator" >&2
        exit 2
        ;;
esac

binary="$app/MeshSurvey"
test -x "$binary"
xcrun lipo "$binary" -verify_arch arm64
xcrun vtool -show-build "$binary" | tee "$out/$1-platform.log"
grep -Eq "^[[:space:]]*platform[[:space:]]+$platform[[:space:]]*$" "$out/$1-platform.log"

mkdir -p "$out/artifacts/$1"
artifacts="$(cd "$out/artifacts/$1" && pwd)"
if [[ "$1" == device ]]; then
    test ! -e "$app/embedded.mobileprovision"
    staging=$(mktemp -d "$out/staging.XXXXXX")
    trap 'rm -rf -- "$staging"' EXIT
    mkdir "$staging/Payload"
    staged_app="$staging/Payload/MeshSurvey.app"
    ditto "$app" "$staged_app"
    # The linker may leave an ad-hoc signature even when Xcode signing is disabled.
    if codesign --display "$staged_app" >/dev/null 2>&1; then
        codesign --remove-signature "$staged_app"
    fi
    name=MeshSurvey-iPhone-unsigned.ipa
    rm -f -- "$artifacts/$name"
    (cd "$staging" && zip -qry "$artifacts/$name" Payload)
else
    name=MeshSurvey-iOS-Simulator.zip
    ditto -c -k --keepParent "$app" "$artifacts/$name"
fi
(cd "$artifacts" && shasum -a 256 "$name" | tee SHA256SUMS.txt)
