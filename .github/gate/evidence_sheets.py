"""Build the three UI evidence contact sheets from the screenshots CI just recorded.

android-build records every screenshot. This script turns them into the sheets that the UI
contract check and the reviewer look for on the evidence branch:
_sheet-standard.png, _sheet-large_font.png and _sheet-compact.png.

Each sheet shows the screenshots of one variant that differ from the latest main build, so the
reviewer sees what the pull request changed. When no main baseline can be found, or nothing
differs, the sheet shows every screenshot of that variant and its title says why. The sheets are
made only from the images this build rendered; nothing is drawn or edited.

It also writes screenshot-hashes.json (name -> sha256 of the decoded pixels). CI stores that file
as an artifact, and later pull requests compare against the copy from the latest main build.

usage: evidence_sheets.py <screenshots_dir> <out_dir>
"""
import hashlib
import json
import os
import sys
import urllib.request
from pathlib import Path

SCENARIOS = ("standard", "large_font", "compact")
HASHES = "screenshot-hashes.json"
SHEET_JOB = "ui-evidence-sheets"
# Artifact destination of the out dir in .circleci/config.yml.
HASHES_ARTIFACT = "evidence/" + HASHES
CIRCLE_API = "https://circleci.com/api/v2"
DEFAULT_SLUG = "circleci/7LCNmcF1N66T983atTpVfF/JRsbFK29pkeEHRjQMvZv8J"
THUMB_WIDTH = 300
COLUMNS = 5
# A sheet of every screenshot (no baseline, or nothing changed) uses smaller thumbnails.
MANY = 30
SMALL_THUMB_WIDTH = 180
SMALL_COLUMNS = 8
PAD = 16
LABEL_HEIGHT = 44
TITLE_HEIGHT = 64


def variant_of(name):
    """'v3/cleaner-large_font.png' -> ('v3/cleaner', 'large_font'); None if no known variant."""
    if not name.endswith(".png"):
        return None
    base, sep, variant = name[:-4].rpartition("-")
    if not sep or variant not in SCENARIOS:
        return None
    return base, variant


def group_by_variant(names):
    groups = {v: [] for v in SCENARIOS}
    for name in sorted(names):
        parsed = variant_of(name)
        if parsed:
            groups[parsed[1]].append(name)
    return groups


def select(names, current, baseline):
    """Returns ([(name, tag)], summary). tag is 'changed', 'new' or ''."""
    if baseline is None:
        return [(n, "") for n in names], f"all {len(names)} screenshots (no main baseline found)"
    picked = []
    for n in names:
        if n not in baseline:
            picked.append((n, "new"))
        elif baseline[n] != current[n]:
            picked.append((n, "changed"))
    if not picked:
        return [(n, "") for n in names], f"no screenshot differs from main; all {len(names)} shown"
    return picked, f"{len(picked)} of {len(names)} screenshots differ from main"


def thumb_grid(count):
    """(thumbnail width, columns) for a sheet of count screenshots."""
    return (SMALL_THUMB_WIDTH, SMALL_COLUMNS) if count > MANY else (THUMB_WIDTH, COLUMNS)


def layout(sizes, columns=COLUMNS, thumb_width=THUMB_WIDTH):
    """sizes: [(w, h)] of thumbnails. Returns ([(x, y)], sheet_w, sheet_h)."""
    cols = max(1, min(columns, len(sizes)))
    width = PAD + cols * (thumb_width + PAD)
    positions, y = [], TITLE_HEIGHT
    for start in range(0, len(sizes), cols):
        row = sizes[start:start + cols]
        for i in range(len(row)):
            positions.append((PAD + i * (thumb_width + PAD), y))
        y += max(h for _, h in row) + LABEL_HEIGHT + PAD
    return positions, width, y


def pixel_hash(path):
    from PIL import Image

    with Image.open(path) as im:
        return hashlib.sha256(im.convert("RGBA").tobytes()).hexdigest()


