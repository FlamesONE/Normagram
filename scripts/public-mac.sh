#!/bin/bash
# Usage: public-mac.sh <built .app> <Sparkle distribution> <empty output directory> <version> <build>
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
src=$1
sparkle=$2
out=$3
version=$4
build=$5
app="$out/Normagram.app"
test ! -e "$app"
mkdir -p "$out"
ditto "$src" "$app"
plist="$app/Contents/Info.plist"
bin="$app/Contents/MacOS/Normagram"
chmod -R u+rwX,go+rX "$app"
codesign --remove-signature "$app" 2>/dev/null || true
strip -S -x "$bin"
helper="$app/Contents/Helpers/TelegramWidgetHelper"
codesign --remove-signature "$helper" 2>/dev/null || true
strip -S -x "$helper"
python3 "$root/scripts/public-check.py" paths "$bin" "$helper"
codesign --force --sign - "$helper"
ditto "$sparkle/Sparkle.framework" "$app/Contents/Frameworks/Sparkle.framework"
cp "$sparkle/LICENSE" "$app/Contents/Resources/Sparkle-LICENSE"
plutil -replace CFBundleShortVersionString -string "$version" "$plist"
plutil -replace CFBundleVersion -string "$build" "$plist"
plutil -replace SUFeedURL -string "https://github.com/FlamesONE/Normagram/releases/latest/download/appcast.xml" "$plist"
plutil -replace SUPublicEDKey -string "$(cat "$root/secrets/sparkle.pub")" "$plist"
plutil -replace SUEnableAutomaticChecks -bool YES "$plist"
plutil -replace SUAutomaticallyUpdate -bool YES "$plist"
plutil -replace SUScheduledCheckInterval -integer 86400 "$plist"
plutil -replace SUVerifyUpdateBeforeExtraction -bool YES "$plist"
plutil -replace SURequireSignedFeed -bool YES "$plist"
codesign --force --sign - "$app"
codesign --verify --deep --strict "$app"
zip="$out/Normagram-macOS-arm64.zip"
ditto -c -k --keepParent --norsrc "$app" "$zip"
python3 "$root/scripts/public-check.py" check "$zip"
signature=$("$sparkle/bin/sign_update" --ed-key-file "$root/secrets/sparkle.key" -p "$zip")
"$sparkle/bin/sign_update" --ed-key-file "$root/secrets/sparkle.key" --verify "$zip" "$signature"
cat >"$out/appcast.xml" <<XML
<?xml version="1.0" encoding="utf-8"?>
<rss version="2.0" xmlns:sparkle="http://www.andymatuschak.org/xml-namespaces/sparkle">
<channel><title>Normagram</title>
<sparkle:bundleIdentifier>app.normagram.desktop</sparkle:bundleIdentifier>
<item><title>Normagram $version</title>
<sparkle:version>$build</sparkle:version>
<sparkle:shortVersionString>$version</sparkle:shortVersionString>
<sparkle:minimumSystemVersion>12.0</sparkle:minimumSystemVersion>
<enclosure url="https://github.com/FlamesONE/Normagram/releases/download/v$version/Normagram-macOS-arm64.zip" length="$(stat -f %z "$zip")" type="application/octet-stream" sparkle:edSignature="$signature"/>
</item></channel></rss>
XML
"$sparkle/bin/sign_update" --ed-key-file "$root/secrets/sparkle.key" "$out/appcast.xml"
"$sparkle/bin/sign_update" --ed-key-file "$root/secrets/sparkle.key" --verify "$out/appcast.xml"
