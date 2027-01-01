"""Checks for the built MEGA SDK native library and licence bundle."""
from pathlib import Path
import re
import sys

MIN_LOAD_ALIGN = 0x4000
ALLOWED_NEEDED_LIBS = frozenset(
    {
        "libc.so",
        "libm.so",
        "libdl.so",
        "liblog.so",
        "libz.so",
        "libandroid.so",
        "libjnigraphics.so",
    }
)


def parse_load_alignments(readelf_l_output: str) -> list[int]:
    """Return the alignment value of each LOAD program header line on its own."""
    aligns: list[int] = []
    for line in readelf_l_output.splitlines():
        parts = line.split()
        if parts[:1] == ["LOAD"]:
            aligns.append(int(parts[-1], 16))
    return aligns


def check_16kb_alignment(readelf_l_output: str, abi: str) -> list[int]:
    """Verify every LOAD segment has alignment >= 0x4000 (16 KB)."""
    aligns = parse_load_alignments(readelf_l_output)
    if not aligns:
        raise ValueError(f"No LOAD segments found for {abi}")
    bad = [hex(a) for a in aligns if a < MIN_LOAD_ALIGN]
    if bad:
        raise ValueError(f"{abi} has LOAD segments below 16 KB (0x4000): {bad}")
    return aligns


def parse_needed_libs(readelf_d_output: str) -> list[str]:
    """Extract shared library names from llvm-readelf -d output."""
    return re.findall(r"\(NEEDED\)\s+Shared library:\s+\[([^\]]+)\]", readelf_d_output)


def check_needed_libs(readelf_d_output: str, abi: str) -> list[str]:
    """Verify libmega.so depends only on allowed Android system libraries."""
    needed = parse_needed_libs(readelf_d_output)
    if not needed:
        raise ValueError(f"No NEEDED entries found for {abi}")
    if "libc++_shared.so" in needed:
        raise ValueError(f"{abi} must not depend on libc++_shared.so")
    unexpected = sorted(set(needed) - ALLOWED_NEEDED_LIBS)
    if unexpected:
        raise ValueError(f"{abi} has unexpected NEEDED libraries: {unexpected}")
    return needed


DEFAULT_TARGET_TRIPLETS = ("arm64-android-mega", "x64-android-mega")


def find_target_vcpkg_packages(
    workdir: Path,
    target_triplets: tuple[str, ...] = DEFAULT_TARGET_TRIPLETS,
) -> list[str]:
    """Read installed package names from vcpkg_installed/vcpkg/info/<pkg>_<ver>_<triplet>.list.

    Only considers the requested Android target triplets (ignoring host triplets and CMake-only
    share folders such as unofficial-sodium and unofficial-sqlite3). Fails if any requested
    triplet has no .list files.
    """
    packages: set[str] = set()
    found_triplets: set[str] = set()
    for list_file in sorted(workdir.glob("**/vcpkg_installed/vcpkg/info/*.list")):
        stem = list_file.stem
        for triplet in target_triplets:
            suffix = f"_{triplet}"
            if stem.endswith(suffix):
                name_and_ver = stem[: -len(suffix)]
                if "_" in name_and_ver:
                    pkg = name_and_ver.split("_", 1)[0]
                    if pkg:
                        packages.add(pkg)
                        found_triplets.add(triplet)
    missing = [t for t in target_triplets if t not in found_triplets]
    if missing:
        raise ValueError(f"No vcpkg .list files found for target triplet(s): {missing}")
    return sorted(packages)


def check_licenses_from_vcpkg_info(
    licenses_text: str,
    workdir: Path,
    target_triplets: tuple[str, ...] = DEFAULT_TARGET_TRIPLETS,
) -> list[str]:
    """Verify LICENSES.txt covers MEGA and every target package recorded by vcpkg."""
    packages = find_target_vcpkg_packages(workdir, target_triplets)
    check_licenses_file(licenses_text, packages)
    return packages


def check_licenses_file(licenses_text: str, expected_vcpkg_packages: list[str]) -> None:
    """Verify LICENSES.txt includes MEGA and every vcpkg package installed for the target."""
    headers = [
        line.strip()
        for line in licenses_text.splitlines()
        if line.startswith("=== ")
    ]
    if not any(h.startswith("=== meganz/sdk ") for h in headers):
        raise ValueError("LICENSES.txt is missing an entry for meganz/sdk")
    for pkg in expected_vcpkg_packages:
        needle = f"/share/{pkg}/copyright"
        if not any(needle in h for h in headers):
            raise ValueError(f"LICENSES.txt is missing licence entry for vcpkg package: {pkg}")


def _main(argv: list[str]) -> int:
    if len(argv) < 4:
        print(
            "Usage:\n"
            "  mega_toolkit_checks.py align <readelf-l-file> <abi>\n"
            "  mega_toolkit_checks.py needed <readelf-d-file> <abi>\n"
            "  mega_toolkit_checks.py licenses <licenses-file> <pkg1> [pkg2 ...]\n"
            "  mega_toolkit_checks.py licenses-dir <licenses-file> <workdir> [triplet1 ...]",
            file=sys.stderr,
        )
        return 2
    cmd = argv[1]
    if cmd == "align":
        text = Path(argv[2]).read_text(encoding="utf-8")
        abi = argv[3]
        aligns = check_16kb_alignment(text, abi)
        print(f"{abi} LOAD segment alignments: {[hex(a) for a in aligns]}")
        return 0
    if cmd == "needed":
        text = Path(argv[2]).read_text(encoding="utf-8")
        abi = argv[3]
        needed = check_needed_libs(text, abi)
        print(f"{abi} NEEDED libraries: {needed}")
        return 0
    if cmd == "licenses":
        text = Path(argv[2]).read_text(encoding="utf-8")
        pkgs = argv[3:]
        check_licenses_file(text, pkgs)
        print(f"LICENSES.txt covers meganz/sdk and {len(pkgs)} vcpkg package(s)")
        return 0
    if cmd == "licenses-dir":
        text = Path(argv[2]).read_text(encoding="utf-8")
        workdir = Path(argv[3])
        triplets = tuple(argv[4:]) if len(argv) > 4 else DEFAULT_TARGET_TRIPLETS
        pkgs = check_licenses_from_vcpkg_info(text, workdir, triplets)
        print(f"LICENSES.txt covers meganz/sdk and {len(pkgs)} vcpkg target package(s): {pkgs}")
        return 0
    print(f"Unknown command: {cmd}", file=sys.stderr)
    return 2


if __name__ == "__main__":
    try:
        raise SystemExit(_main(sys.argv))
    except ValueError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        raise SystemExit(1)
