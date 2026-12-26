#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
tools="$ANDROID_HOME/build-tools/37.0.0"
if [ ! -d "$tools" ]; then
    tools="$ANDROID_HOME/build-tools/36.0.0"
fi
if [ ! -x "$tools/zipalign" ] || [ ! -x "$tools/apksigner" ]; then
    echo "Install Android Build Tools 37.0.0 or 36.0.0" >&2
    exit 1
fi
# Without one of these, the app comes out without a login. That must never happen by accident, so it needs HALO_WITHOUT_LOGIN=1.
if [ "${HALO_WITHOUT_LOGIN:-}" = 1 ]; then
    unset HALO_FIREBASE_PROJECT HALO_FIREBASE_APP HALO_FIREBASE_KEY HALO_GOOGLE_CLIENT
    echo "Building a release without the login"
else
    for name in HALO_FIREBASE_PROJECT HALO_FIREBASE_APP HALO_FIREBASE_KEY HALO_GOOGLE_CLIENT; do
        eval "value=\${$name:-}"
        test -n "$value" || { echo "Set $name, or HALO_WITHOUT_LOGIN=1 for a release without the login. See CONTRIBUTING.md" >&2; exit 1; }
    done
    # Older rules refuse the mark that a deletion leaves, so nobody could delete their user. The script can't see what is published.
    rules=$(shasum -a 256 ../firestore.rules) && rules=${rules%% *} && test ${#rules} -eq 64 || { echo "Could not read the checksum of firestore.rules" >&2; exit 1; }
    rules=$(printf %.12s "$rules")
    test "${HALO_RULES_PUBLISHED:-}" = "$rules" || { echo "Publish firestore.rules first, then set HALO_RULES_PUBLISHED=$rules. See CONTRIBUTING.md" >&2; exit 1; }
fi
keydir=${SKYDROID_KEY_DIR:-"$HOME/.local/share/skydroid"}
export SKYDROID_STORE="$keydir/release.p12"
test -r "$keydir/password" && test -r "$SKYDROID_STORE" || {
    echo "Missing signing files in $keydir" >&2
    exit 1
}
SKYDROID_PASSWORD=$(cat "$keydir/password")
export SKYDROID_PASSWORD
./gradlew testDebugUnitTest lintRelease assembleRelease
out=app/build/outputs/apk/release
name="halo-$(sed -n 's/.*versionName = "\(.*\)"/\1/p' app/build.gradle.kts).apk"
apk="$out/app-release.apk"
"$tools/zipalign" -c -P 16 4 "$apk"
"$tools/apksigner" verify --verbose --print-certs "$apk"
cd "$out"
cp app-release.apk "$name"
shasum -a 256 "$name" > "$name.sha256"
shasum -a 256 -c "$name.sha256"

# The watch app has the same app ID as Halo on the phone. In a zip, Obtainium passes over it and can't put it on the phone.
cd - > /dev/null
watch="wear/build/outputs/apk/release/wear-release.apk"
"$tools/zipalign" -c -P 16 4 "$watch"
"$tools/apksigner" verify --print-certs "$watch"
# Google Play services only connects the two when both are signed with the same key.
signer() { "$tools/apksigner" verify --print-certs "$1" | sed -n 's/.*certificate SHA-256 digest: //p' | sort -u; }
[ -n "$(signer "$watch")" ] && [ "$(signer "$watch")" = "$(signer "$apk")" ] || { echo "The two apps have different keys" >&2; exit 1; }
packed="halo-watch-${name#halo-}"
packed="${packed%.apk}.wear.zip"
rm -f "$out/$packed"
python3 -c 'import sys, zipfile; zipfile.ZipFile(sys.argv[1], "w", zipfile.ZIP_DEFLATED).write(sys.argv[2], "halo-watch.apk")' "$out/$packed" "$watch"
cd "$out"
shasum -a 256 "$packed" > "$packed.sha256"
shasum -a 256 -c "$packed.sha256"
