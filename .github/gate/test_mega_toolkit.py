"""Checks for the manual MEGA SDK toolkit workflow, ELF checks, and Gradle verifier config."""
from pathlib import Path
import re
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(Path(__file__).resolve().parent))
import mega_toolkit_checks as checks  # noqa: E402

WORKFLOW = ROOT / ".github" / "workflows" / "build-mega-toolkit.yml"
PROPS = ROOT / "gradle" / "mega-toolkit.properties"
GRADLE_SCRIPT = ROOT / "gradle" / "mega-toolkit.gradle.kts"
PINNED_COMMIT = "f9ca0dc74d922ce7925449bed3bc1941824c79c3"
PINNED_TAG = "v10.24.0"

GOOD_READELF_L = """\
Elf file type is DYN (Shared object file)
Program Headers:
  Type           Offset   VirtAddr           PhysAddr           FileSiz  MemSiz   Flg Align
  LOAD           0x000000 0x0000000000000000 0x0000000000000000 0x001234 0x001234 R E 0x4000
  LOAD           0x004000 0x0000000000004000 0x0000000000004000 0x000500 0x000800 RW  0x4000
  DYNAMIC        0x004100 0x0000000000004100 0x0000000000004100 0x000200 0x000200 RW  0x8
"""

BAD_4K_READELF_L = """\
Program Headers:
  Type           Offset   VirtAddr           PhysAddr           FileSiz  MemSiz   Flg Align
  LOAD           0x000000 0x0000000000000000 0x0000000000000000 0x001234 0x001234 R E 0x4000
  LOAD           0x001000 0x0000000000001000 0x0000000000001000 0x000500 0x000800 RW  0x1000
  DYNAMIC        0x001100 0x0000000000001100 0x0000000000001100 0x000200 0x000200 RW  0x8
"""

NO_LOAD_READELF_L = """\
Program Headers:
  Type           Offset   VirtAddr           PhysAddr           FileSiz  MemSiz   Flg Align
  DYNAMIC        0x001100 0x0000000000001100 0x0000000000001100 0x000200 0x000200 RW  0x8
"""


