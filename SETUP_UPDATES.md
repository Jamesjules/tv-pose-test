# One-time setup for in-app updates

Android only installs an update if it is signed with the SAME key as the installed app.
GitHub builds use a throw-away key unless you give them a fixed one. Do this once:

## 1. Create your signing key (PowerShell, needs a JDK - e.g. Eclipse Temurin 17)
    keytool -genkeypair -v -keystore poseplay.jks -alias poseplay -keyalg RSA -keysize 2048 -validity 10000
Pick a password and remember it. KEEP poseplay.jks SAFE (back it up). If you lose it, users must uninstall and reinstall.

## 2. Turn it into text and copy it
    [Convert]::ToBase64String([IO.File]::ReadAllBytes("poseplay.jks")) | Set-Clipboard

## 3. Add 4 secrets on GitHub
Repo > Settings > Secrets and variables > Actions > New repository secret:
- KEYSTORE_B64      = paste (Ctrl+V)
- KEYSTORE_PASSWORD = the password you chose
- KEY_ALIAS         = poseplay
- KEY_PASSWORD      = the same password (or the key password if you set a different one)

## 4. Push, then install the first signed build manually (one time)
The next push builds a signed APK and publishes it as a GitHub Release.
Uninstall the old Pose Play from TV and phone once, then install the new APK (adb install / normal install).

## 5. From now on
- Change versionCode and versionName in app/build.gradle.kts, edit RELEASE_NOTES.md, push.
- A new Release appears. On the TV: Settings > Updates. On the phone: Update > pick an option.
- The repo must be public (or the app can not read the releases).
- First time only: Android asks to allow "Install unknown apps" for Pose Play.
