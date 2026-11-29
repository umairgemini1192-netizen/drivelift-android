"""Write the pull request event that ui_contract.py checks, for a CircleCI build.

CircleCI sets CIRCLE_PULL_REQUEST only when the pull request already exists when the pipeline
starts. A branch pushed before its pull request is opened used to skip the evidence check and pass.
This script closes that gap:

1. CIRCLE_PULL_REQUEST is set: use that pull request.
2. Otherwise, on a branch other than main or evidence: look up the open pull request for the branch.
3. No open pull request yet: check the branch as a pull request against main with an empty
   description, so any UI change fails until its pull request and ui-review evidence exist.

usage: circleci_pr_event.py <event_path>
Exit code 0: event written. Exit code 3: main or evidence branch, no pull request to check.
"""
import json
import os
import re
import subprocess
import sys
import urllib.request

OWNER = "umairgemini1192-netizen"
REPO = "drivelift-android"
API = f"https://api.github.com/repos/{OWNER}/{REPO}"
NO_PULL_REQUEST_BRANCHES = {"", "main", "evidence"}
NO_PULL_REQUEST_EXIT = 3


def fetch_json(url):
    headers = {"Accept": "application/vnd.github+json", "User-Agent": "circleci-ui-contract"}
    token = os.environ.get("GITHUB_TOKEN")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def merge_base(sha):
    subprocess.run(["git", "fetch", "origin", "main"], check=False)
    result = subprocess.run(["git", "merge-base", "origin/main", sha], capture_output=True, text=True)
    return result.stdout.strip() if result.returncode == 0 else None


def choose_event(pull_request_url, branch, sha, fetch=fetch_json, base_of=merge_base):
    """Returns (event or None, message). None means there is no pull request to check (main)."""
    if pull_request_url:
        m = re.search(r"/pull/(\d+)", pull_request_url)
        if not m:
            raise SystemExit(f"Could not parse a pull request number from {pull_request_url}")
        return {"pull_request": fetch(f"{API}/pulls/{m.group(1)}")}, f"Checking pull request #{m.group(1)}."
    if branch in NO_PULL_REQUEST_BRANCHES:
        return None, f"Branch '{branch}' has no pull request; checking the instructions only."
    open_prs = fetch(f"{API}/pulls?state=open&head={OWNER}:{branch}")
    if open_prs:
        number = open_prs[0]["number"]
        return (
            {"pull_request": fetch(f"{API}/pulls/{number}")},
            f"CIRCLE_PULL_REQUEST was not set; found open pull request #{number} for '{branch}'.",
        )
    base = base_of(sha)
    if not base:
        raise SystemExit(f"No open pull request for '{branch}' and no merge base with main for {sha}.")
    return (
        {"pull_request": {"base": {"sha": base}, "head": {"sha": sha}, "body": ""}},
        f"No open pull request for '{branch}' yet: checked as one with no description. A UI change "
        "fails here until its pull request with a ui-review block exists; then re-run this job.",
    )


def main():
    event, message = choose_event(
        os.environ.get("CIRCLE_PULL_REQUEST", ""),
        os.environ.get("CIRCLE_BRANCH", ""),
        os.environ.get("CIRCLE_SHA1", ""),
    )
    print(message)
    if event is None:
        return NO_PULL_REQUEST_EXIT
    pr = event["pull_request"]
    subprocess.run(["git", "fetch", "origin", pr["base"]["sha"], pr["head"]["sha"]], check=False)
    with open(sys.argv[1], "w", encoding="utf-8") as f:
        json.dump(event, f)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
