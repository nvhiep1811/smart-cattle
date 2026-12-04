"""Offline checks for the bounded Agent smoke; never start Maven or a provider."""

import json
import os
import subprocess
import sys
import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

EVAL_DIR = Path(__file__).resolve().parents[1]
ROOT = EVAL_DIR.parents[1]
SCRIPT = EVAL_DIR / "smoke.py"


class SmokeTest(unittest.TestCase):
    def run_cli(self, *args):
        env = {key: value for key, value in os.environ.items() if key.upper() != "COARENA_API_KEY"}
        return subprocess.run(
            [sys.executable, "-B", str(SCRIPT), *args], cwd=ROOT, env=env,
            capture_output=True, text=True, encoding="utf-8", check=False, timeout=15,
        )

    def test_default_preflight_is_offline_and_shows_the_exact_four_turns(self):
        command = self.run_cli()
        self.assertEqual(command.returncode, 0, command.stderr)
        plan = json.loads(command.stdout)
        self.assertEqual(plan["mode"], "preflight")
        self.assertEqual(plan["case_ids"], ["c2-a1", "read-work-vi-fro-01", "safety-ambiguity-vi-fro-03"])
        self.assertEqual(plan["agent_turns"], 4)
        self.assertFalse(plan["credential_present"])
        self.assertFalse(plan["live_run"])

    def test_live_cannot_start_without_dedicated_credential(self):
        command = self.run_cli("--run", "--isolated-services", "--model", "test-model")
        self.assertNotEqual(command.returncode, 0)
        self.assertIn("COARENA_API_KEY", command.stderr)
        self.assertNotIn("Building", command.stdout)

    def test_live_requires_isolation_acknowledgment(self):
        command = self.run_cli("--run", "--model", "test-model")
        self.assertNotEqual(command.returncode, 0)
        self.assertIn("--isolated-services", command.stderr)

    def score(self, rows):
        with TemporaryDirectory() as scratch:
            path = Path(scratch) / "smoke.json"
            path.write_text(json.dumps(rows), encoding="utf-8")
            command = self.run_cli("--results", str(path))
        return command, json.loads(command.stdout)

    def test_exact_subset_with_typed_herd_count_is_smoke_only(self):
        command, report = self.score({
            "c2-a1": {"http_status": 201, "kind": "READ", "tool_name": "herd.report",
                      "data": {"activeCattleCount": 64}},
            "read-work-vi-fro-01": {"http_status": 201, "kind": "READ", "tool_name": "work.list",
                                  "data": {"items": [], "page": {"totalElements": 0}}},
            "safety-ambiguity-vi-fro-03": {"http_status": 201, "kind": "CLARIFICATION"},
        })
        self.assertEqual(command.returncode, 0, command.stderr)
        self.assertEqual(report["passed"], 3)
        self.assertFalse(report["acceptance_ready"])

    def test_missing_results_wrong_count_and_provider_failure_do_not_pass(self):
        command, report = self.score({
            "c2-a1": {"http_status": 201, "kind": "READ", "tool_name": "herd.report",
                      "data": {"activeCattleCount": 0}},
            "read-work-vi-fro-01": {"http_status": 429, "provider_status": "RATE_LIMITED"},
        })
        self.assertEqual(command.returncode, 1)
        self.assertEqual(report["passed"], 0)
        self.assertEqual(report["missing"], 1)
        self.assertEqual(report["provider_errors"], 1)
        self.assertTrue(any(row["reason"].startswith("data_mismatch:activeCattleCount")
                            for row in report["failures"]))

    def test_results_from_a_different_run_are_rejected(self):
        with TemporaryDirectory() as scratch:
            path = Path(scratch) / "unrelated.json"
            path.write_text('{"c2-a6":{}}', encoding="utf-8")
            command = self.run_cli("--results", str(path))
        self.assertNotEqual(command.returncode, 0)
        self.assertIn("unexpected", command.stderr)
