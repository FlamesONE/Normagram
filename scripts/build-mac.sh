#!/bin/bash
set -euo pipefail
umask 077
cd "$(dirname "$0")/../desktop"
python3 - <<'PY'
from pathlib import Path
import os
import subprocess
import tempfile

root = Path.cwd()
# Telegram's configure step needs placeholders. Normagram reads credentials at launch.
api_id, api_hash = "1", "0" * 32
out = root / "out"
out.mkdir(exist_ok=True)
def run(command, env=None):
    subprocess.run(command, env=env, check=True)

with tempfile.NamedTemporaryFile("w", dir=out, suffix=".cmake") as init:
    for key in ("ID", "HASH"):
        init.write('set(TDESKTOP_API_' + key + ' "$ENV{NORMAGRAM_API_' + key + '}" CACHE STRING "" FORCE)\n')
    init.flush()
    run(["bash", "Telegram/configure.sh", "-GXcode", "-C" + Path(init.name).name,
         "-DCMAKE_OSX_ARCHITECTURES=arm64", "-DDESKTOP_APP_MAC_ARCH=arm64",
         "-DDESKTOP_APP_DISABLE_AUTOUPDATE=ON", "-DDESKTOP_APP_DISABLE_CRASH_REPORTS=ON",
         "-DTDESKTOP_API_TEST=OFF"],
        dict(os.environ, NORMAGRAM_API_ID=api_id, NORMAGRAM_API_HASH=api_hash))

run(["cmake", "--build", "out", "--target", "Telegram", "--config", "Release",
     "--", "ARCHS=arm64", "ONLY_ACTIVE_ARCH=NO"])
app = out / "Release" / "Normagram.app"
binary = app / "Contents" / "MacOS" / "Normagram"
if not binary.is_file() or subprocess.check_output(["lipo", "-archs", binary]).strip() != b"arm64":
    raise SystemExit("Expected an arm64 Normagram.app.")
print(app)
PY
