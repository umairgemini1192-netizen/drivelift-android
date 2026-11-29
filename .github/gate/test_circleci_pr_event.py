import unittest

from circleci_pr_event import API, choose_event

SHA = "b" * 40
BASE = "c" * 40


class FakeGitHub:
    def __init__(self, open_prs=()):
        self.open_prs = list(open_prs)
        self.calls = []

    def __call__(self, url):
        self.calls.append(url)
        if "/pulls?" in url:
            return self.open_prs
        number = int(url.rsplit("/", 1)[1])
        return {"number": number, "base": {"sha": BASE}, "head": {"sha": SHA}, "body": "pr body"}


class ChooseEventTest(unittest.TestCase):
    def test_uses_the_pull_request_circleci_names(self):
        gh = FakeGitHub()
        event, _ = choose_event("https://github.com/o/r/pull/108", "feat/x", SHA, fetch=gh)
        self.assertEqual(108, event["pull_request"]["number"])
        self.assertEqual([f"{API}/pulls/108"], gh.calls)

    def test_finds_the_open_pull_request_when_circleci_did_not_name_one(self):
        gh = FakeGitHub(open_prs=[{"number": 109}])
        event, message = choose_event("", "feat/x", SHA, fetch=gh)
        self.assertEqual(109, event["pull_request"]["number"])
        self.assertIn("head=umairgemini1192-netizen:feat/x", gh.calls[0])
        self.assertIn("#109", message)

    def test_branch_without_a_pull_request_is_checked_with_an_empty_description(self):
        gh = FakeGitHub(open_prs=[])
        event, message = choose_event("", "feat/x", SHA, fetch=gh, base_of=lambda sha: BASE)
        pr = event["pull_request"]
        self.assertEqual("", pr["body"])
        self.assertEqual(SHA, pr["head"]["sha"])
        self.assertEqual(BASE, pr["base"]["sha"])
        self.assertIn("re-run", message)

    def test_main_and_evidence_have_no_pull_request_to_check(self):
        for branch in ("main", "evidence", ""):
            gh = FakeGitHub()
            event, _ = choose_event("", branch, SHA, fetch=gh)
            self.assertIsNone(event)
            self.assertEqual([], gh.calls)

    def test_no_merge_base_fails_instead_of_passing(self):
        with self.assertRaises(SystemExit):
            choose_event("", "feat/x", SHA, fetch=FakeGitHub(), base_of=lambda sha: None)


if __name__ == "__main__":
    unittest.main()
