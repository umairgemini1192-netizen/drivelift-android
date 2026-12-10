import unittest

from publish_evidence import missing_sheets, sheet_paths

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


if __name__ == "__main__":
    unittest.main()
