# MEGA SDK Toolkit (Stage 1, PR M1)

## Source and pin

- Repository: `https://github.com/meganz/sdk` (2-clause BSD licence)
- Tag: `v10.24.0`
- Full commit: `f9ca0dc74d922ce7925449bed3bc1941824c79c3`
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

The workflow `.github/workflows/build-mega-toolkit.yml` runs only on `workflow_dispatch` (never on `push` or `pull_request`):

- Verifies the repository is `PUBLIC` before running.
- Verifies the pre-release tag `mega-toolkit-f9ca0dc74d92` does not already exist.
- Installs Android NDK `27.1.12297006`, SWIG 4, CMake, Ninja, and bootstraps vcpkg on the CI runner.
- Builds only `arm64-v8a` and `x86_64` from `--preset mega-android` with `CMAKE_BUILD_TYPE=Release`, `USE_LIBUV=OFF`, `ENABLE_SYNC=OFF`, `ENABLE_CHAT=OFF`, `ENABLE_JAVA_BINDINGS=ON`, `ENABLE_MEDIA_FILE_METADATA=OFF`, `ANDROID_PLATFORM=30`, `ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`, and `-Wl,-z,max-page-size=16384`.
- Strips symbols with `llvm-strip --strip-unneeded`.
- Checks every `LOAD` segment alignment is at least `0x4000` (16 KB) via `llvm-readelf -l`.
- Measures raw and APK-compressed (deflate level 6) size of `arm64-v8a/libmega.so`, failing if compressed size exceeds 30 MB (31,457,280 bytes).
- Packages `jniLibs/`, `libs/mega-sdk-java.jar`, and `LICENSES.txt` (MEGA 2-clause BSD, vendored SDK `third_party/` notices including `zxcvbn-c`, and all vcpkg `copyright` files) into `mega-toolkit-f9ca0dc74d92.zip` with `SHA256SUMS.txt`.
- Publishes a GitHub pre-release named `mega-toolkit-f9ca0dc74d92`.

Note: GitHub Actions only allows triggering a `workflow_dispatch` workflow once `.github/workflows/build-mega-toolkit.yml` exists on the default branch (`main`). After PR M1 is reviewed and merged to `main`, trigger the workflow manually from the Actions tab (or `gh workflow run build-mega-toolkit.yml`), inspect the size report, and paste the published `mega-toolkit-f9ca0dc74d92.zip` SHA-256 into `gradle/mega-toolkit.properties`.

## Gradle verification

`gradle/mega-toolkit.gradle.kts` reads `gradle/mega-toolkit.properties` and registers `verifyMegaToolkit`. When `assetSha256` is populated, it downloads the pre-release archive, verifies its SHA-256 strictly, deletes any mismatched file, and refuses to proceed with a `GradleException` on mismatch. Until the first manual workflow run publishes the pre-release and `assetSha256` is filled in, normal app builds remain unchanged.
