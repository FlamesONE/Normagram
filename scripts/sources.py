#!/usr/bin/env python3
"""Export Normagram changes or reconstruct exact source trees from upstream."""
import argparse
import json
from pathlib import Path
import shutil
from subprocess import check_output

ROOT = Path(__file__).resolve().parents[1]
BASES = {
    "android": ("https://github.com/TelegramMessenger/Telegram-Android.git", "6121048fa20114a8a44534ffad0758a5587be63d"),
    "desktop": ("https://github.com/telegramdesktop/tdesktop.git", "9c7a5c6e2981217889822d18931b10a25316fadd"),
}


def git(repo, *args):
    return check_output(["git", "-C", repo, *args]).decode().strip()


def export(repo, dest, base):
    if git(repo, "status", "--porcelain"):
        raise SystemExit(f"Commit local changes first: {repo}")
    files = git(repo, "diff", "--name-only", "--no-renames", base, "HEAD").splitlines()
    patches = []
    output = dest.with_name(dest.name + ".tmp")
    output.mkdir(parents=True)
    for name in files:
        src = repo / name
        if not src.is_file() or src.is_symlink():
            raise SystemExit(f"Unsupported change: {name}")
        if name == "gradle.properties" or name.startswith("TMessagesProj/config/"):
            patches.append(name)
            continue
        target = output / "src" / name
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(src, target)
        shutil.copymode(src, target)
    if patches:
        # Omit unrelated upstream Android credentials from configuration context.
        diff = check_output(["git", "-C", repo, "diff", "-U0", base, "HEAD", "--", *patches])
        (output / "config.patch").write_bytes(diff)
    shutil.copyfile(repo / "LICENSE", output / "LICENSE")
    metadata = dict(base=base, commit=git(repo, "rev-parse", "HEAD"), tree=git(repo, "rev-parse", "HEAD^{tree}"))
    (output / "version.json").write_text(json.dumps(metadata, indent=2) + "\n")
    if dest.exists():
        shutil.rmtree(dest)
    output.rename(dest)


def restore(repo, dest, url, base, submodules):
    meta = json.loads((dest / "version.json").read_text())
    if repo.exists() or meta["base"] != base:
        raise SystemExit(f"Expected a new directory and matching base for {repo}")
    repo.mkdir()
    git(repo, "init", "-q")
    git(repo, "remote", "add", "origin", url)
    git(repo, "fetch", "--depth=1", "origin", base)
    git(repo, "checkout", "-qb", "memo", base)
    shutil.copytree(dest / "src", repo, dirs_exist_ok=True)
    if (dest / "config.patch").exists():
        git(repo, "apply", "--unidiff-zero", dest / "config.patch")
    git(repo, "add", "-f", "--", *[str(p.relative_to(dest / "src")) for p in (dest / "src").rglob("*") if p.is_file()])
    git(repo, "add", "-u")
    if git(repo, "write-tree") != meta["tree"]:
        raise SystemExit(f"Source tree mismatch: {repo}")
    print(f"{repo.name}: verified {meta['tree']}", flush=True)
    if submodules:
        git(repo, "submodule", "update", "--init", "--recursive", "--jobs", "6")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["restore", "export"])
    parser.add_argument("platform", choices=BASES)
    parser.add_argument("--skip-submodules", action="store_true")
    args = parser.parse_args()
    repo = ROOT / args.platform
    dest = ROOT / "sources" / args.platform
    url, base = BASES[args.platform]
    if args.action == "export":
        export(repo, dest, base)
    else:
        restore(repo, dest, url, base, not args.skip_submodules)
