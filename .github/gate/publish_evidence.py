"""Publish the three CI contact sheets to the evidence branch under the current head SHA.

Runs in CircleCI after evidence_sheets.py. It needs a GitHub token that may push to this
repository, in the CircleCI project variable EVIDENCE_PUSH_TOKEN (GITHUB_TOKEN is used when that
is not set). Without one it says so and stops: the sheets are still stored as build artifacts, and
someone publishes them by hand while android-ui-contract waits for them.

It never replaces sheets that are already published for this head, so sheets a person chose by
hand stay. It publishes only for a branch whose changes touch production UI, the same rule the UI
contract check uses. A failure here never fails the job: the UI contract check reports the missing
sheets, which is the honest place for that failure.

usage: publish_evidence.py <sheets_dir>
"""
import base64
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request
from pathlib import Path

from ui_contract import SCENARIOS, is_ui_path

OWNER = "umairgemini1192-netizen"
REPO = "drivelift-android"
API = f"https://api.github.com/repos/{OWNER}/{REPO}"
BRANCH = "evidence"
NO_PUBLISH_BRANCHES = {"", "main", BRANCH}


def sheet_paths(sha):
    return [f"{sha}/_sheet-{v}.png" for v in SCENARIOS]


def missing_sheets(sha, existing_names):
    return [p for p in sheet_paths(sha) if p.rpartition("/")[2] not in existing_names]


def still_missing(entries, existing_names):
    """Tree entries whose file is not yet in the head's evidence folder."""
    return [e for e in entries if e["path"].rpartition("/")[2] not in existing_names]


class GitHub:
    def __init__(self, token):
        self.token = token

    def call(self, method, path, body=None):
        data = json.dumps(body).encode("utf-8") if body is not None else None
        req = urllib.request.Request(API + path, data=data, method=method, headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {self.token}",
            "User-Agent": "drivelift-evidence-publisher",
            "X-GitHub-Api-Version": "2022-11-28",
        })
        with urllib.request.urlopen(req, timeout=120) as resp:
            return json.loads(resp.read().decode("utf-8") or "null")


def changes_ui(sha):
    """True when the branch changes production UI, or when that cannot be worked out."""
    subprocess.run(["git", "fetch", "origin", "main"], check=False, capture_output=True)
    base = subprocess.run(["git", "merge-base", "origin/main", sha], capture_output=True, text=True)
    if base.returncode != 0:
        print("Could not find the merge base with main; publishing in case this is UI work.")
        return True
    diff = subprocess.run(["git", "diff", "--no-renames", "--name-only", base.stdout.strip(), sha],
                          capture_output=True, text=True)
    if diff.returncode != 0:
        return True
    return any(is_ui_path(p) for p in diff.stdout.splitlines())


def existing(gh, sha, ref=BRANCH):
    try:
        return {entry["name"] for entry in gh.call("GET", f"/contents/{sha}?ref={ref}")}
    except urllib.error.HTTPError as e:
        if e.code == 404:
            return set()
        raise


def publish(gh, sha, sheets_dir, paths, attempts=5):
    blobs = []
    for path in paths:
        content = base64.b64encode((sheets_dir / path.rpartition("/")[2]).read_bytes()).decode()
        blob = gh.call("POST", "/git/blobs", {"content": content, "encoding": "base64"})
        blobs.append({"path": path, "mode": "100644", "type": "blob", "sha": blob["sha"]})
    for attempt in range(1, attempts + 1):
        tip = gh.call("GET", f"/git/ref/heads/{BRANCH}")["object"]["sha"]
        # Someone may have published sheets since the first look: never write over them.
        pending = still_missing(blobs, existing(gh, sha, tip))
        if not pending:
            print("Sheets for this head were published meanwhile; leaving them as they are.")
            return None
        base_tree = gh.call("GET", f"/git/commits/{tip}")["tree"]["sha"]
        tree = gh.call("POST", "/git/trees", {"base_tree": base_tree, "tree": pending})
        commit = gh.call("POST", "/git/commits", {
            "message": f"evidence: CI contact sheets for {sha}",
            "tree": tree["sha"], "parents": [tip]})
        try:
            gh.call("PATCH", f"/git/refs/heads/{BRANCH}", {"sha": commit["sha"], "force": False})
            return commit["sha"]
        except urllib.error.HTTPError as e:
            if e.code != 422 or attempt == attempts:
                raise
            print("The evidence branch moved while publishing; trying again.")
    return None


def main():
    if len(sys.argv) != 2:
        raise SystemExit(__doc__)
    sheets_dir = Path(sys.argv[1])
    sha = os.environ.get("CIRCLE_SHA1", "")
    branch = os.environ.get("CIRCLE_BRANCH", "")
    token = os.environ.get("EVIDENCE_PUSH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    gh = GitHub(token) if token else None
    can_push = False
    if gh:
        try:
            can_push = bool((gh.call("GET", "").get("permissions") or {}).get("push"))
        except urllib.error.URLError as e:
            print(f"Could not check the push token: {e}")
    print(f"Push token: {'set' if token else 'not set'}; may push: {'yes' if can_push else 'no'}.")

    if branch in NO_PUBLISH_BRANCHES or len(sha) != 40:
        print(f"Branch '{branch}' has no pull request evidence to publish.")
        return 0
    if not changes_ui(sha):
        print("This branch does not change production UI, so no evidence is needed.")
        return 0
    if not can_push:
        print("No token that may push to the repository is set in CircleCI (EVIDENCE_PUSH_TOKEN), "
              "so the sheets were not published. They are stored as this job's artifacts under "
              f"evidence/. Publish them to {BRANCH}/{sha}/ and android-ui-contract will find them.")
        return 0
    try:
        names = existing(gh, sha)
        paths = missing_sheets(sha, names)
        if not paths:
            print(f"Sheets for {sha} are already on the {BRANCH} branch; leaving them as they are.")
            return 0
        if len(paths) < len(SCENARIOS):
            print("Some sheets for this head were published by hand; adding only the missing ones.")
        commit = publish(gh, sha, sheets_dir, paths)
        if commit:
            print(f"Published the missing sheets in {BRANCH} commit {commit}.")
    except (urllib.error.URLError, OSError, KeyError) as e:
        print(f"Publishing failed: {e}. android-ui-contract will report the missing sheets.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
