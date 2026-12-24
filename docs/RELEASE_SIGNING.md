# Release signing

DriveLift that goes on a phone is a release build: not debuggable, and signed with a private key
that only the owner holds. CircleCI builds it unsigned, tests it on an emulator, and then the
`android-sign-release` job (main only) signs that same file.

The key, its password and its base64 form never go into this repository, a chat, an issue or a
pull request. This repository is public.

**Do steps 1 and 2 before the pull request that added this file is merged.** Without the
`drivelift-signing` context, the run on main fails and produces no installable app.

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
3. **Add expression restriction**: `pipeline.git.branch == "main" and not job.ssh.enabled`.
4. **Add project restriction**: the DriveLift project only.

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
This covers Drive and the Google Photos picker. Once every phone that runs DriveLift has moved to
the new build and signed in to Drive, delete the old Android client (SHA-1
`48:CF:B2:...:58:6C`): its key is public. Any phone still on an older build loses Drive sign-in
when you delete it.

## 4. Before uninstalling

The new key cannot update an app signed with the old one, so DriveLift has to be uninstalled once,
on each phone. Uninstalling deletes everything the app keeps for itself:

1. Move everything out of the vault and wait until it is empty.
2. Let transfers and downloads finish, including saves still on their way into the vault.
3. Export any edit drafts you want to keep.

You will also lose settings, app lock, X, Instagram and Facebook sign-ins, the record of what was
already imported from Google Photos (a new import can duplicate), and Auto Mode's pairing. Files
already in your phone's folders or in Drive stay.

## 5. Install

Install `drivelift-release.apk` from the `android-sign-release` job of the newest run on main.

1. Open your bank app before giving DriveLift any special access.
2. Then grant access one at a time (notification access, drawing over apps, accessibility, all
   files, usage access, battery, widgets and tiles). Android may first ask you to **Allow
   restricted settings** on DriveLift's App info page.
3. Connect Google Drive and set Auto Mode up again.
4. Auto Mode: the ready screen has **Stop the pairing from expiring**. An older DriveLift turned
   Android's expiry of debugging approvals off for the whole phone, and that setting survives
   uninstalling. Switch it off there to restore the expiry, or on to keep the pairing.
