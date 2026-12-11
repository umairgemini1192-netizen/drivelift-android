import unittest

from ui_contract_wait import waitable


class WaitableTest(unittest.TestCase):
    def test_waits_for_missing_or_stale_evidence(self):
        self.assertTrue(waitable("UI evidence head must equal the full current PR head SHA.\n"))
        self.assertTrue(waitable("UI evidence image for standard was not found: x/_sheet-standard.png.\n"))
        self.assertTrue(waitable("Production UI changes require exactly one fenced ui-review JSON block.\n"))

    def test_fails_at_once_on_anything_else(self):
        self.assertFalse(waitable("AGENTS.md must point to the shared rulebook and the UI workflow.\n"
                                  "UI evidence head must equal the full current PR head SHA.\n"))
        self.assertFalse(waitable("Traceback (most recent call last):\n  ...\n"))
        self.assertFalse(waitable(""))


if __name__ == "__main__":
    unittest.main()
