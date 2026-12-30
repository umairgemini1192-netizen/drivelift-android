"""Checks for the manual MEGA SDK toolkit workflow and SHA-256 verification config."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
WORKFLOW = ROOT / ".github" / "workflows" / "build-mega-toolkit.yml"
PROPS = ROOT / "gradle" / "mega-toolkit.properties"
GRADLE_SCRIPT = ROOT / "gradle" / "mega-toolkit.gradle.kts"
PINNED_COMMIT = "f9ca0dc74d922ce7925449bed3bc1941824c79c3"
PINNED_TAG = "v10.24.0"


class MegaToolkitConfigTest(unittest.TestCase):
    def test_workflow_is_manual_only(self):
        text = WORKFLOW.read_text(encoding="utf-8")
        on_match = re.search(r"(?m)^on:\n((?:  .*\n|\n)+)", text)
        self.assertIsNotNone(on_match, "Workflow must declare an on: block")
        on_block = on_match.group(1)
        self.assertIn("workflow_dispatch:", on_block)
        self.assertNotIn("push:", on_block)
        self.assertNotIn("pull_request:", on_block)

    def test_workflow_pins_commit_and_options(self):
        text = WORKFLOW.read_text(encoding="utf-8")
        self.assertIn(f"MEGA_SDK_TAG: {PINNED_TAG}", text)
        self.assertIn(f"MEGA_SDK_COMMIT: {PINNED_COMMIT}", text)
        self.assertIn("BUILD_ARCHS: arm64-v8a x86_64", text)
        self.assertIn("-DUSE_LIBUV=OFF", text)
        self.assertIn("-DENABLE_SYNC=OFF", text)
        self.assertIn("-DENABLE_CHAT=OFF", text)
        self.assertIn("max-page-size=16384", text)
        self.assertIn("llvm-strip", text)
        self.assertIn("MAX_ARM64_COMPRESSED_BYTES: 31457280", text)
        self.assertIn("LICENSES.txt", text)
        self.assertIn('third_party"', text)
        self.assertIn("gh release view", text)
        self.assertIn("--prerelease", text)
        self.assertNotIn("meganz/android", text)

    def test_properties_match_pinned_release(self):
        text = PROPS.read_text(encoding="utf-8")
        self.assertIn(f"megaSdkTag={PINNED_TAG}", text)
        self.assertIn(f"megaSdkCommit={PINNED_COMMIT}", text)
        self.assertIn("releaseTag=mega-toolkit-f9ca0dc74d92", text)
        self.assertIn(
            "releases/download/mega-toolkit-f9ca0dc74d92/mega-toolkit-f9ca0dc74d92.zip",
            text,
        )

    def test_gradle_script_refuses_mismatched_sha256(self):
        text = GRADLE_SCRIPT.read_text(encoding="utf-8")
        self.assertIn("inputs.property(\"assetSha256\"", text)
        self.assertIn("inputs.property(\"assetUrl\"", text)
        self.assertIn("inputs.property(\"assetName\"", text)
        self.assertIn("megaToolkitPropsFile", text)
        self.assertIn("verifyFileSha256", text)
        self.assertIn("SHA-256 mismatch", text)
        self.assertIn("file.delete()", text)
        self.assertIn("GradleException", text)


if __name__ == "__main__":
    unittest.main()
