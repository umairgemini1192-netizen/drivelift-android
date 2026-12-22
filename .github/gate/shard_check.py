"""Splits the unit tests over android-build's parallel runs, and proves no test class was left out.

android-build runs on two machines at once. Each one asks CircleCI for its share of the test
classes (split by past timings) and runs only those. Splitting by class name could silently drop a
class whose name does not match its file, so the evidence job checks the union afterwards.

usage:
  shard_check.py classes            print every test class, one per line, for `circleci tests split`
  shard_check.py verify <dir>       fail unless every test class ran on some machine; <dir> holds
                                    each machine's ran-classes file (one class per line)
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
TEST_SRC = ROOT / "app" / "src" / "test" / "java"
TOP_CLASS = re.compile(r"^(?:internal |open |abstract )?class (\w+)", re.M)


def test_classes(src=TEST_SRC):
    """Returns (classes, problems). A test file must hold one top-level class named as the file."""
    classes, problems = [], []
    for path in sorted(src.rglob("*.kt")):
        text = path.read_text(encoding="utf-8")
        if "@Test" not in text:
            continue
        name = path.stem
        package = re.search(r"^package ([\w.]+)", text, re.M)
        fqcn = f"{package.group(1)}.{name}" if package else name
        tops = TOP_CLASS.findall(text)
        if tops != [name]:
            problems.append(f"{path.relative_to(src)}: expected one top-level class {name}, found "
                            f"{tops or 'none'}; the test split runs classes by file name.")
        classes.append(fqcn)
    return classes, problems


def verify(ran_dir, src=TEST_SRC):
    classes, problems = test_classes(src)
    ran = set()
    for f in Path(ran_dir).glob("*.txt"):
        ran.update(line.strip() for line in f.read_text(encoding="utf-8").splitlines() if line.strip())
    missing = [c for c in classes if c not in ran and not any(r.startswith(c + "$") for r in ran)]
    errors = problems + [f"{c} did not run on any machine." for c in missing]
    return classes, errors


def main(argv):
    if len(argv) >= 2 and argv[1] == "classes":
        classes, problems = test_classes()
        if problems:
            print("\n".join(problems), file=sys.stderr)
            return 1
        print("\n".join(classes))
        return 0
    if len(argv) >= 3 and argv[1] == "verify":
        classes, errors = verify(argv[2])
        if errors:
            print("\n".join(errors))
            return 1
        print(f"All {len(classes)} test classes ran.")
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
