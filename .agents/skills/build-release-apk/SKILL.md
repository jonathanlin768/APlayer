---
name: build-release-apk
description: Build the APlayer normal Release APK when the user says “打个包”, asks to build/package a Release APK, or requests the normal release artifact. Do not use for Debug APKs, Google/Foss variants, App Bundles, or publishing.
---

# Build APlayer Release APK

From the repository root, run:

```powershell
.\gradlew.bat :app:assembleNormalRelease `
  "-Pandroid.injected.signing.store.file=$PWD\app\Debug.jks" `
  "-Pandroid.injected.signing.store.password=123456" `
  "-Pandroid.injected.signing.key.alias=Debug" `
  "-Pandroid.injected.signing.key.password=123456"
```

This deliberately reproduces the repository's existing normal Release artifact: a Release build signed with `app/Debug.jks`. It is for direct installation and is not a Play publishing build.

Do not run `clean` unless the user explicitly requests it. Do not substitute another product flavor, build type, or signing certificate.

After Gradle succeeds, locate the generated `*-normal-release.apk` under:

```text
app/build/outputs/apk/normal/release
```

Verify the APK exists and has a nonzero size. Report its absolute clickable path, size, modification time, and SHA-256 checksum. If the build fails or the APK is missing, report the failure instead of presenting an older artifact as newly built.
