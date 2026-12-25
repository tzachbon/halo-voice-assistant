#!/bin/bash
# Changed for Halo from Mobile Dive (Apache 2.0). See ios/NOTICE.
set -euo pipefail
cd "$(dirname "$0")/../.."
work=$(mktemp -d "${TMPDIR:-/tmp}/flight-policy.XXXXXX")
trap 'rm -r "$work"' EXIT
cp iOS/App/KeyboardLayouts.json "$work/"
swiftc -parse-as-library iOS/App/{LaunchName,Channel,PilotAction,TypingLayout,FlightPolicy}.swift Tests/Flight/Policy.swift -o "$work/check"
"$work/check"
swiftc -parse-as-library iOS/App/{LaunchName,Channel,TypingLayout,FlightPolicy,PhoneMove}.swift Tests/Flight/Moves.swift -o "$work/moves"
"$work/moves"
sed -n '/^enum SoloPhase /p' iOS/App/Consent.swift > "$work/Phase.swift"
swiftc -swift-version 5 -parse-as-library \
    iOS/App/{StartAction,CallControl,StartGate}.swift "$work/Phase.swift" Tests/Flight/Control.swift -o "$work/controls"
"$work/controls"
# Build 23 crashed on every notification tap. The async form of this callback
# finishes off the main thread, and iOS ends an app that does that.
if grep -A2 'didReceive response' iOS/App/SessionNotices.swift | grep -q async; then
    echo 'Answer notification taps with a completion handler on the main thread' >&2; exit 1
fi
