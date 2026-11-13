"""Guard removal of the abandoned remote provider management feature."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/app/remotessh"
HOST = ROOT / "app/src/main/assets/remote_session.py"


class RemovedFeatureTest(unittest.TestCase):
    def test_provider_management_code_and_write_channel_are_absent(self):
        self.assertEqual([], sorted(JAVA.glob("Provider*.java")))
        for path in [*JAVA.glob("*.java"), HOST]:
            text = path.read_text(encoding="utf-8")
            for marker in ("model_providers", "config/value/write", "config/batchWrite", "secureConfigReplies"):
                with self.subTest(path=path.name, marker=marker):
                    self.assertNotIn(marker, text)


if __name__ == "__main__":
    unittest.main()