class MegaToolkitConfigTest(unittest.TestCase):
    def test_workflow_is_manual_only_with_publish_input(self):
        text = WORKFLOW.read_text(encoding="utf-8")
        on_match = re.search(r"(?m)^on:\n((?:  .*\n|\n)+)", text)
        self.assertIsNotNone(on_match, "Workflow must declare an on: block")
        on_block = on_match.group(1)
        self.assertIn("workflow_dispatch:", on_block)
        self.assertIn("publish:", on_block)
        self.assertIn("default: false", on_block)
        self.assertNotIn("push:", on_block)
        self.assertNotIn("pull_request:", on_block)

    def test_workflow_splits_build_and_publish_and_pins_versions(self):
        text = WORKFLOW.read_text(encoding="utf-8")
        self.assertIn("runs-on: ubuntu-24.04", text)
        self.assertIn("timeout-minutes: 180", text)
        self.assertIn("persist-credentials: false", text)
        self.assertIn(f"MEGA_SDK_TAG: {PINNED_TAG}", text)
        self.assertIn(f"MEGA_SDK_COMMIT: {PINNED_COMMIT}", text)
        self.assertIn("VCPKG_COMMIT: 9e593bb18ea69cc5095e012465dcd675a822ed0d", text)
        self.assertIn("autoconf-archive", text)
        self.assertIn("curl zip unzip", text)
        self.assertIn("-DENABLE_SYNC=ON", text)
        self.assertNotIn("-DENABLE_SYNC=OFF", text)
        self.assertIn("ENABLE_SYNC=ON", text)
        self.assertNotIn("ENABLE_SYNC=OFF", text)
        self.assertNotIn("CMAKE_SHARED_LINKER_FLAGS", text)
        self.assertNotIn("grep -qi \"zxcvbn\" \"${LIC_OUT}\" || true", text)
        self.assertIn("MAX_ARM64_RAW_BYTES: 31457280", text)
        self.assertIn("retention-days: 7", text)
        self.assertIn("mega-toolkit-unchecked", text)
        self.assertIn("if: always()", text)
        self.assertIn("if: ${{ inputs.publish }}", text)
        self.assertIn("contents: read", text)
        self.assertIn("contents: write", text)
        self.assertIn("mega_toolkit_checks.py align", text)
        self.assertIn("mega_toolkit_checks.py needed", text)
        self.assertIn('mega_toolkit_checks.py licenses-dir "${LIC_OUT}" "${WORKDIR}" arm64-android-mega x64-android-mega', text)
        self.assertIn("actions/download-artifact@95815c38cf2ff2164869cbab79da8d1f422bc89e", text)
        self.assertIn("gh release view", text)
        self.assertIn("--prerelease", text)
        self.assertNotIn("meganz/android", text)
        for m in re.finditer(r"uses:\s+([^\s]+)", text):
            self.assertRegex(
                m.group(1),
                r"^[^@]+@[0-9a-f]{40}$",
                f"Action must be pinned to full 40-char SHA: {m.group(1)}",
            )

    def test_16kb_alignment_check(self):
        self.assertEqual([0x4000, 0x4000], checks.check_16kb_alignment(GOOD_READELF_L, "arm64-v8a"))
        with self.assertRaises(ValueError):
            checks.check_16kb_alignment(BAD_4K_READELF_L, "arm64-v8a")
        with self.assertRaises(ValueError):
            checks.check_16kb_alignment(NO_LOAD_READELF_L, "arm64-v8a")

    def test_needed_libs_check(self):
        good = (
            " 0x0000000000000001 (NEEDED) Shared library: [libc.so]\n"
            " 0x0000000000000001 (NEEDED) Shared library: [libm.so]\n"
            " 0x0000000000000001 (NEEDED) Shared library: [libdl.so]\n"
            " 0x0000000000000001 (NEEDED) Shared library: [liblog.so]\n"
            " 0x0000000000000001 (NEEDED) Shared library: [libz.so]\n"
        )
        self.assertEqual(["libc.so", "libm.so", "libdl.so", "liblog.so", "libz.so"], checks.check_needed_libs(good, "arm64-v8a"))
        with self.assertRaises(ValueError):
            checks.check_needed_libs(good + " (NEEDED) Shared library: [libc++_shared.so]\n", "arm64-v8a")
        with self.assertRaises(ValueError):
            checks.check_needed_libs(good + " (NEEDED) Shared library: [libfoo.so]\n", "arm64-v8a")

    def test_licenses_check(self):
        ok = (
            "=== meganz/sdk v10.24.0 (f9ca0dc74d922ce7925449bed3bc1941824c79c3) ===\nBSD\n"
            "=== build/vcpkg_installed/arm64-android/share/openssl/copyright ===\nApache\n"
        )
        checks.check_licenses_file(ok, ["openssl"])
        with self.assertRaises(ValueError):
            checks.check_licenses_file(ok, ["openssl", "curl"])
        with self.assertRaises(ValueError):
            checks.check_licenses_file("=== build/vcpkg_installed/arm64-android/share/openssl/copyright ===\nApache\n", ["openssl"])

    def test_licenses_from_vcpkg_info_mock_tree(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            info = root / "build-arm64-v8a" / "vcpkg_installed" / "vcpkg" / "info"
            share = root / "build-arm64-v8a" / "vcpkg_installed" / "arm64-android-mega" / "share"
            info.mkdir(parents=True)
            # CMake-only share folders with no copyright must be ignored.
            (share / "unofficial-sodium").mkdir(parents=True)
            (share / "unofficial-sqlite3").mkdir(parents=True)
            # Host triplet package must be ignored.
            (info / "hostpkg_1.0.0_x64-linux.list").write_text("", encoding="utf-8")
            # Real Android target packages using MEGA's overlay triplets.
            (info / "openssl_3.3.0_arm64-android-mega.list").write_text("", encoding="utf-8")
            (info / "curl_8.9.0_x64-android-mega.list").write_text("", encoding="utf-8")

            good_lic = (
                "=== meganz/sdk v10.24.0 (f9ca0dc74d922ce7925449bed3bc1941824c79c3) ===\nBSD\n"
                "=== build-arm64-v8a/vcpkg_installed/arm64-android-mega/share/openssl/copyright ===\nApache\n"
                "=== build-x86_64/vcpkg_installed/x64-android-mega/share/curl/copyright ===\ncurl\n"
            )
            found = checks.check_licenses_from_vcpkg_info(good_lic, root)
            self.assertEqual(["curl", "openssl"], found)

            missing_pkg_lic = (
                "=== meganz/sdk v10.24.0 (f9ca0dc74d922ce7925449bed3bc1941824c79c3) ===\nBSD\n"
                "=== build-arm64-v8a/vcpkg_installed/arm64-android-mega/share/openssl/copyright ===\nApache\n"
            )
            with self.assertRaises(ValueError):
                checks.check_licenses_from_vcpkg_info(missing_pkg_lic, root)

        # Stock triplets (without -mega) must fail.
        with tempfile.TemporaryDirectory() as stock_tmp:
            sroot = Path(stock_tmp)
            sinfo = sroot / "build-arm64-v8a" / "vcpkg_installed" / "vcpkg" / "info"
            sinfo.mkdir(parents=True)
            (sinfo / "openssl_3.3.0_arm64-android.list").write_text("", encoding="utf-8")
            (sinfo / "curl_8.9.0_x64-android.list").write_text("", encoding="utf-8")
            lic = (
                "=== meganz/sdk v10.24.0 ===\nBSD\n"
                "=== build-arm64-v8a/vcpkg_installed/arm64-android/share/openssl/copyright ===\nApache\n"
                "=== build-x86_64/vcpkg_installed/x64-android/share/curl/copyright ===\ncurl\n"
            )
            with self.assertRaisesRegex(ValueError, "arm64-android-mega"):
                checks.check_licenses_from_vcpkg_info(lic, sroot)

        # Only one of the two -mega triplets must fail and name the missing one.
        with tempfile.TemporaryDirectory() as one_tmp:
            oroot = Path(one_tmp)
            oinfo = oroot / "build-arm64-v8a" / "vcpkg_installed" / "vcpkg" / "info"
            oinfo.mkdir(parents=True)
            (oinfo / "openssl_3.3.0_arm64-android-mega.list").write_text("", encoding="utf-8")
            lic = (
                "=== meganz/sdk v10.24.0 ===\nBSD\n"
                "=== build-arm64-v8a/vcpkg_installed/arm64-android-mega/share/openssl/copyright ===\nApache\n"
            )
            with self.assertRaisesRegex(ValueError, "x64-android-mega"):
                checks.check_licenses_from_vcpkg_info(lic, oroot)

        with tempfile.TemporaryDirectory() as empty_tmp:
            with self.assertRaises(ValueError):
                checks.check_licenses_from_vcpkg_info(
                    "=== meganz/sdk v10.24.0 ===\nBSD\n",
                    Path(empty_tmp),
                )

    def test_properties_match_pinned_release(self):
        text = PROPS.read_text(encoding="utf-8")
        self.assertIn(f"megaSdkTag={PINNED_TAG}", text)
        self.assertIn(f"megaSdkCommit={PINNED_COMMIT}", text)
        self.assertIn("releaseTag=mega-toolkit-f9ca0dc74d92", text)
        self.assertIn(
            "releases/download/mega-toolkit-f9ca0dc74d92/mega-toolkit-f9ca0dc74d92.zip",
            text,
        )

    def test_gradle_script_cleans_on_empty_and_validates_before_download(self):
        text = GRADLE_SCRIPT.read_text(encoding="utf-8")
        self.assertIn("archiveFile.delete()", text)
        self.assertIn("unpackedDir.deleteRecursively()", text)
        self.assertIn("validateSha256Format(expectedSha256)", text)
        self.assertIn("tempFile.delete()", text)
        self.assertIn("SHA-256 mismatch", text)
        self.assertIn("GradleException", text)


if __name__ == "__main__":
    unittest.main()
