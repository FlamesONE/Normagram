#!/bin/bash
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
tools="${ANDROID_HOME:?}/build-tools/36.0.0"
out="${1:?Absolute release directory}"
mkdir -p "$out"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
apk="$out/Normagram-Android-arm64.apk"
input=android/TMessagesProj_App/build/outputs/apk/afat/debug/app.apk
"$tools/aapt2" dump badging "$input" >"$work/info"
grep "^package: name='app.normagram.client'" "$work/info"
if grep -q '^application-debuggable' "$work/info"; then exit 1; fi
python3 - "$input" "$work" <<'PY'
from pathlib import Path
import zipfile,sys,subprocess
work=Path(sys.argv[2])
with zipfile.ZipFile(sys.argv[1]) as source, zipfile.ZipFile(work/'clean.apk','w') as target:
    for e in source.infolist():
        if e.filename.startswith('META-INF/') and e.filename.endswith(('.RSA','.SF','.DSA','.EC','MANIFEST.MF')):
            continue
        data=source.read(e)
        if e.filename.endswith('.so') and bytes(Path.home()) in data:
            lib=work/'native.so'
            lib.write_bytes(data)
            subprocess.run([sys.executable,'scripts/public-check.py','paths',lib],check=True)
            data=lib.read_bytes()
        target.writestr(e,data)
PY
"$tools/zipalign" -P 16 -f 4 "$work/clean.apk" "$work/aligned.apk"
"$tools/apksigner" sign --ks secrets/normagram.p12 --ks-key-alias normagram --ks-pass file:secrets/signing.pass --out "$apk" "$work/aligned.apk"
"$tools/apksigner" verify --print-certs "$apk"
python3 scripts/public-check.py check "$apk"
