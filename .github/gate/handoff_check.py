"""The pr-guard check: the handoff form, the reuse check and the two-failures stop.

Runs first in every pipeline, before android-build, so a pull request that cannot pass spends no
build time. It checks three things:

1. Handoff form. The pull request description fills all six fields of the "Handoff form" section
   (Item, Reuses, New parts, Old versions left, Stable check, Phone test). An empty field, or one that
   still holds only the template's hint, fails the check with the field's name and what to write.
   Old versions left must be "none".
2. Reuse check. Lines this pull request adds under app/src/main may not start a new video player,
   a new move sheet or dialog, or a new transfer worker outside the shared ones (see SHARED below),
   unless the New parts field says why. The check names the file and line it found.
3. Two-failures stop. When android-build or android-ui-contract already failed on two earlier
   commits of this pull request, the pull request is blocked: this check fails until the
   description has a line "Unblocked: <reason>" written after someone looked at the failures.
   CircleCI has no GitHub write token, so the block is this failing check, not a label.

A pull request description cannot start a new pipeline, so when only the form is missing or
incomplete, the check reads the pull request again once a minute for up to HANDOFF_WAIT_MINUTES
(default 15) before it fails. On main and the evidence branch there is no pull request and it passes.

usage: handoff_check.py
"""
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

GATE = Path(__file__).resolve().parent
EVENT = "/tmp/handoff_event.json"
NO_PULL_REQUEST_EXIT = 3
API = "https://api.github.com/repos/umairgemini1192-netizen/drivelift-android"

FIELDS = ("Item", "Reuses", "New parts", "Old versions left", "Stable check", "Phone test")
HINTS = {
    "Item": "the plan item or the owner's ask this pull request delivers",
    "Reuses": "the shared parts it uses (player, Move to Drive sheet, Transfers, selection sheet), or none",
    "New parts": "anything new it adds that a shared part could not do, and why it is better; or none",
    "Old versions left": 'must be "none" (delete any replaced version in the same pull request)',
    "Stable check": "what stable behaviour you checked still works (island, playback, moves) and how",
    "Phone test": "the steps the owner follows on his phone to confirm it",
}
PLACEHOLDERS = {"", "todo", "tbd", "...", "…", "-", "?", "fill in", "fill me"}
NONE_WORDS = {"none", "no", "n/a", "na", "nothing", "nil", "nothing new"}

# The shared parts. A new use of these patterns outside the listed files needs a reason.
SHARED = (
    {
        "what": "a new video or audio player",
        "pattern": re.compile(r"ExoPlayer\.Builder\(|\bMediaPlayer\(\)|\bVideoView\(|\bPlayerView\("),
        "allowed": ("app/src/main/java/com/drivelift/app/ui/DriveVideo.kt",
                    "app/src/main/java/com/drivelift/app/ui/SharedAudioPlayer.kt"),
        "shared": "the shared player in ui/DriveVideo.kt (audio: ui/SharedAudioPlayer.kt)",
    },
    {
        "what": "a new move sheet or dialog",
        "pattern": re.compile(r"\bfun\s+\w*(Move|Destination|Folder)\w*(Sheet|Dialog|Menu)\s*\("),
        "allowed": ("app/src/main/java/com/drivelift/app/ui/MoveDestinationSheet.kt",),
        "shared": "the shared move sheet in ui/MoveDestinationSheet.kt (UnifiedMoveSheet)",
    },
    {
        "what": "a new transfer flow",
        "pattern": re.compile(
            r"\bclass\s+\w*(Upload|Transfer|Copy|Move|Sync)\w*\s*\(.*\)\s*:\s*"
            r"(CoroutineWorker|Worker|ListenableWorker)\("),
        "allowed_prefix": "app/src/main/java/com/drivelift/app/transfer/",
        "shared": "the shared Transfers flow in transfer/ (TransferWorker)",
    },
)


LEGACY_MOVE_FILES = (
    "app/src/main/java/com/drivelift/app/ui/DestinationSheet.kt",
    "app/src/main/java/com/drivelift/app/ui/PhoneFolderSheet.kt",
)
LEGACY_MOVE_RE = re.compile(r"\b(DestinationSheet|PhoneFolderSheet)\b")
LEGACY_MOVE_EXCLUDED_TESTS = {"app/src/test/java/com/drivelift/app/rules/SharedPartsRuleTest.kt"}


