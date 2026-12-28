"""Checks the historical offline staging path without any credentials or Docker."""
import tempfile
import unittest
from pathlib import Path

from export_restore_sql import export


class RestoreInventoryTest(unittest.TestCase):
    def test_frozen_installation_excludes_disposable_109_and_never_overwrites(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "archive"
            export(out)
            self.assertEqual(105, len(list(out.iterdir())))
            self.assertFalse(list(out.glob("V109__*")))
            for version in (107, 108, 110):
                path, = out.glob(f"V{version}__*")
                sql = path.read_text(encoding="utf-8")
                self.assertIn("persistentTestDatabase", sql)
                self.assertIn("UNEXPECTED_SERVICE_INSTALLATION", sql)
            with self.assertRaises(FileExistsError):
                export(out)
