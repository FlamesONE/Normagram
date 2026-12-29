#!/bin/bash
set -euo pipefail
umask 077
cd "$(dirname "$0")/../desktop"
python3 - <<'PY'
from pathlib import Path
import os
import re
import subprocess
import tempfile

root = Path.cwd()
props = root.parent / "secrets" / "telegram-api.properties"
try:
    lines = props.read_text(encoding="utf-8-sig").splitlines()
except (OSError, UnicodeError):
    raise SystemExit("Cannot read secrets/telegram-api.properties.") from None

values = {}
for line in lines:
    if not line.strip() or line.lstrip().startswith(("#", "!")):
        continue
    parts = re.split(r"\s*[:=]\s*", line.strip(), maxsplit=1)
    if len(parts) != 2:
        continue
    name = re.sub(r"[._-]", "", parts[0].lower())
    name = re.sub(r"^(telegram|tdesktop|tg)", "", name)
    if name in ("apiid", "apihash"):
        values[name] = parts[1].strip().strip('"').strip("'")

api_id = values.get("apiid", "")
api_hash = values.get("apihash", "")
if not re.fullmatch(r"[1-9][0-9]{0,9}", api_id) or not re.fullmatch(r"[a-fA-F0-9]{32}", api_hash):
    raise SystemExit("Invalid api_id or api_hash in telegram-api.properties.")

out = root / "out"
out.mkdir(exist_ok=True)
def run(command, env=None):
    with subprocess.Popen(command, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT) as process:
        for raw in process.stdout:
            line = raw.decode("utf-8", "replace")
            for secret in (api_hash, api_hash.lower(), api_hash.upper(), api_id):
                line = line.replace(secret, "[redacted]")
            print(line, end="", flush=True)
        if process.wait():
            raise SystemExit(process.returncode)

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