def get_json(url):
    req = urllib.request.Request(url, headers={"Accept": "application/json",
                                               "User-Agent": "drivelift-evidence-sheets"})
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def pipeline_revision(pipeline):
    revision = (pipeline.get("vcs") or {}).get("revision")
    if revision:
        return revision
    app = (pipeline.get("trigger_parameters") or {}).get("github_app") or {}
    return app.get("checkout_sha") or app.get("commit_sha")


def main_baseline(slug, fetch=get_json, max_pipelines=20):
    """Returns (hashes, revision) from the newest main build that stored them, or (None, None)."""
    pipelines = fetch(f"{CIRCLE_API}/project/{slug}/pipeline?branch=main").get("items", [])
    for pipeline in pipelines[:max_pipelines]:
        for workflow in fetch(f"{CIRCLE_API}/pipeline/{pipeline['id']}/workflow").get("items", []):
            for job in fetch(f"{CIRCLE_API}/workflow/{workflow['id']}/job").get("items", []):
                if job.get("name") != SHEET_JOB or job.get("status") != "success":
                    continue
                artifacts = fetch(f"{CIRCLE_API}/project/{slug}/{job['job_number']}/artifacts")
                for artifact in artifacts.get("items", []):
                    if artifact.get("path") == HASHES_ARTIFACT:
                        return fetch(artifact["url"]), pipeline_revision(pipeline)
    return None, None


def font(size):
    from PIL import ImageFont

    try:
        return ImageFont.load_default(size=size)
    except TypeError:
        return ImageFont.load_default()


def render(root, items, title, out_path):
    from PIL import Image, ImageDraw

    thumb_width, columns = thumb_grid(len(items))
    thumbs = []
    for name, tag in items:
        with Image.open(root / name) as im:
            im = im.convert("RGB")
            height = max(1, round(im.height * thumb_width / im.width))
            thumbs.append((im.resize((thumb_width, height), Image.LANCZOS), name, tag))
    positions, width, height = layout([t[0].size for t in thumbs], columns, thumb_width)
    sheet = Image.new("RGB", (width, height), (24, 26, 31))
    draw = ImageDraw.Draw(sheet)
    draw.text((PAD, 20), title, fill=(235, 238, 245), font=font(24))
    small = font(15 if thumb_width == THUMB_WIDTH else 11)
    for (thumb, name, tag), (x, y) in zip(thumbs, positions):
        sheet.paste(thumb, (x, y))
        label = name[:-4].rpartition("-")[0]
        while len(label) > 4 and draw.textlength(label, font=small) > thumb.width:
            label = label[:-4] + "..."
        draw.text((x, y + thumb.height + 6), label, fill=(220, 224, 232), font=small)
        if tag:
            draw.text((x, y + thumb.height + 24), tag, fill=(255, 196, 92), font=small)
    sheet.save(out_path)


def main():
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    root, out = Path(sys.argv[1]), Path(sys.argv[2])
    out.mkdir(parents=True, exist_ok=True)
    names = [p.relative_to(root).as_posix() for p in root.rglob("*.png")]
    current = {n: pixel_hash(root / n) for n in names}
    (out / HASHES).write_text(json.dumps(current, indent=1, sort_keys=True), encoding="utf-8")

    sha = os.environ.get("CIRCLE_SHA1", "")
    baseline, base_rev = None, None
    if os.environ.get("CIRCLE_BRANCH", "") != "main":
        try:
            baseline, base_rev = main_baseline(os.environ.get("EVIDENCE_CIRCLE_SLUG", DEFAULT_SLUG))
        except Exception as e:  # The sheets still work without a baseline; they show everything.
            print(f"Could not read the main baseline: {e}")
    if baseline:
        print(f"Comparing with the main build of {base_rev}.")
    else:
        print("No main baseline: each sheet shows every screenshot of its variant.")

    for variant, group in group_by_variant(names).items():
        if not group:
            raise SystemExit(f"No {variant} screenshots in {root}; cannot make its sheet.")
        items, summary = select(group, current, baseline)
        base_note = f" @ {base_rev[:7]}" if baseline and base_rev else ""
        title = f"DriveLift {sha[:12]}  {variant}:  {summary}{base_note}"
        render(root, items, title, out / f"_sheet-{variant}.png")
        print(f"_sheet-{variant}.png: {summary}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
