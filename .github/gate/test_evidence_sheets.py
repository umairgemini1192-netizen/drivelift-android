import unittest

from evidence_sheets import (HASHES_ARTIFACT, SHEET_JOB, group_by_variant, layout, main_baseline,
                             pipeline_revision, select, variant_of)


class VariantTest(unittest.TestCase):
    def test_variants(self):
        self.assertEqual(variant_of("drive-list-standard.png"), ("drive-list", "standard"))
        self.assertEqual(variant_of("v3/cleaner-large_font.png"), ("v3/cleaner", "large_font"))
        self.assertEqual(variant_of("launcher-icon-compact.png"), ("launcher-icon", "compact"))
        self.assertIsNone(variant_of("notes.png"))
        self.assertIsNone(variant_of("drive-list-standard.txt"))

    def test_grouping_keeps_every_variant(self):
        groups = group_by_variant(["b-compact.png", "a-standard.png", "a-compact.png", "x.png"])
        self.assertEqual(groups, {"standard": ["a-standard.png"], "large_font": [],
                                  "compact": ["a-compact.png", "b-compact.png"]})


class SelectTest(unittest.TestCase):
    names = ["a-standard.png", "b-standard.png", "c-standard.png"]
    current = {"a-standard.png": "1", "b-standard.png": "2", "c-standard.png": "3"}

    def test_no_baseline_shows_everything(self):
        items, summary = select(self.names, self.current, None)
        self.assertEqual([n for n, _ in items], self.names)
        self.assertIn("no main baseline", summary)

    def test_only_changed_and_new(self):
        items, summary = select(self.names, self.current, {"a-standard.png": "1", "b-standard.png": "9"})
        self.assertEqual(items, [("b-standard.png", "changed"), ("c-standard.png", "new")])
        self.assertEqual(summary, "2 of 3 screenshots differ from main")

    def test_nothing_changed_shows_everything(self):
        items, summary = select(self.names, self.current, dict(self.current))
        self.assertEqual(len(items), 3)
        self.assertIn("no screenshot differs", summary)


class LayoutTest(unittest.TestCase):
    def test_rows_take_their_tallest_thumbnail(self):
        positions, width, height = layout([(300, 600), (300, 400), (300, 500)], columns=2)
        self.assertEqual(len(positions), 3)
        self.assertEqual(positions[0][1], positions[1][1])
        self.assertGreater(positions[2][1], positions[0][1] + 600)
        self.assertGreater(height, positions[2][1] + 500)
        self.assertEqual(width, 16 + 2 * 316)


class BaselineTest(unittest.TestCase):
    def test_finds_newest_main_hashes(self):
        pages = {
            "pipeline?branch=main": {"items": [
                {"id": "p2", "trigger_parameters": {"github_app": {"checkout_sha": "b" * 40}}},
                {"id": "p1"}]},
            "pipeline/p2/workflow": {"items": [{"id": "w2"}]},
            "workflow/w2/job": {"items": [
                {"name": "android-build", "status": "success", "job_number": 10},
                {"name": SHEET_JOB, "status": "success", "job_number": 11}]},
            "/11/artifacts": {"items": [{"path": "evidence/_sheet-standard.png", "url": "u1"},
                                        {"path": HASHES_ARTIFACT, "url": "hashes-url"}]},
            "hashes-url": {"a-standard.png": "1"},
        }

        def fetch(url):
            for key, value in pages.items():
                if url.endswith(key):
                    return value
            raise AssertionError(url)

        hashes, revision = main_baseline("slug", fetch=fetch)
        self.assertEqual(hashes, {"a-standard.png": "1"})
        self.assertEqual(revision, "b" * 40)

    def test_no_baseline_when_job_never_succeeded(self):
        def fetch(url):
            if url.endswith("pipeline?branch=main"):
                return {"items": [{"id": "p1"}]}
            if url.endswith("workflow"):
                return {"items": [{"id": "w1"}]}
            return {"items": [{"name": SHEET_JOB, "status": "failed", "job_number": 3}]}

        self.assertEqual(main_baseline("slug", fetch=fetch), (None, None))

    def test_revision_from_vcs_or_github_app(self):
        self.assertEqual(pipeline_revision({"vcs": {"revision": "r"}}), "r")
        self.assertEqual(pipeline_revision({"trigger_parameters": {"github_app": {"commit_sha": "c"}}}), "c")
        self.assertIsNone(pipeline_revision({}))


if __name__ == "__main__":
    unittest.main()
