from pathlib import Path
import re
import unittest


class ActionPinsTest(unittest.TestCase):
    def test_external_actions_use_full_commit_hashes(self):
        workflows = Path(__file__).resolve().parents[3] / ".github/workflows"
        self.assertTrue(workflows.is_dir())
        for workflow in workflows.glob("*.y*ml"):
            for line in workflow.read_text(encoding="utf-8").splitlines():
                match = re.match(r'''^\s*(?:-\s*)?uses:\s*['"]?([^\s'"]+)''', line)
                if match and not match[1].startswith("./"):
                    with self.subTest(workflow=workflow.name, action=match[1]):
                        self.assertRegex(match[1], r"^[^@]+@[0-9a-f]{40}$")
