# Release signing

DriveLift that goes on a phone is a release build: not debuggable, and signed with a private key
that only the owner holds. CircleCI builds it unsigned, tests it on an emulator, and then the
`android-sign-release` job (main only) signs that same file.

The key, its password and its base64 form never go into this repository, a chat, an issue or a
pull request. This repository is public.

## 1. Make the key (PowerShell, on a computer you control)

Needs `keytool`, which comes with any Java or Android Studio install. No administrator rights.
If `keytool` is not found, use `& "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe"`.

```powershell
New-Item -ItemType Directory -Force D:\DriveLiftKey
keytool -genkeypair -keystore D:\DriveLiftKey\drivelift-release.p12 -storetype PKCS12 -alias drivelift -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=DriveLift"
```

It asks for a password twice. Use a long one and keep it in a password manager. Keep a second
copy of the `.p12` file somewhere safe: without it, updates cannot install over the app.

## 2. Give it to CircleCI (CircleCI website)

In PowerShell, copy the file as text to the clipboard:

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("D:\DriveLiftKey\drivelift-release.p12")) | Set-Clipboard
```

Then in CircleCI: **Organization Settings**, **Contexts**, **Create Context**, name it
`drivelift-signing`. In it:

1. **Add environment variable** `DRIVELIFT_KEYSTORE_BASE64`, paste the clipboard.
2. **Add environment variable** `DRIVELIFT_KEYSTORE_PASSWORD`, type the password.
3. **Add expression restriction**: `pipeline.git.branch == "main"`.

Also check **Project Settings**, **Advanced**: passing secrets to builds from forked pull
requests stays off. Clear the clipboard afterwards (`Set-Clipboard -Value " "`), and remove the
entry from Windows clipboard history if that is on.

## 3. Register the key with Google (Google Cloud Console website)

Print the fingerprint in PowerShell:

```powershell
keytool -list -v -keystore D:\DriveLiftKey\drivelift-release.p12 -alias drivelift
```

In the DriveLift project: **APIs & Services**, **Credentials**, **Create credentials**,
**OAuth client ID**, type **Android**, package `com.drivelift.app`, SHA-1 the value just printed.
This covers Drive and the Google Photos picker. After the new build signs in to Drive, delete the
old Android client (SHA-1 `48:CF:B2:...:58:6C`): its key is public.

## 4. Install

The new key cannot update an app signed with the old one. Move everything out of the vault,
uninstall DriveLift, then install `drivelift-release.apk` from the `android-sign-release` job of
the newest run on main.
