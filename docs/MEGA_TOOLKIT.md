# MEGA SDK Toolkit (Stage 1, PR M1)

## Source and pin

- Repository: `https://github.com/meganz/sdk` (2-clause BSD licence)
- Tag: `v10.24.0`
- Full commit: `f9ca0dc74d922ce7925449bed3bc1941824c79c3`
- vcpkg commit: `9e593bb18ea69cc5095e012465dcd675a822ed0d` (MEGA's builtin-baseline)
- No code is copied from `github.com/meganz/android` (its licence does not permit copying into DriveLift).
- Owner approval: 29 December 2026 (recorded in `docs/AI_CONTEXT.md`). DriveLift contacts MEGA only after the user signs in to MEGA.

## App key check

Verified in `src/megaapi.cpp` at commit `f9ca0dc74d922ce7925449bed3bc1941824c79c3`:
both `MegaApi::MegaApi` constructors ignore the `appKey` parameter (`const char* /*appKey*/`).
DriveLift passes `null` and a plain user agent.

## Android `FileWrapper` proof

Verified in `meganz/sdk` at commit `f9ca0dc74d922ce7925449bed3bc1941824c79c3`:

1. `bindings/megaapi.i` (`JNI_OnLoad`): looks up `mega/privacy/android/data/filewrapper/FileWrapper`. When the class is missing, it clears the pending JNI exception (`ExceptionClear()`) and leaves `fileWrapper = nullptr`.
2. `include/mega/android/androidFileSystem.h`: `AndroidFileSystemAccess::isFileWrapperActive()` returns `fileWrapper != nullptr` (`false`).
3. `src/megaapi_impl.cpp` (`mega::createFSA()`): when `!AndroidFileSystemAccess::isFileWrapperActive(fsaccess.get())`, it falls back to `LinuxFileSystemAccess`.
4. `src/posix/fs.cpp`: `PosixFileSystemAccess::newfileaccess()` and `newdiraccess()` check `if (fileWrapper != nullptr)` and use `PosixFileAccess` and `PosixDirAccess` when `fileWrapper` is null.

Conclusion: plain POSIX file paths under app-private storage (`noBackupFilesDir`, `cacheDir`) avoid `FileWrapper` completely. No class under `mega.privacy.android.data.filewrapper` is needed.

## Manual GitHub Actions build

The workflow `.github/workflows/build-mega-toolkit.yml` runs only on `workflow_dispatch` (never on `push` or `pull_request`), with a boolean `publish` input defaulting to `false`:

- Split into two jobs: `build` runs with `contents: read` on `ubuntu-24.04`, and `publish` runs with `contents: write` only when `publish` is `true`. Downloaded and built code never shares a job with write permission.
- Every GitHub Action is pinned to a full 40-character commit SHA.
- Verifies the repository is `PUBLIC` before building.
- Installs Android NDK `27.1.12297006`, SWIG 4, CMake, Ninja, `autoconf-archive`, `curl`, `zip`, `unzip`, and bootstraps vcpkg pinned at `9e593bb18ea69cc5095e012465dcd675a822ed0d`.
- Builds `arm64-v8a` and `x86_64` from `--preset mega-android` with `CMAKE_BUILD_TYPE=Release`, `USE_LIBUV=OFF`, `ENABLE_SYNC=ON`, `ENABLE_CHAT=OFF`, `ENABLE_JAVA_BINDINGS=ON`, `ENABLE_MEDIA_FILE_METADATA=OFF`, `ANDROID_PLATFORM=30`, and `ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`. (`ENABLE_SYNC=ON` is MEGA's Android default and required to compile `AndroidDirNotify` without patching MEGA; DriveLift never calls sync.)
- Strips symbols with `llvm-strip --strip-unneeded`.
- Checks every `LOAD` segment alignment alone is at least `0x4000` (16 KB) via `.github/gate/mega_toolkit_checks.py align`.
- Checks `NEEDED` libraries via `.github/gate/mega_toolkit_checks.py needed` so `libmega.so` depends only on Android's own libraries (`libc.so`, `libm.so`, `libdl.so`, `liblog.so`, `libz.so`, `libandroid.so`, `libjnigraphics.so`) and never `libc++_shared.so`.
- Measures raw stripped `arm64-v8a/libmega.so` (DriveLift's APK stores native libraries uncompressed), prints the size report including the deflated size for information only, and enforces the 30 MB (31,457,280 bytes) cap on the raw stripped `arm64-v8a` size.
- Verifies `LICENSES.txt` includes `meganz/sdk` and every target vcpkg package recorded in `vcpkg_installed/vcpkg/info/*.list` for `arm64-android-mega` and `x64-android-mega` via `.github/gate/mega_toolkit_checks.py licenses-dir` (ignoring host triplets and CMake-only share folders like `unofficial-sodium` and `unofficial-sqlite3`).
- Uploads `mega-toolkit-f9ca0dc74d92.zip`, `SHA256SUMS.txt`, and `LICENSES.txt` as a workflow artifact retained for 7 days.
- When `publish` is `true`, the `publish` job checks that tag `mega-toolkit-f9ca0dc74d92` does not already exist, verifies the downloaded zip matches the `zip_sha256` output from `build`, and creates the pre-release.

Note: Run the first workflow dispatch with `publish` set to `false` so the owner can review the size report before publishing. After this file is on `main`, a corrected copy on another branch can be started from that branch, so a failed first build needs no extra merge.

## Gradle verification

`gradle/mega-toolkit.gradle.kts` reads `gradle/mega-toolkit.properties` and registers `verifyMegaToolkit`:

- When `assetSha256` is empty, it deletes any previously downloaded zip and the `unpacked` folder, then skips downloading.
- It validates the 64-character hex SHA-256 format before downloading anything.
- It deletes the `.part` file on every failure.
- It rejects any zip entry that escapes `unpacked/` (zip-slip protection).

## Notes for M3

- With the web server off, do not rely on MEGA's hand-written Java helpers (`MegaApiJava` and others). M3 uses the generated classes in the jar directly, and keeps a strong reference to every listener until its call has finished.
- The generated `megaJNI` class ends the whole app (`System.exit`) when `libmega.so` is missing. M3 must first call `System.loadLibrary("mega")` itself inside a `try`, and hide MEGA when that fails, before touching any `nz.mega.sdk` class.
- Without `FileWrapper` only plain file paths work, not `content://` addresses. Save to phone downloads into the app's own cache first, then the existing save code moves it to the phone's storage.
- From the moment M3 uses the toolkit, an empty `assetSha256` must fail the build, not skip.
- After this file is on `main`, a corrected copy on another branch can be started from that branch, so a failed first build needs no extra merge.
