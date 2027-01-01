# Offline Othello

An offline Reversi game for Android 8 and later, on 64-bit ARM, 32-bit ARM and x86-64 devices. The opponent is
[Edax](https://github.com/okuhara/edax-reversi-AVX), running natively on the phone. No network permission.

Includes a first-run tutorial, two-player games, play tests from any set-up position (an analysis board with an optional
computer opponent), past games with replay, favorites and export, lifetime statistics, light and dark themes, several
board themes, hardcore mode, and training tools: learning mode, move scores, an evaluation bar, live engine diagnostics,
game review with accuracy and move retries, and rated puzzles with a daily puzzle.

Each difficulty does a fixed amount of search, so it plays the same on any phone and only takes longer on a slower one.
There are 30 levels. Only levels 1 to 5 blunder badly; from level 6 up a level's deliberate slips cost a few discs at
most and never hand over a corner. `tools/level-ladder.md` places every level against simple reference programs.
The strongest levels open from a book converted from [Egaroucid](https://github.com/Nyanyan/Egaroucid)'s (see
`tools/opening-book`), keep thinking on the player's turn, and reuse exact endgame solves instead of solving again.

## Install on the phone

The ready-to-install APK is `dist/Offline-Othello-1.2.1.apk`. It installs over earlier 1.2 builds and keeps saved games and
statistics, since every version is signed with the same key. Builds from before 2026-11-29 were called `app.flipfield`,
so Android treats this as a different app: uninstall the old one to free its space, which deletes its saved data.

Without a computer:

1. Copy the APK to the phone (USB, cloud drive, etc.).
2. Open it in the Files app and allow your Files app to install unknown apps when prompted.

Or over USB with debugging enabled:

```bash
.toolchain/android-sdk/platform-tools/adb install -r dist/Offline-Othello-1.2.apk
```

## Build

Uses the JDK 17 on the PATH and the SDK and Gradle in `.toolchain/`. `GRADLE_USER_HOME` keeps downloads there too.

```bash
GRADLE_USER_HOME=.toolchain/gradle-home ANDROID_USER_HOME=.toolchain/android-user ./gradlew :app:assembleRelease
```

The release key is in `signing/`. Keep it: Android only accepts updates signed with the same key.

For Google Play, build a bundle with `:app:bundleRelease`. The listing text, graphics and checklist are in `store/`.

## Test

JVM rules and UI tests (a fake engine, no device needed):

```bash
GRADLE_USER_HOME=.toolchain/gradle-home ANDROID_USER_HOME=.toolchain/android-user ./gradlew :app:testDebugUnitTest
```

That run also draws every screen to `app/build/screens`, so the layout can be checked without a device.

To include the real engine in that run, build it for the computer first (needs Node on the PATH):

```bash
powershell -File tools/wasm-engine/build.ps1
```

`RealEngineTest` then plays full games, reviews, puzzles and analysis through the app's own code against the actual
Edax source compiled to WebAssembly, and checks every small enough position against an independent exact solver.
Without `engine.wasm` those tests are skipped.

Real engine tests, with a phone connected over USB:

```bash
GRADLE_USER_HOME=.toolchain/gradle-home ANDROID_USER_HOME=.toolchain/android-user ./gradlew :app:connectedDebugAndroidTest
```

The debug build installs as `app.offlineothello.debug`, beside an installed release copy, and the run removes it afterwards.

## Licence

GPL-3.0 (see `LICENSE`), because the app links Edax. Engine source is in `app/src/main/cpp/edax/` with its `LICENSE`; `UPSTREAM.txt`
records the exact commit. Evaluation weights in `app/src/main/assets/eval.dat` come from the Edax 4.4 release.
