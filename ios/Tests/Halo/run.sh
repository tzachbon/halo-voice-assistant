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

swiftc -swift-version 5 -parse-as-library iOS/App/Halo/{OwnServer,HaloMemory,ServerAnswer,Hearing}.swift Tests/Halo/Own.swift -o "$work/own"
"$work/own"
{ printf 'import Foundation\n#if canImport(FoundationNetworking)\nimport FoundationNetworking\n#endif\n'; sed -n '/^final class StayPut/,/^}$/p' iOS/App/Halo/ServerLink.swift; } > "$work/StayPut.swift"
swiftc -swift-version 5 -parse-as-library "$work/StayPut.swift" Tests/Halo/Redirect.swift -o "$work/redirect"
python3 -c '
import http.server, socketserver
class Away(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        self.send_response(302 if self.path == "/start" else 200)
        if self.path == "/start": self.send_header("Location", "/other")
        self.send_header("Content-Length", "0")
        self.end_headers()
    def log_message(self, *_): pass
# HTTPServer looks up the name of this computer first, which can take half a minute.
server = socketserver.TCPServer(("127.0.0.1", 0), Away)
print(server.server_address[1], flush=True)
server.serve_forever()' > "$work/port" &
away=$!
trap 'kill $away 2>/dev/null; rm -rf "$work"' EXIT
for _ in $(seq 100); do [ -s "$work/port" ] && break; sleep 0.1; done
"$work/redirect" "$(cat "$work/port")"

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
# The whole call to the user's own server, with a scripted server and a made-up phone. $1 is the file to test
call() {
  { printf 'import Foundation\n#if canImport(FoundationNetworking)\nimport FoundationNetworking\n#endif\n'; sed '/^import /d; /networkServiceType/d' "$1"; } > "$work/Router.swift"
  sed '/^import CoreGraphics$/d; /^extension SoloAudio/d; /^extension PhoneSession/,$d' iOS/App/PhoneCall.swift > "$work/PhoneCall.swift"
  { echo 'import Foundation'; sed -n '/^extension OwnServer {/,/^}$/p' iOS/App/RouterProbe.swift; } > "$work/Body.swift"
  { printf '#if canImport(CoreGraphics)\nimport CoreGraphics\n#endif\n'; sed '/^import CoreGraphics$/d' iOS/App/PhoneMove.swift; } > "$work/PhoneMove.swift"
  cp iOS/App/KeyboardLayouts.json "$work/"
  swiftc -swift-version 5 -parse-as-library iOS/App/{LaunchName,TypingLayout,FlightPolicy,OwnerAsk}.swift $H/{OwnServer,HaloMemory,ServerAnswer,Hearing,ButtonWords,YesNo}.swift \
    "$work"/{Gesture,PhoneCall,Body,PhoneMove,Router}.swift Tests/Halo/Call.swift -o "$work/call"; }
call iOS/App/RouterCall.swift
"$work/call"
# $1 names what is broken, $2 the change
mistaken() {
  sed -E "$2" iOS/App/RouterCall.swift > "$work/Broken.swift"
  if cmp -s iOS/App/RouterCall.swift "$work/Broken.swift"; then echo "Nothing was broken: $1" >&2; exit 1; fi
  call "$work/Broken.swift"
  if "$work/call" > "$work/log" 2>&1; then echo "The checks of a call did not notice: $1" >&2; exit 1; fi
  echo "Noticed: $1"
}
mistaken 'an interrupted step that counts as not done' 's/if Task\.isCancelled, !result\.ok, issuedAt > 0/if false/'
mistaken 'steps that are forgotten after an interruption' 's/defer \{ write\(\) \}//'
mistaken 'its own voice as an answer' 's/loud: microphone\.lastLoud/loud: .infinity/'
mistaken 'thoughts that are read out' 's/if answer\.steps\.isEmpty, answer\.cut, !plain/if false/'
mistaken 'a refusal without its reason' 's/stopped = stop\.why; //'
mistaken 'a yes from before the question' 's/ : heard\.began > askedAt \+ 1/ : true/'
mistaken 'its own voice as a yes' 's/ && echo\.silent\(since: heard\.began\)//'
mistaken 'the wrong reason at the start' 's/catch \{ gone = true; throw error \}/catch { throw error }/'
broken 'a guard that always presses' TapGuard 's/^(    static func judge\(.*-> Outcome\? \{)$/\1 if screen.width > 0 { return nil }/'
broken 'a reading that always fits the picture' ScreenMatch 's/^(    static func check\(_ text.*-> Result \{)$/\1 if screen.width > 0 { return .fits }/'
broken 'words that always agree' ScreenMatch 's/^(    static func agrees\(.*-> Bool \{)$/\1 if read.count >= 0 { return true }/'
broken 'pictures that are always the same' ScreenMatch 's/^(    static func check\(_ seen: Gray.*-> Bool \{)$/\1 if seen.width > 0 { return true }/'

# The whole check before a touch, against a made-up phone. $1 is the file to test
touch_() { swiftc -swift-version 5 -parse-as-library iOS/App/LaunchName.swift "$work/Gesture.swift" $H/{ButtonWords,YesNo,ScreenReading,TapGuard,ScreenMatch}.swift "$1" Tests/Halo/Touch.swift -o "$work/touch"; }
touch_ $H/TouchCheck.swift
"$work/touch"
# $1 names what is broken, $2 the change
careless() {
  sed -E "$2" $H/TouchCheck.swift > "$work/Broken.swift"
  if cmp -s $H/TouchCheck.swift "$work/Broken.swift"; then echo "Nothing was broken: $1" >&2; exit 1; fi
  touch_ "$work/Broken.swift"
  if "$work/touch" > "$work/log" 2>&1; then echo "The checks before a touch did not notice: $1" >&2; exit 1; fi
  echo "Noticed: $1"
}
careless 'a picture that is never compared' 's/case \.other: return .*/case .other: break/; s/case \.unknown\(let why\): return .*/case .unknown: break/'
careless 'a screen that changed at the last moment' 's/ScreenSame\.check\(\$0, last,/ScreenSame.check($0, $0,/'
careless 'a picture from before the reading' 's/\[start, gray\]/[gray]/; s/seen\?\.gray \?\? first/seen?.gray/'
careless 'an app that changed behind a slow reading' 's/guard let front = await eyes\.front\(\), front == now\.pid else \{.*/let front = now.pid/'
careless 'an answer to another page' 's/agreed == nil \? await seen/true ? await seen/; s/agreed == nil \? seen/true ? seen/'
careless 'a stop that is forgotten' 's/if let stop \{ return stop \}/_ = stop/'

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
