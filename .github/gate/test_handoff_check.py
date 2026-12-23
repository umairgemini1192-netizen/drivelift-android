import tempfile
import unittest
from pathlib import Path

from handoff_check import (failed_runs, form_errors, form_fields, legacy_move_sheet_errors,
                           reuse_errors, reuse_findings, unblocked)

FULL = """## Handoff form

- **Item:** Editor export keeps running in the background
- **Reuses:** shared player, Transfers island pill
- **New parts:** None
- **Old versions left:** none
- **Stable check:** island pill and playback checked in screenshots
- **Phone test:**
  1. Export a clip, press Home, wait.
  2. The notification shows progress.

## Purpose
"""

TEMPLATE = """## Handoff form

- **Item:** <!-- the plan item -->
- **Reuses:** <!-- shared parts -->
- **New parts:** <!-- or none -->
- **Old versions left:** <!-- must be "none" -->
- **Stable check:** <!-- what still works -->
- **Phone test:** <!-- steps -->
"""


def diff(path, *lines):
    added = "\n".join("+" + line for line in lines)
    return f"diff --git a/{path} b/{path}\n--- /dev/null\n+++ b/{path}\n@@ -0,0 +1,{len(lines)} @@\n{added}\n"


class FormTest(unittest.TestCase):
    def test_a_complete_form_passes(self):
        self.assertEqual([], form_errors(FULL))

    def test_a_phone_test_on_its_own_lines_counts(self):
        self.assertIn("2. The notification", form_fields(FULL)["Phone test"])

    def test_an_empty_stable_check_fails_with_its_reason(self):
        body = FULL.replace("island pill and playback checked in screenshots", "")
        errors = form_errors(body)
        self.assertEqual(1, len(errors))
        self.assertIn("Stable check is empty", errors[0])
        self.assertIn("stable behaviour", errors[0])

    def test_the_untouched_template_fails_every_field(self):
        self.assertEqual(6, len(form_errors(TEMPLATE)))

    def test_old_versions_left_must_be_none(self):
        for ok in ("none", "None.", "NONE"):
            self.assertEqual([], form_errors(FULL.replace("Old versions left:** none", f"Old versions left:** {ok}")))
        bad = form_errors(FULL.replace("Old versions left:** none", "Old versions left:** old MoveSheet still on Phone"))
        self.assertEqual(1, len(bad))
        self.assertIn('Old versions left must be "none"', bad[0])
        empty = form_errors(FULL.replace("Old versions left:** none", "Old versions left:** "))
        self.assertEqual(1, len(empty))
        self.assertIn("Old versions left is empty", empty[0])

    def test_todo_counts_as_empty(self):
        self.assertEqual(1, len(form_errors(FULL.replace("None", "TODO"))))

    def test_no_form_at_all_fails(self):
        self.assertIn("no Handoff form section", form_errors("Fixes the island.")[0])


class ReuseTest(unittest.TestCase):
    def test_a_new_player_outside_the_shared_one_is_flagged(self):
        found = reuse_findings(diff("app/src/main/java/com/drivelift/app/feature/x/XPlayer.kt",
                                    "val player = ExoPlayer.Builder(context).build()"))
        self.assertEqual(1, len(found))
        self.assertIn("XPlayer.kt:1 adds a new video or audio player", found[0])

    def test_the_shared_player_may_change(self):
        self.assertEqual([], reuse_findings(diff("app/src/main/java/com/drivelift/app/ui/DriveVideo.kt",
                                                 "ExoPlayer.Builder(context)")))

    def test_a_new_move_sheet_and_transfer_worker_are_flagged(self):
        found = reuse_findings(diff(
            "app/src/main/java/com/drivelift/app/feature/x/X.kt",
            "fun VaultMoveSheet(onDone: () -> Unit) {",
            "class PhotoUploadWorker(c: Context, p: WorkerParameters) : CoroutineWorker(c, p) {"))
        self.assertEqual(2, len(found))

    def test_tests_and_comments_are_not_flagged(self):
        self.assertEqual([], reuse_findings(diff("app/src/test/java/XTest.kt", "ExoPlayer.Builder(c)")))
        self.assertEqual([], reuse_findings(diff("app/src/main/java/X.kt", "// ExoPlayer.Builder(c)")))

    def test_a_finding_fails_unless_new_parts_gives_a_reason(self):
        found = ["X.kt:1 adds a new video or audio player"]
        self.assertEqual(1, len(reuse_errors(found, "None")))
        self.assertEqual(1, len(reuse_errors(found, "")))
        self.assertEqual([], reuse_errors(found, "A second player for side by side compare."))


class BlockedTest(unittest.TestCase):
    def test_two_earlier_failures_count_and_the_head_does_not(self):
        states = {"a": {"ci/circleci: android-build": "failure"},
                  "b": {"ci/circleci: android-build": "success"},
                  "c": {"ci/circleci: android-ui-contract": "failure"},
                  "d": {"ci/circleci: android-build": "failure"}}
        self.assertEqual(2, failed_runs(["a", "b", "c", "d"], states.get, head="d"))

    def test_an_unblocked_line_lifts_the_stop(self):
        self.assertTrue(unblocked(FULL + "\nUnblocked: the test needed Robolectric.\n"))
        self.assertFalse(unblocked(FULL))
        self.assertFalse(unblocked(FULL + "\n<!-- Unblocked: hint -->\n"))


class LegacyMoveSheetTest(unittest.TestCase):
    def test_deleted_files_and_references_fail(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            old_file = root / "app/src/main/java/com/drivelift/app/ui/DestinationSheet.kt"
            old_file.parent.mkdir(parents=True)
            old_file.write_text("package com.drivelift.app.ui\n", encoding="utf-8")
            caller = root / "app/src/main/java/com/drivelift/app/ui/Caller.kt"
            caller.write_text("val x = PhoneFolderSheet()\n", encoding="utf-8")
            errors = legacy_move_sheet_errors(root)
            self.assertTrue(any("DestinationSheet.kt must be deleted" in e for e in errors))
            self.assertTrue(any("Caller.kt:1 references a deleted move sheet" in e for e in errors))

    def test_unified_move_sheet_passes(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            caller = root / "app/src/main/java/com/drivelift/app/ui/Caller.kt"
            caller.parent.mkdir(parents=True)
            caller.write_text("UnifiedMoveSheet()\nMoveDestinationSheet()\n", encoding="utf-8")
            self.assertEqual([], legacy_move_sheet_errors(root))

    def test_repository_has_no_legacy_move_sheets(self):
        self.assertEqual([], legacy_move_sheet_errors())


if __name__ == "__main__":
    unittest.main()
