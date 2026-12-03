#!/usr/bin/env python3
"""Stage only the locked engine runtime as Android APK assets; follows npm symlinks."""
import os
import shutil
import sys
import tempfile
import uuid
from pathlib import Path

VERSION = "nodejs-mobile-24.20.0-0"


def main() -> int:
    if len(sys.argv) != 3:
        print("usage: package-node-android-assets.py ENGINE_DIR ASSET_DEST", file=sys.stderr)
        return 2
    engine = Path(sys.argv[1]).resolve(strict=True)
    requested_destination = Path(sys.argv[2]).expanduser().absolute()
    if requested_destination.is_symlink():
        print("Asset destination must not be a symlink.", file=sys.stderr)
        return 2
    requested_destination.parent.mkdir(parents=True, exist_ok=True)
    destination = requested_destination.parent.resolve() / requested_destination.name
    if destination.is_symlink() or (destination.exists() and not destination.is_dir()):
        print("Asset destination must be a regular directory path.", file=sys.stderr)
        return 2
    if destination == engine or engine in destination.parents or destination in engine.parents:
        print("Asset destination must be separate from the engine source tree.", file=sys.stderr)
        return 2

    required = [engine / "package.json", engine / "package-lock.json", engine / "src", engine / "node_modules"]
    missing = [str(path) for path in required if not path.exists()]
    if missing:
        print("Missing prepared engine inputs: " + ", ".join(missing), file=sys.stderr)
        return 2
    if any(path.is_symlink() for path in required):
        print("Prepared engine inputs must not be symlinks.", file=sys.stderr)
        return 2
    for source in (engine / "src", engine / "node_modules"):
        if source.is_symlink():
            print(f"Refusing symlinked input tree: {source}", file=sys.stderr)
            return 2
        for path in source.rglob("*"):
            if path.is_symlink():
                target = path.resolve(strict=True)
                if target != engine and engine not in target.parents:
                    print(f"Refusing symlink outside engine tree: {path}", file=sys.stderr)
                    return 2

    stage = Path(tempfile.mkdtemp(prefix=f".{destination.name}.staging-", dir=destination.parent))
    backup = None
    try:
        shutil.copy2(engine / "package.json", stage / "package.json")
        shutil.copy2(engine / "package-lock.json", stage / "package-lock.json")
        shutil.copytree(engine / "src", stage / "src", symlinks=False)
        shutil.copytree(engine / "node_modules", stage / "node_modules", symlinks=False,
                        ignore=shutil.ignore_patterns(".bin", ".cache"))
        (stage / "runtime-version.txt").write_text(VERSION + "\n", encoding="utf-8")
        if destination.exists():
            backup = destination.with_name(f".{destination.name}.previous-{uuid.uuid4().hex}")
            os.replace(destination, backup)
        try:
            os.replace(stage, destination)
        except Exception:
            if backup is not None and backup.exists():
                os.replace(backup, destination)
                backup = None
            raise
        if backup is not None:
            shutil.rmtree(backup, ignore_errors=True)
            backup = None
    except Exception:
        if stage.exists():
            shutil.rmtree(stage)
        if backup is not None and backup.exists() and not destination.exists():
            os.replace(backup, destination)
        raise
    print(f"Staged locked Node engine assets at {destination}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
