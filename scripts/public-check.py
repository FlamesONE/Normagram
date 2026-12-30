"""Remove local build directory names before signing and inspect release members."""
from pathlib import Path
import sys, re, zipfile
root = Path(__file__).resolve().parents[1]
prefix = bytes(Path.home())
if sys.argv[1] == "paths":
    # Equal-length replacements preserve compiled string offsets.
    for arg in sys.argv[2:]:
        p = Path(arg)
        data = p.read_bytes()
        if prefix in data:
            p.write_bytes(data.replace(prefix, b"/build".ljust(len(prefix), b"_")))
elif sys.argv[1] == "check":
    blocked = [prefix]
    for name in ["telegram-api.properties", "signing.pass", "sparkle.key"]:
        path = root / "secrets" / name
        if not path.is_file():
            continue
        for line in path.read_bytes().splitlines():
            value = line.partition(b"=")[2].strip() if name.endswith("properties") else line.strip()
            if len(value) >= 6:
                blocked.extend([value, value.decode().encode("utf-16-le")])
    for arg in sys.argv[2:]:
        with zipfile.ZipFile(arg) as archive:
            for entry in archive.infolist():
                data = archive.read(entry)
                if any(s in data for s in blocked) or re.search(rb"-----BEGIN (?:[A-Z0-9 ]+ )?PRIVATE KEY-----\s+[A-Za-z0-9+/=\r\n]{60}", data):
                    raise SystemExit("Private data in " + entry.filename)
                if entry.filename.endswith((".p12", ".keystore", ".jks", "telegram-api.properties")):
                    raise SystemExit("Disallowed file " + entry.filename)
        print("Verified", Path(arg).name)
else:
    raise SystemExit("Expected paths or check")
