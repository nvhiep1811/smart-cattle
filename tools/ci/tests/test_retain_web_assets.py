from pathlib import Path
import os
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import retain_web_assets as web


OLD = "ghcr.io/fixture/smartcattle-gateway@sha256:" + "a" * 64
NEW = "ghcr.io/fixture/smartcattle-gateway@sha256:" + "b" * 64


class WebAssetRetention(unittest.TestCase):
    def setUp(self):
        self.temp = TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.members = {
            OLD: {"OldChunk-OldHash1.js": b"export const oldRelease = true"},
            NEW: {"NewChunk-NewHash2.js": b"export const newRelease = true"},
        }
        self.containers = {}
        self.addCleanup(self.assertEqual, self.containers, {})
        self.docker = patch.object(web, "docker", self.docker_boundary)
        self.docker.start()
        self.addCleanup(self.docker.stop)

    def docker_boundary(self, command, *args):
        if command == "create":
            flag, image = args
            self.assertEqual(flag, "--pull=never")
            key = image[-64:]
            self.containers[key] = image
            return key
        if command == "cp":
            key, source = args[0].split(":", 1)
            self.assertEqual(source, "/usr/share/nginx/html/assets/.")
            for name, data in self.members[self.containers[key]].items():
                (Path(args[1]) / name).write_bytes(data)
            return ""
        if command == "rm":
            del self.containers[args[0]]
            return ""
        self.fail("Unexpected Docker operation")

    def test_extraction_excludes_mutable_files_and_checks_matching_hash_names(self):
        merged = self.root / "assets"
        merged.mkdir()
        self.members[OLD]["index.html"] = b"must never be kept"
        self.members[OLD]["shared-abcdefgh.css"] = b"same CSS"
        self.members[NEW]["shared-abcdefgh.css"] = b"same CSS"
        web.copy_image_assets(OLD, self.root / "old", merged)
        web.copy_image_assets(NEW, self.root / "new", merged)
        self.assertEqual(
            {p.name for p in merged.iterdir()},
            {"OldChunk-OldHash1.js", "NewChunk-NewHash2.js", "shared-abcdefgh.css"},
        )
        self.members[NEW]["shared-abcdefgh.css"] = b"different CSS"
        with self.assertRaisesRegex(ValueError, "different content"):
            web.copy_image_assets(NEW, self.root / "conflict", merged)
        self.assertEqual((merged / "shared-abcdefgh.css").read_bytes(), b"same CSS")

    @unittest.skipUnless(hasattr(os, "getuid"), "Deployment symlink publication runs on Linux")
    def test_promote_then_rollback_keeps_an_adjacent_pair_and_failed_stage_keeps_last_link(self):
        cache = self.root / ".web-release-assets"
        web.retain(cache, [NEW, OLD])
        active = cache / "active"
        previous = active.readlink()
        self.assertEqual(
            {p.name for p in (active / "assets").iterdir()},
            {"OldChunk-OldHash1.js", "NewChunk-NewHash2.js"},
        )
        self.members[NEW] = {"index.html": b"missing Vite build"}
        with self.assertRaisesRegex(ValueError, "no fingerprinted"):
            web.retain(cache, [OLD, NEW])
        self.assertEqual(active.readlink(), previous)
        self.members[NEW] = {"NewChunk-NewHash2.js": b"export const newRelease = true"}
        web.retain(cache, [OLD, NEW])
        self.assertNotEqual(active.readlink(), previous)
        self.assertFalse((cache / previous).exists())
        self.assertTrue((active / "assets" / "NewChunk-NewHash2.js").is_file())