def legacy_move_sheet_errors(repo_root=None):
    """Unwaivable check: old move sheets must stay deleted with zero references under app/src."""
    root = Path(repo_root) if repo_root is not None else GATE.parent.parent
    errors = []
    for rel in LEGACY_MOVE_FILES:
        if (root / rel).exists():
            errors.append(f"Legacy move sheet: {rel} must be deleted; use ui/MoveDestinationSheet.kt (UnifiedMoveSheet).")
    src_root = root / "app" / "src"
    if src_root.is_dir():
        for kt in sorted(src_root.rglob("*.kt")):
            rel = kt.relative_to(root).as_posix()
            if rel in LEGACY_MOVE_EXCLUDED_TESTS:
                continue
            text = kt.read_text(encoding="utf-8", errors="replace")
            for idx, line in enumerate(text.splitlines(), start=1):
                if LEGACY_MOVE_RE.search(line):
                    errors.append(
                        f"Legacy move sheet: {rel}:{idx} references a deleted move sheet; "
                        "use ui/MoveDestinationSheet.kt (UnifiedMoveSheet)."
                    )
    return errors


def strip_comments(text):
    return re.sub(r"<!--.*?-->", "", text or "", flags=re.S)


def form_fields(body):
    """Returns {field: value} for the five fields, read from "- **Field:** value" lines.

    A value runs on to the next field line or heading, so a numbered phone test may follow its
    field on lines of its own. Hints in HTML comments are not part of a value."""
    text = strip_comments(body).replace("\r\n", "\n")
    names = "|".join(re.escape(f) for f in FIELDS)
    line_re = re.compile(rf"^\s*[-*]?\s*\*\*({names}):?\*\*:?\s*(.*)$", re.I)
    values, current = {}, None
    for line in text.split("\n"):
        m = line_re.match(line)
        if m:
            current = next(f for f in FIELDS if f.lower() == m.group(1).lower())
            values[current] = [m.group(2)]
        elif current and (line.lstrip().startswith("#") or line.strip().startswith("```")):
            current = None
        elif current:
            values[current].append(line)
    return {f: "\n".join(v).strip() for f, v in values.items()}


def is_empty(value):
    return value is None or value.strip().strip(".").strip().lower() in PLACEHOLDERS


def form_errors(body):
    if "handoff form" not in strip_comments(body).lower():
        return ["Handoff form: the description has no Handoff form section. Copy it from "
                ".github/PULL_REQUEST_TEMPLATE.md and fill all six fields."]
    values = form_fields(body)
    errors = [f"Handoff form: {f} is empty. Write {HINTS[f]}."
              for f in FIELDS if is_empty(values.get(f))]
    left = values.get("Old versions left")
    if not is_empty(left):
        normalized = left.strip().strip(".").strip().lower()
        if normalized != "none":
            errors.append(
                f'Handoff form: Old versions left must be "none" (got "{left.strip()}"). '
                "Delete any replaced version in the same pull request."
            )
    return errors


def added_lines(diff_text):
    """Yields (path, line number, text) for each line a unified diff adds."""
    path, number = None, 0
    for line in diff_text.split("\n"):
        if line.startswith("+++ "):
            path = line[6:] if line.startswith("+++ b/") else None
        elif line.startswith("@@"):
            m = re.search(r"\+(\d+)", line)
            number = int(m.group(1)) if m else 0
        elif path and line.startswith("+"):
            yield path, number, line[1:]
            number += 1
        elif path and not line.startswith("-"):
            number += 1


def reuse_findings(diff_text):
    findings = []
    for path, number, text in added_lines(diff_text):
        if not path.startswith("app/src/main/") or text.strip().startswith("//"):
            continue
        for rule in SHARED:
            if path in rule.get("allowed", ()) or path.startswith(rule.get("allowed_prefix", "\0")):
                continue
            if rule["pattern"].search(text):
                findings.append(f"{path}:{number} adds {rule['what']}; "
                                f"reuse {rule['shared']}")
    return findings


