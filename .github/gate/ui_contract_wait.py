"""Run the UI contract check in CircleCI, waiting a while for screenshot evidence to appear.

android-ui-contract runs after android-build and ui-evidence-sheets, so the screenshots for this
head exist. The sheets may still be on their way to the evidence branch (published by hand when
CircleCI has no push token), and the pull request description may not name this head yet. When
the only failures are about that evidence, this re-fetches the evidence branch and the pull
request and runs the same check again, once a minute, up to EVIDENCE_WAIT_MINUTES (default 30).
Any other failure fails at once. The check itself is unchanged: ui_contract.py decides.

usage: ui_contract_wait.py
"""
import os
import subprocess
import sys
import time
from pathlib import Path

GATE = Path(__file__).resolve().parent
EVENT = "/tmp/pr_event.json"
NO_PULL_REQUEST_EXIT = 3
# Lines ui_contract.py prints for evidence that can still arrive: the ui-review block and its
# screenshot links. Instruction-file failures are not here, so they fail at once.
WAITABLE = ("ui-review", "UI evidence")


def waitable(check_output):
    """True when ui_contract.py failed only on evidence that may still be published or edited in.

    check_output is ui_contract.py's own output, which is one line per failure."""
    failures = [line for line in check_output.splitlines() if line.strip()]
    return bool(failures) and all(any(key in line for key in WAITABLE) for line in failures)


def run(cmd, env=None):
    result = subprocess.run(cmd, capture_output=True, text=True, env=env)
    return result.returncode, result.stdout + result.stderr


def attempt():
    """Returns (exit code, event script output, check output) for one full check."""
    subprocess.run(["git", "fetch", "origin", "+refs/heads/evidence:refs/remotes/origin/evidence"],
                   capture_output=True)
    status, event_out = run([sys.executable, str(GATE / "circleci_pr_event.py"), EVENT])
    if status == NO_PULL_REQUEST_EXIT:
        code, out = run([sys.executable, str(GATE / "ui_contract.py")])
        return code, event_out, out
    if status != 0:
        return status, event_out, ""
    code, out = run([sys.executable, str(GATE / "ui_contract.py")],
                    env={**os.environ, "GITHUB_EVENT_PATH": EVENT})
    return code, event_out, out


def main():
    minutes = int(os.environ.get("EVIDENCE_WAIT_MINUTES", "30"))
    deadline = time.monotonic() + minutes * 60
    number = 0
    while True:
        number += 1
        code, event_out, out = attempt()
        print(f"--- attempt {number} ---\n{event_out.rstrip()}\n{out.rstrip()}", flush=True)
        if code == 0:
            return 0
        if not waitable(out):
            return code
        if time.monotonic() + 60 > deadline:
            print(f"The evidence above was still missing after {minutes} minutes.")
            return code
        print("Waiting a minute for the evidence sheets or the ui-review block to be updated.",
              flush=True)
        time.sleep(60)


if __name__ == "__main__":
    raise SystemExit(main())
