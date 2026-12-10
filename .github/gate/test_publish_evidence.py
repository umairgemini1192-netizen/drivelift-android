import unittest

from publish_evidence import missing_sheets, publish, sheet_paths, still_missing

SHA = "c" * 40


class PublishEvidenceTest(unittest.TestCase):
    def test_sheet_paths_match_the_contract_names(self):
        self.assertEqual(sheet_paths(SHA), [SHA + "/_sheet-standard.png", SHA + "/_sheet-large_font.png",
                                            SHA + "/_sheet-compact.png"])

    def test_keeps_sheets_already_published(self):
        self.assertEqual(missing_sheets(SHA, {"_sheet-standard.png", "shot.png"}),
                         [SHA + "/_sheet-large_font.png", SHA + "/_sheet-compact.png"])
        self.assertEqual(missing_sheets(SHA, {"_sheet-standard.png", "_sheet-large_font.png",
                                              "_sheet-compact.png"}), [])

    def test_still_missing_drops_files_published_meanwhile(self):
        entries = [{"path": p} for p in sheet_paths(SHA)]
        self.assertEqual(still_missing(entries, {"_sheet-compact.png"}), entries[:2])


class FakeGitHub:
    """Evidence branch that gains a hand-made sheet after the first look, and moves once."""

    def __init__(self, published_after_first_look):
        self.published = published_after_first_look
        self.calls, self.patches = [], 0

    def call(self, method, path, body=None):
        self.calls.append((method, path, body))
        if path == "/git/blobs":
            return {"sha": "blob" + str(len(self.calls))}
        if path.startswith("/git/ref/heads/"):
            return {"object": {"sha": "tip"}}
        if path.startswith("/contents/"):
            return [{"name": n} for n in self.published]
        if path.startswith("/git/commits/tip"):
            return {"tree": {"sha": "tree0"}}
        if path == "/git/trees":
            return {"sha": "tree1"}
        if path == "/git/commits":
            return {"sha": "commit1"}
        if path.startswith("/git/refs/heads/"):
            return {}
        raise AssertionError(path)


class PublishTest(unittest.TestCase):
    def sheets(self):
        import tempfile
        from pathlib import Path

        d = Path(tempfile.mkdtemp())
        for p in sheet_paths(SHA):
            (d / p.rpartition("/")[2]).write_bytes(b"png")
        return d

    def test_does_not_overwrite_sheet_published_meanwhile(self):
        gh = FakeGitHub({"_sheet-standard.png"})
        self.assertEqual(publish(gh, SHA, self.sheets(), sheet_paths(SHA)), "commit1")
        tree = [b for m, p, b in gh.calls if p == "/git/trees"][0]["tree"]
        self.assertEqual([e["path"] for e in tree], sheet_paths(SHA)[1:])

    def test_stops_when_everything_was_published_meanwhile(self):
        gh = FakeGitHub({p.rpartition("/")[2] for p in sheet_paths(SHA)})
        self.assertIsNone(publish(gh, SHA, self.sheets(), sheet_paths(SHA)))
        self.assertFalse([p for m, p, b in gh.calls if p == "/git/trees"])


if __name__ == "__main__":
    unittest.main()
