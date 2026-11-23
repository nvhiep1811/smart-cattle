"""Promotion evidence must identify an accepted staging bundle for the exact main SHA."""

from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from check_staging_promotion import verify_staging_promotion


class StagingPromotionTest(unittest.TestCase):
    repo = "owner/smart-cattle"
    sha = "a" * 40

    def evidence(self):
        run = {
            "id": 123, "workflow_id": 42, "event": "workflow_dispatch",
            "head_branch": "main", "head_sha": self.sha, "status": "completed",
            "conclusion": "success", "run_attempt": 2,
            "repository": {"full_name": self.repo}, "head_repository": {"full_name": self.repo},
        }
        artifact = {"id": 101, "name": f"staging-verified-{self.sha}-2", "expired": False}
        return run, artifact

    def test_accepts_only_exact_verified_bundle(self):
        run, artifact = self.evidence()
        self.assertEqual(verify_staging_promotion(run, [artifact], self.repo, self.sha, 123, 42), 101)

    def test_rejects_untrusted_runs_and_forks(self):
        run, artifact = self.evidence()
        for override in (
            {"id": 999}, {"workflow_id": 9}, {"head_branch": "develop"},
            {"head_sha": "b" * 40}, {"event": "push"}, {"status": "in_progress"},
            {"conclusion": "failure"}, {"run_attempt": 0}, {"run_attempt": True},
            {"repository": {"full_name": "elsewhere/other"}},
            {"head_repository": {"full_name": "elsewhere/fork"}},
        ):
            with self.subTest(override=override), self.assertRaises(ValueError):
                verify_staging_promotion(run | override, [artifact], self.repo, self.sha, 123, 42)

    def test_rejects_absent_ambiguous_expired_or_wrong_attempt_artifact(self):
        run, artifact = self.evidence()
        for artifacts in (
            [], [artifact, artifact | {"id": 102}], [artifact | {"expired": True}],
            [artifact | {"name": f"staging-verified-{self.sha}-1"}],
            [artifact | {"name": f"release-{self.sha}"}],
            [artifact | {"id": 0}], [artifact | {"id": True}],
        ):
            with self.subTest(artifacts=artifacts), self.assertRaises(ValueError):
                verify_staging_promotion(run, artifacts, self.repo, self.sha, 123, 42)


if __name__ == "__main__":
    unittest.main()
