# How updates work now (modules)

The app is split in two parts:
- **Core** (the APK): camera, tracking, menus, networking. Installed once, changes rarely.
- **Game modules** (a small .jar): all the games (everything in `app/src/main/kotlin/com/razcorp/posetest/games/`).
  Updated without reinstalling. Android's signing rules do not apply to modules, so "signature mismatch" can not happen.

The built-in games inside the app are always the fallback - a bad module can never break the app. If a module
crashes, it is switched off automatically and the built-in games come back.

## One-time: install the new core
Install this version's APK once on the TV and once on the phone (from the Actions artifact `apks-and-modules`).
Uninstall the old app first if Android says "signature mismatch".

## Publishing a game update (what you do)
1. Change anything in the `games/` folder.
2. In `games/Catalog.kt` raise `MODULE_VERSION` (e.g. 11 -> 12).
3. Push. GitHub builds the module and publishes a Release (the repo must be public).

## Getting the update on the devices
- **TV from GitHub:** Settings > Updates (first press checks, second press installs). The new games load immediately,
  no restart. Also checked quietly at launch, with a hint on the main menu.
- **Phone from GitHub:** Update > Update games from GitHub.
- **Phone to TV, automatic:** when the phone connects and has newer games than the TV, it sends them by itself.
  The first time the phone asks for the TV's **pairing PIN** (shown on the TV under Settings > Version info).
  After that it is automatic. Wrong PIN 3 times = locked for a minute.
- **Phone to TV, manual:** Update > Send my games to the TV now.

## Version info
TV: Settings > Version info shows the core version, game-module version (built-in / downloaded), pairing PIN, last check.

## When the core itself must change
Only needed for camera, tracking, menu or network changes. Bump `versionCode` in `app/build.gradle.kts` and reinstall the APK
(adb or normal install). Optional over-the-air core updates need a fixed signing key (secrets KEYSTORE_B64, KEYSTORE_PASSWORD,
KEY_ALIAS, KEY_PASSWORD, see the old instructions in git history). If you change `CORE_API` in ModuleManager.kt, old modules stop loading.

## Troubleshooting
- "No release yet": push to the main branch and wait for the Actions run to finish (Releases appear on the repo's front page).
- "Needs a newer app": the module needs a newer core; reinstall the APK.
- Update not found: check the repo is public and `Updater.REPO` in Updater.kt matches your repo name.
