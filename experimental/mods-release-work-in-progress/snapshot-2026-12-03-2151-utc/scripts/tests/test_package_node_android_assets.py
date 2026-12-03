import importlib.util
import tempfile
import unittest
from pathlib import Path


SCRIPT = Path(__file__).resolve().parents[1] / "package-node-android-assets.py"
SPEC = importlib.util.spec_from_file_location("asset_packager", SCRIPT)
PACKAGER = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(PACKAGER)


class PackageNodeAndroidAssetsTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.engine = self.root / "engine"
        (self.engine / "src").mkdir(parents=True)
        (self.engine / "node_modules" / "mineflayer").mkdir(parents=True)
        (self.engine / "package.json").write_text('{"name":"test"}\n', encoding="utf-8")
        (self.engine / "package-lock.json").write_text('{"lockfileVersion":3}\n', encoding="utf-8")
        (self.engine / "src" / "android-main.mjs").write_text("console.log('test')\n", encoding="utf-8")
        (self.engine / "node_modules" / "mineflayer" / "package.json").write_text(
            '{"name":"mineflayer"}\n', encoding="utf-8")
        self.destination = self.root / "assets" / "nodejs-project"

    def tearDown(self):
        self.temp.cleanup()

    def execute(self, engine=None, destination=None):
        # Exercise the public CLI without changing process-global argv.
        import subprocess
        import sys
        return subprocess.run(
            [sys.executable, str(SCRIPT), str(engine or self.engine), str(destination or self.destination)],
            text=True, capture_output=True, check=False,
        )

    def test_stages_exact_engine_payload_and_replaces_owned_output(self):
        first = self.execute()
        self.assertEqual(first.returncode, 0, first.stderr)
        self.assertEqual((self.destination / "runtime-version.txt").read_text().strip(), PACKAGER.VERSION)
        self.assertTrue((self.destination / "node_modules" / "mineflayer" / "package.json").is_file())
        (self.destination / "stale-generated-file").write_text("old", encoding="utf-8")

        second = self.execute()
        self.assertEqual(second.returncode, 0, second.stderr)
        self.assertFalse((self.destination / "stale-generated-file").exists())
        self.assertTrue((self.destination / "src" / "android-main.mjs").is_file())

    def test_refuses_to_replace_unrecognized_destination_without_deleting_it(self):
        self.destination.mkdir(parents=True)
        user_file = self.destination / "keep.txt"
        user_file.write_text("user data", encoding="utf-8")

        result = self.execute()

        self.assertEqual(result.returncode, 2)
        self.assertIn("unrecognized", result.stderr)
        self.assertEqual(user_file.read_text(encoding="utf-8"), "user data")

    def test_refuses_symlink_escape_from_engine(self):
        outside = self.root / "outside.txt"
        outside.write_text("do not package", encoding="utf-8")
        (self.engine / "src" / "escape.txt").symlink_to(outside)

        result = self.execute()

        self.assertEqual(result.returncode, 2)
        self.assertIn("outside engine tree", result.stderr)
        self.assertFalse(self.destination.exists())

    def test_refuses_directory_symlink_cycles(self):
        (self.engine / "src" / "cycle").symlink_to(self.engine / "src", target_is_directory=True)

        result = self.execute()

        self.assertEqual(result.returncode, 2)
        self.assertIn("directory symlink", result.stderr)
        self.assertFalse(self.destination.exists())

    def test_refuses_symlinked_destination_parent_without_writing_outside(self):
        outside = self.root / "outside"
        outside.mkdir()
        alias = self.root / "asset-alias"
        alias.symlink_to(outside, target_is_directory=True)
        destination = alias / "nodejs-project"

        result = self.execute(destination=destination)

        self.assertEqual(result.returncode, 2)
        self.assertIn("must not contain symlinks", result.stderr)
        self.assertFalse((outside / "nodejs-project").exists())

    def test_refuses_destination_inside_engine(self):
        destination = self.engine / "generated-assets"
        result = self.execute(destination=destination)
        self.assertEqual(result.returncode, 2)
        self.assertIn("separate from the engine", result.stderr)
        self.assertFalse(destination.exists())


if __name__ == "__main__":
    unittest.main()
