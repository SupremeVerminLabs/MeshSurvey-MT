#!/usr/bin/env bash
set -euo pipefail

bundle=com.supremeverminlabs.meshsurvey.ios.experimental
app=ios-out/simulator/Build/Products/Release-iphonesimulator/MeshSurvey.app
device=${IOS_SIMULATOR_UDID:?Select an iOS simulator before running this check}

xcrun simctl install "$device" "$app"
xcrun simctl status_bar "$device" override --time "9:41" --dataNetwork wifi --wifiMode active --wifiBars 3 --batteryState unplugged --batteryLevel 100
process=$(xcrun simctl launch "$device" "$bundle" | tee /dev/stderr)
container=$(xcrun simctl get_app_container "$device" "$bundle" data)
db="$container/Library/Application Support/meshsurvey.db"
for attempt in {1..25}; do
    if [[ -f "$db" ]] && [[ $(sqlite3 "$db" "SELECT value FROM kv WHERE key='rx_only'" 2>/dev/null) == 1 ]]; then
        break
    fi
    sleep 1
done
test "$(sqlite3 "$db" "SELECT value FROM kv WHERE key='rx_only'")" = 1
test "$(sqlite3 "$db" 'PRAGMA integrity_check')" = ok
# The same process should still be running after creating and opening its database.
test "$(xcrun simctl launch "$device" "$bundle" | tee /dev/stderr)" = "$process"
xcrun simctl io "$device" screenshot ios-out/simulator-setup.png
