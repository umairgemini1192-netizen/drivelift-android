import tempfile
import unittest
from pathlib import Path

from shard_check import test_classes, verify


def write(root, rel, text):
    p = Path(root) / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")


class ShardCheckTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.src = Path(self.tmp.name) / "src"
        self.ran = Path(self.tmp.name) / "ran"
        self.ran.mkdir()
        write(self.src, "a/OneTest.kt", "package a\n\nclass OneTest {\n  @Test fun x() {}\n}\n")
        write(self.src, "a/TwoTest.kt", "package a\n\nclass TwoTest {\n  @Test fun y() {}\n}\n")
        write(self.src, "a/Helper.kt", "package a\n\nclass Helper\n")

    def tearDown(self):
        self.tmp.cleanup()

    def test_lists_only_files_with_tests(self):
        self.assertEqual((["a.OneTest", "a.TwoTest"], []), test_classes(self.src))

    def test_every_class_ran_passes(self):
        (self.ran / "node-0.txt").write_text("a.OneTest\n")
        (self.ran / "node-1.txt").write_text("a.TwoTest\n")
        self.assertEqual([], verify(self.ran, self.src)[1])

    def test_a_class_that_ran_nowhere_fails(self):
        (self.ran / "node-0.txt").write_text("a.OneTest\n")
        self.assertEqual(["a.TwoTest did not run on any machine."], verify(self.ran, self.src)[1])

    def test_a_file_whose_class_has_another_name_fails(self):
        write(self.src, "a/ThreeTest.kt", "package a\n\nclass Other {\n  @Test fun z() {}\n}\n")
        self.assertIn("ThreeTest.kt", test_classes(self.src)[1][0])


if __name__ == "__main__":
    unittest.main()
