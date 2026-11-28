"""Keep provider settings on the native App Server interface."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "app/src/main/java/app/remotessh"
HOST = ROOT / "app/src/main/assets/remote_session.py"


class RemovedFeatureTest(unittest.TestCase):
    def test_direct_config_file_and_generic_write_channels_are_absent(self):
        # The key manager permits one scoped native auth transaction. Its payload
        # is constructed only by GatewayKeyConfig, with no user-defined key paths.
        allowed = {"GatewayKeyConfig.java": "model_providers", "GatewayKeyManager.java": "config/batchWrite"}
        for path in [*JAVA.glob("*.java"), HOST]:
            text = path.read_text(encoding="utf-8")
            for marker in ("model_providers", "config/value/write", "config/batchWrite", "secureConfigReplies"):
                with self.subTest(path=path.name, marker=marker):
                    if allowed.get(path.name) == marker:
                        self.assertEqual(1, text.count(marker))
                    else:
                        self.assertNotIn(marker, text)


if __name__ == "__main__":
    unittest.main()
