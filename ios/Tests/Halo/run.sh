#!/bin/bash
# Halo's own checks. No phone, no network. Also run against broken rules, where they have to fail.
set -euo pipefail
cd "$(dirname "$0")/../.."
work=$(mktemp -d "${TMPDIR:-/tmp}/halo-checks.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
rules=iOS/App/Halo/ButtonWords.swift cases=../shared/cases/critical.json
# Built like the app, because the checks also measure how long the rules take.
swiftc -O -swift-version 5 -parse-as-library "$rules" Tests/Halo/Words.swift -o "$work/words"
"$work/words" "$cases"
sed -E 's/^    static func (of|slides|writes|money|sends|grants|hidden|numbered)\(_ (label|text|typed|name): String\) -> Bool \{/    static func \1(_ \2: String) -> Bool { false }; static func unused_\1(_ \2: String) -> Bool {/' "$rules" > "$work/Never.swift"
if cmp -s "$rules" "$work/Never.swift"; then echo "Nothing was broken in $rules" >&2; exit 1; fi
swiftc -O -swift-version 5 -parse-as-library "$work/Never.swift" Tests/Halo/Words.swift -o "$work/never"
if "$work/never" "$cases" > "$work/log" 2>&1; then echo "The checks did not notice rules that never find anything" >&2; exit 1; fi
echo "With broken rules: $(tail -1 "$work/log")"
