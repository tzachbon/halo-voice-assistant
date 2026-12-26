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
broken 'words that always agree' ScreenMatch 's/^(    static func agrees\(.*-> Bool \{)$/\1 if read.count >= 0 { return true }/'
broken 'pictures that are always the same' ScreenMatch 's/^(    static func check\(_ seen: Gray.*-> Bool \{)$/\1 if seen.width > 0 { return true }/'

# The reading test, against a made-up phone. $1 is the file to test
reading() { swiftc -swift-version 5 -D DEBUG -parse-as-library iOS/App/LaunchName.swift "$work/Gesture.swift" $H/{ButtonWords,ScreenReading,TapGuard,ScreenMatch}.swift "$1" Tests/Halo/Reading.swift -o "$work/reading"; }
reading $H/ReadingRun.swift
"$work/reading"
# $1 names what is broken, $2 the change
wrongly() {
  sed -E "$2" $H/ReadingRun.swift > "$work/Broken.swift"
  if cmp -s $H/ReadingRun.swift "$work/Broken.swift"; then echo "Nothing was broken: $1" >&2; exit 1; fi
  reading "$work/Broken.swift"
  if "$work/reading" > "$work/log" 2>&1; then echo "The reading test did not notice: $1" >&2; exit 1; fi
  echo "Noticed: $1"
}
wrongly 'two screens in one result' 's/if !moves, Self\.differs\(first, gray, 0\.05\)/if false/'
wrongly 'failed readings without their time' 's/out\.gaps\[reading\.gaps\.first \?\? "no answer", default: 0\] \+= 1; break defer_/continue/'
wrongly 'a screen read before it was opened' 's/reading\.home != \(kind == \.home\)/false/'
wrongly 'a wrong app that counts as complete' 's/guard reading\.complete, front == reading\.pid else/guard reading.complete else/'
wrongly 'a result that takes the place of another' 's/\(entries\.last\?\.id \?\? 0\) \+ 1/(entries.last { $0.readable }?.id ?? 0) + 1/'
wrongly 'a slow first reading that is thrown away' 's/first\.ms = ms;/first.ms = 0;/'
wrongly 'a name that changes between rounds' 's/out\.differ = .*/out.differ = 0/'
wrongly 'an answer of iOS that came late' 's/> Double\(a\.count\) \* 0\.2/> Double(a.count) * 25/'
