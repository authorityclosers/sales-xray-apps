"""scripts/play-testers.py: a tester group is added, never replaces one, and a check saves nothing."""

import importlib.machinery
import importlib.util
import unittest
from pathlib import Path

SCRIPT = Path(__file__).resolve().parents[2] / "scripts" / "play-testers.py"


def load():
    loader = importlib.machinery.SourceFileLoader("play_testers", str(SCRIPT))
    module = importlib.util.module_from_spec(importlib.util.spec_from_loader("play_testers", loader))
    loader.exec_module(module)
    return module


class TesterGroup(unittest.TestCase):
    def setUp(self):
        self.testers = load()

    def test_a_group_joins_the_ones_already_there(self):
        self.assertEqual(self.testers.with_group(["a@x"], "b@x"), ["a@x", "b@x"])
        self.assertEqual(self.testers.with_group(["a@x", "b@x"], "b@x"), ["a@x", "b@x"])

    def test_only_our_groups_and_test_tracks(self):
        for args in (["production", "t@authorityclosers.com"], ["internal", "t@example.com"], ["internal", "t@authorityclosers.com", "--force"], []):
            self.assertEqual(self.testers.main(args), 2)

    def test_the_real_upload_script_is_found(self):
        self.assertEqual(self.testers.play_upload().PACKAGE, "com.authorityclosers.salesxray")


if __name__ == "__main__":
    unittest.main()
