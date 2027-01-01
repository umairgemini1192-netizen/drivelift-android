"""Integration test for the real gradle/mega-toolkit.gradle.kts verifyMegaToolkit task.

Creates a tiny throwaway Gradle project that applies gradle/mega-toolkit.gradle.kts against a
local file:// archive (no network access) and verifies:
  1. empty assetSha256 skips cleanly
  2. malformed assetSha256 fails before downloading
  3. wrong assetSha256 fails and deletes the .part file
  4. correct assetSha256 succeeds and unpacks the archive
  5. emptied assetSha256 after a correct run deletes the old zip and unpacked directory
  6. a zip entry containing "../" fails (zip-slip protection)

Named verify_*.py (not test_*.py) so Python-only CI jobs without Java/Gradle skip it.
"""
from __future__ import annotations

import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[2]
SCRIPT = ROOT / "gradle" / "mega-toolkit.gradle.kts"
GRADLEW = ROOT / ("gradlew.bat" if os.name == "nt" else "gradlew")


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(8192), b""):
            h.update(chunk)
    return h.hexdigest()


def run_verify(proj: Path, asset_url: str, asset_name: str, asset_sha: str) -> subprocess.CompletedProcess[str]:
    props = proj / "gradle" / "mega-toolkit.properties"
    props.write_text(
        f"assetUrl={asset_url}\n"
        f"assetName={asset_name}\n"
        f"assetSha256={asset_sha}\n",
        encoding="utf-8",
    )
    cmd = [
        str(GRADLEW),
        "-p",
        str(proj),
        "verifyMegaToolkit",
        "--no-daemon",
        "--offline",
        "--console=plain",
    ]
    return subprocess.run(cmd, cwd=ROOT, capture_output=True, text=True, check=False)


def main() -> int:
    with tempfile.TemporaryDirectory(prefix="mega-toolkit-gradle-test-") as tmp:
        proj = Path(tmp) / "proj"
        (proj / "gradle").mkdir(parents=True)
        shutil.copy2(SCRIPT, proj / "gradle" / "mega-toolkit.gradle.kts")
        (proj / "settings.gradle.kts").write_text('rootProject.name = "mega-test"\n', encoding="utf-8")
        (proj / "build.gradle.kts").write_text('apply(from = "gradle/mega-toolkit.gradle.kts")\n', encoding="utf-8")

        good_zip = Path(tmp) / "good.zip"
        with zipfile.ZipFile(good_zip, "w") as zf:
            zf.writestr("jniLibs/arm64-v8a/libmega.so", b"synthetic")
        good_sha = sha256_file(good_zip)
        good_url = good_zip.as_uri()

        slip_zip = Path(tmp) / "slip.zip"
        with zipfile.ZipFile(slip_zip, "w") as zf:
            zf.writestr("../escape.txt", b"bad")
        slip_sha = sha256_file(slip_zip)
        slip_url = slip_zip.as_uri()

        out_dir = proj / "build" / "mega-toolkit"

        # 1. Empty skips cleanly
        r = run_verify(proj, good_url, "toolkit.zip", "")
        assert r.returncode == 0, f"empty failed: {r.stdout}\n{r.stderr}"
        assert not (out_dir / "toolkit.zip").exists(), "empty must not download"
        print("PASS 1/6: empty skips cleanly")

        # 2. Malformed fails before downloading
        r = run_verify(proj, "file:///does/not/exist.zip", "toolkit.zip", "not-a-sha256")
        assert r.returncode != 0, "malformed sha256 must fail"
        assert "invalid" in (r.stdout + r.stderr).lower(), f"unexpected error: {r.stderr}"
        assert not (out_dir / "toolkit.zip.part").exists()
        print("PASS 2/6: malformed fails before downloading")

        # 3. Wrong SHA fails and deletes .part
        r = run_verify(proj, good_url, "toolkit.zip", "0" * 64)
        assert r.returncode != 0, "wrong sha256 must fail"
        assert not (out_dir / "toolkit.zip.part").exists(), ".part file must be deleted on mismatch"
        assert not (out_dir / "toolkit.zip").exists()
        print("PASS 3/6: wrong SHA fails and deletes .part")

        # 4. Correct SHA succeeds and unpacks
        r = run_verify(proj, good_url, "toolkit.zip", good_sha)
        assert r.returncode == 0, f"correct failed: {r.stdout}\n{r.stderr}"
        assert (out_dir / "toolkit.zip").is_file()
        assert (out_dir / "unpacked" / "jniLibs" / "arm64-v8a" / "libmega.so").is_file()
        print("PASS 4/6: correct SHA succeeds and unpacks")

        # 5. Emptied after correct deletes old zip and unpacked dir
        r = run_verify(proj, good_url, "toolkit.zip", "")
        assert r.returncode == 0, f"emptied after correct failed: {r.stdout}\n{r.stderr}"
        assert not (out_dir / "toolkit.zip").exists(), "old zip must be deleted when emptied"
        assert not (out_dir / "unpacked").exists(), "unpacked dir must be deleted when emptied"
        print("PASS 5/6: emptied after correct cleans old files")

        # 6. Zip-slip entry fails
        r = run_verify(proj, slip_url, "slip.zip", slip_sha)
        assert r.returncode != 0, "zip-slip archive must fail"
        assert "unsafe zip entry" in (r.stdout + r.stderr).lower(), f"unexpected error: {r.stderr}"
        assert not (out_dir / "escape.txt").exists()
        print("PASS 6/6: zip-slip entry rejected")

    print("All 6 verifyMegaToolkit integration checks passed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
