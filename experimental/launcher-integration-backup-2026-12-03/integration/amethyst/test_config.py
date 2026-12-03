"""Static fail-closed checks for the opt-in upstream Gradle wiring."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
PIN = "dde652685a7d91df61bed275a53514cda9e5a86c"


class AmethystOptInConfigTest(unittest.TestCase):
    def test_pinned_source_is_verified_before_included_build(self):
        settings = (ROOT / "settings.gradle").read_text()
        self.assertIn("orElse('false')", settings)
        self.assertIn(PIN, settings)
        self.assertIn("rev-parse", settings)
        self.assertIn("status', '--porcelain'", settings)
        self.assertIn("submodule', 'status', '--recursive'", settings)
        self.assertIn("includeBuild(upstreamDir)", settings)
        self.assertIn("substitute module('org.angelauramc:app_pojavlauncher')", settings)
        self.assertIn("useVersion('8.9.2')", settings)

    def test_real_library_dependency_and_sdk_floor_are_opt_in_in_app_module(self):
        app = (ROOT / "app/build.gradle").read_text()
        self.assertIn("minSdk (amethystRuntimeEnabled ? 26 : 24)", app)
        self.assertIn("if (amethystRuntimeEnabled)", app)
        self.assertIn("implementation 'org.angelauramc:app_pojavlauncher:0.1.0'", app)
        self.assertNotIn("afterEvaluate", (ROOT / "build.gradle").read_text())

    def test_preparation_checks_space_and_never_replaces_destination(self):
        script = (ROOT / "integration/amethyst/prepare-upstream.sh").read_text()
        self.assertIn(PIN, script)
        self.assertIn("MIN_FREE_KB=2097152", script)
        self.assertLess(script.index("FREE_KB=\"$(df"), script.index("git clone"))
        self.assertIn("refusing to overwrite", script)
        self.assertIn("submodule update --init --recursive", script)


if __name__ == "__main__":
    unittest.main(verbosity=2)
