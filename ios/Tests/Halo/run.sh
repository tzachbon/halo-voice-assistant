#!/bin/bash
# Halo's own checks. No phone, no network. Also run against broken rules, where they have to fail.
set -euo pipefail
cd "$(dirname "$0")/../.."
work=$(mktemp -d "${TMPDIR:-/tmp}/halo-checks.XXXXXXXX")
trap 'rm -rf "$work"' EXIT
rules=iOS/App/Halo/ButtonWords.swift cases=../shared/cases/critical.json
swiftc -swift-version 5 -parse-as-library "$rules" Tests/Halo/Words.swift -o "$work/words"
"$work/words" "$cases"
sed -E 's/^    static func (of|slides|writes|money|sends|grants)\(_ (label|text): String\) -> Bool \{/    static func \1(_ \2: String) -> Bool { false }; static func unused_\1(_ \2: String) -> Bool {/' "$rules" > "$work/Never.swift"
if cmp -s "$rules" "$work/Never.swift"; then echo "Nothing was broken in $rules" >&2; exit 1; fi
swiftc -swift-version 5 -parse-as-library "$work/Never.swift" Tests/Halo/Words.swift -o "$work/never"
if "$work/never" "$cases" > "$work/log" 2>&1; then echo "The checks did not notice rules that never find anything" >&2; exit 1; fi
echo "With broken rules: $(tail -1 "$work/log")"

# The check before a touch, with made-up screens
H=iOS/App/Halo
{ printf 'import Foundation\n#if canImport(CoreGraphics)\nimport CoreGraphics\n#endif\n'; sed -n '/^enum Gesture:/,/^}$/p' iOS/App/Channel.swift; } > "$work/Gesture.swift"
grep -q 'case tap' "$work/Gesture.swift"
# $1 is the name of the program, $2 the file to leave out, and the rest what takes its place
build() { local out=$1 without=$2 f files=(); shift 2
  for f in ButtonWords ScreenReading TapGuard ScreenMatch; do [ $f = "$without" ] || files+=("$H/$f.swift"); done
  swiftc -swift-version 5 -parse-as-library iOS/App/LaunchName.swift "$work/Gesture.swift" "${files[@]}" "$@" Tests/Halo/Guard.swift -o "$work/$out"; }
build guard none
"$work/guard"
# $1 names what is broken, $2 the file, $3 the change
broken() {
  sed -E "$3" "$H/$2.swift" > "$work/Broken.swift"
  if cmp -s "$H/$2.swift" "$work/Broken.swift"; then echo "Nothing was broken in $2" >&2; exit 1; fi
  build broken "$2" "$work/Broken.swift"
  if "$work/broken" > "$work/log" 2>&1; then echo "The checks did not notice: $1" >&2; exit 1; fi
  echo "With $1: $(tail -1 "$work/log")"
}
broken 'a guard that always presses' TapGuard 's/^(    static func judge\(.*-> Outcome\? \{)$/\1 if screen.width > 0 { return nil }/'
broken 'a reading that always fits the picture' ScreenMatch 's/^(    static func check\(_ text.*-> Result \{)$/\1 if screen.width > 0 { return .fits }/'
broken 'pictures that are always the same' ScreenMatch 's/^(    static func check\(_ seen: Gray.*-> Bool \{)$/\1 if seen.width > 0 { return true }/'
