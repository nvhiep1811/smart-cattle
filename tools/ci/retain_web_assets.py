"""Publish the public hashed assets of the two adjacent gateway digests."""

import filecmp
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
import uuid


GATEWAY_REF = re.compile(r"ghcr\.io/[a-z0-9][a-z0-9-]*/smartcattle-gateway(?:-staging)?@sha256:[0-9a-f]{64}")
ASSET_NAME = re.compile(r"[A-Za-z0-9_$.-]+-[A-Za-z0-9_-]{8,}\.[a-zA-Z0-9]+")
GENERATION = re.compile(r"pair-[0-9a-f]{32}")


def docker(*args):
    return subprocess.run(
        ["docker", *args], check=True, stdout=subprocess.PIPE, text=True, timeout=60,
    ).stdout.strip()


def copy_image_assets(image, extracted, merged):
    extracted.mkdir()
    container = docker("create", "--pull=never", image)
    if not re.fullmatch(r"[0-9a-f]{64}", container):
        raise ValueError("Unexpected gateway extraction container ID")
    try:
        docker("cp", f"{container}:/usr/share/nginx/html/assets/.", str(extracted))
    finally:
        docker("rm", container)

    found_module = False
    for asset in extracted.iterdir():
        if asset.name.startswith(".") or not ASSET_NAME.fullmatch(asset.name):
            continue
        if asset.is_symlink() or not asset.is_file():
            raise ValueError("Gateway asset is not a regular file")
        found_module |= asset.suffix == ".js" and asset.stat().st_size > 0
        target = merged / asset.name
        if target.exists():
            if not filecmp.cmp(asset, target, shallow=False):
                raise ValueError("Gateway releases contain different content under one asset name")
            continue
        shutil.copyfile(asset, target)
        target.chmod(0o644)
    if not found_module:
        raise ValueError("Gateway image has no fingerprinted JavaScript modules")


def retain(root, images):
    images = tuple(dict.fromkeys(images))
    if not 1 <= len(images) <= 2 or any(not GATEWAY_REF.fullmatch(image) for image in images):
        raise ValueError("Expected one or two gateway image digests")
    if root.name != ".web-release-assets" or root.is_symlink():
        raise ValueError("Unsafe gateway asset cache directory")
    root.mkdir(mode=0o755, exist_ok=True)
    if root.stat().st_uid != os.getuid() or root.stat().st_mode & 0o022:
        raise ValueError("Gateway asset cache must be owned by deploy and not group/world-writable")
    root.chmod(0o755)  # Docker's unprivileged Nginx worker must traverse the read-only mount.
    active = root / "active"
    if (active.exists() or active.is_symlink()) and (
        not active.is_symlink() or not GENERATION.fullmatch(os.readlink(active))
    ):
        raise ValueError("Unexpected active gateway asset link")

    generation = root / ("pair-" + uuid.uuid4().hex)
    with TemporaryDirectory(dir=root, prefix="stage-") as staging:
        staging = Path(staging)
        merged = staging / "pair" / "assets"
        merged.mkdir(parents=True)
        for i, image in enumerate(images):
            copy_image_assets(image, staging / f"image-{i}", merged)
        merged.chmod(0o755)
        merged.parent.chmod(0o755)
        next_link = staging / "next"
        next_link.symlink_to(generation.name)
        os.replace(merged.parent, generation)
        os.replace(next_link, active)

    # Only remove generations created in this dedicated cache. No release bundle is modified.
    for entry in root.iterdir():
        if entry != generation and GENERATION.fullmatch(entry.name) and not entry.is_symlink():
            if entry.is_dir():
                shutil.rmtree(entry)


if __name__ == "__main__":
    retain(Path(sys.argv[1]), sys.argv[2:])