def reuse_errors(findings, new_parts):
    if not findings:
        return []
    reason = (new_parts or "").strip()
    if not is_empty(reason) and reason.strip(".").lower() not in NONE_WORDS:
        print("Reuse check: new parts found, and New parts gives a reason:")
        for f in findings:
            print(f"  {f}")
        return []
    return [f"Reuse check: {f}, or say why in New parts." for f in findings]


def failed_runs(commits, statuses_of, head):
    """Counts earlier commits of the pull request where android-build or android-ui-contract failed."""
    count = 0
    for sha in commits:
        if sha == head:
            continue
        states = statuses_of(sha)
        if any(states.get(c) in ("failure", "error") for c in
               ("ci/circleci: android-build", "ci/circleci: android-ui-contract")):
            count += 1
    return count


def unblocked(body):
    return bool(re.search(r"^\s*[-*]?\s*\**Unblocked:?\**:?\s*\S", strip_comments(body), re.M | re.I))


def fetch_json(url):
    headers = {"Accept": "application/vnd.github+json", "User-Agent": "circleci-pr-guard"}
    token = os.environ.get("GITHUB_TOKEN")
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def statuses_of(sha):
    data = fetch_json(f"{API}/commits/{sha}/status?per_page=100")
    return {s["context"]: s["state"] for s in data.get("statuses", [])}


def blocked_errors(pr, body):
    try:
        commits = [c["sha"] for c in fetch_json(f"{API}/pulls/{pr['number']}/commits?per_page=100")][-30:]
        count = failed_runs(commits, statuses_of, pr["head"]["sha"])
    except (urllib.error.URLError, KeyError, ValueError) as e:
        print(f"Two-failures stop: could not read earlier runs ({e}); not applied this time.")
        return []
    print(f"Two-failures stop: {count} earlier commit(s) of this pull request failed CI.")
    if count >= 2 and not unblocked(body):
        return [f"Blocked: CI already failed on {count} earlier commits of this pull request. Stop "
                "pushing fixes, find the cause with the owner or reviewer, then add a line "
                "\"Unblocked: <what was found>\" to the description and push again."]
    return []


def diff_of(pr):
    base, head = pr["base"]["sha"], pr["head"]["sha"]
    subprocess.run(["git", "fetch", "--quiet", "origin", base, head], check=False)
    mb = subprocess.run(["git", "merge-base", base, head], capture_output=True, text=True).stdout.strip()
    result = subprocess.run(["git", "diff", "--unified=0", f"{mb or base}..{head}", "--", "app/src/main"],
                            capture_output=True, text=True)
    return result.stdout


def read_event():
    status = subprocess.run([sys.executable, str(GATE / "circleci_pr_event.py"), EVENT],
                            capture_output=True, text=True)
    print(status.stdout.strip())
    if status.returncode == NO_PULL_REQUEST_EXIT:
        return None
    if status.returncode != 0:
        raise SystemExit(status.stdout + status.stderr)
    with open(EVENT, encoding="utf-8") as f:
        return json.load(f)["pull_request"]


def main():
    minutes = int(os.environ.get("HANDOFF_WAIT_MINUTES", "15"))
    deadline = time.monotonic() + minutes * 60
    while True:
        pr = read_event()
        if pr is None:
            print("No pull request to check: passed.")
            return 0
        body = pr.get("body") or ""
        form = form_errors(body)
        if "number" not in pr:
            form = ["Handoff form: this branch has no open pull request yet. Open it with the "
                    "handoff form filled."]
        if not form or time.monotonic() >= deadline:
            break
        print("\n".join(form))
        print("Waiting a minute for the description to be filled in...")
        time.sleep(60)
    errors = list(form)
    errors += legacy_move_sheet_errors()
    errors += reuse_errors(reuse_findings(diff_of(pr)), form_fields(body).get("New parts"))
    if "number" in pr:
        errors += blocked_errors(pr, body)
    if errors:
        print("\n".join(errors))
        return 1
    print("Handoff form complete, reuse check clean, not blocked: passed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
