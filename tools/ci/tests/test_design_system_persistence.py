from pathlib import Path
import os
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch


SCRIPTS = Path(__file__).resolve().parents[3] / ".agents/skills/ui-ux-pro-max/scripts"
with patch.object(sys, "path", [str(SCRIPTS), *sys.path]):
    import design_system as design


class PersistenceTest(unittest.TestCase):
    def write(self, root, force=False):
        with patch.object(design, "format_master_md", return_value="master"), \
                patch.object(design, "format_page_override_md", return_value="page"):
            return design.persist_design_system({"project_name": "demo"}, page="Home",
                                                output_dir=root, force=force)

    def test_create_skip_and_replace(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.write(root)
            master = root / "design-system/demo/MASTER.md"
            master.write_text("keep")
            self.write(root)
            self.assertEqual(master.read_text(), "keep")
            self.write(root, force=True)
            self.assertEqual(master.read_text(), "master")
            self.assertEqual((master.parent / "pages/home.md").read_text(), "page")

    def test_linked_directories_do_not_publish_or_create_anything(self):
        for name in ("design-system", "design-system/demo", "design-system/demo/pages"):
            for force in (False, True):
                with self.subTest(name=name, force=force), tempfile.TemporaryDirectory() as tmp:
                    root = Path(tmp) / "output"
                    other = Path(tmp) / "outside"
                    other.mkdir()
                    link = root / name
                    link.parent.mkdir(parents=True)
                    if os.name == "nt":
                        subprocess.run(["cmd", "/c", "mklink", "/J", link, other], check=True,
                                       stdout=subprocess.DEVNULL)
                    else:
                        link.symlink_to(other, target_is_directory=True)
                    with self.assertRaises(ValueError):
                        self.write(root, force)
                    self.assertEqual(list(other.iterdir()), [])
                    self.assertFalse((root / "design-system/demo/MASTER.md").exists())
