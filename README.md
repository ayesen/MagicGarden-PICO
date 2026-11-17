# Magic Garden - V4 source snapshot

**This repository is a source-only snapshot for review.** It matches the V4
submission build, development commit `25e61fd` (November 16, 2026). It is not
the development repository: it has no development history, internal notes or
build outputs. Confidential - PICO NDA; no open-source license is granted.

## What Magic Garden is

Magic Garden is a spatial productivity garden for PICO OS 6, written as a
native Android/Kotlin app on the PICO Spatial SDK. You finish To-Do tasks and
Pomodoro focus sessions; that work nourishes a Magic Tree; the Magic Tree
grows seeds that unlock new things for your garden, including Ivy you draw on
your walls. It runs as a Shared Space volume (the workspace) and as a Full
Space room garden, with the same tasks, timer and progress in both.

## Main features in V4

- **Three plants.** To-Do Tree (task list), Pomodoro Plant (25-minute focus
  timer, unlocked by the first seed) and Magic Tree (progress and rewards).
  Each plant can be moved and has its own panel.
- **Magic Tree rune ring.** A ring of runes on the trunk fills as work is
  finished. When it is full it glows, and a seed floats in the hollow.
  Claim Seed plays a short seed animation and grants the reward.
- **Rewards.** An external reward table
  (`app/src/main/assets/config/magic-tree-rewards.json`) defines what each
  seed unlocks. Progress is saved and survives restarts.
- **Shared Space and Full Space.** "Enter Garden" and "Back to Workspace"
  switch between the workspace volume and the room garden.
- **Wall Ivy (Full Space).** Draw Ivy on a detected wall with a controller;
  stems and leaves grow along the stroke. Erase removes a whole stroke with a
  reverse-growth animation. Strokes are saved and restored. The Ivy toolbar
  shows a one-line reason when planting cannot work.
- **Faster loading.** Plant models are loaded once per process and reused
  across both spaces.
- **Readability and comfort.** Light text roles on the dark panels, and lower
  default heights for the menus.
- **Name and icon.** The app is called "Magic Garden" and has its own layered
  launcher icon.

Known limits: everything was developed and checked in the PICO Emulator
6.1.0. Ivy drawing and performance are not yet verified on a physical
headset. This is a debug build with a developer (DEV) panel.

## Build

Requirements: JDK 21, Android SDK with API 35, and access to the PICO Spatial
SDK dependencies (BOM 6.1.9; resolved by Gradle, not checked in). The project
uses Gradle 8.13, Android Gradle Plugin 8.13.2 and Kotlin 2.1.20 through the
included wrapper.

Set `ANDROID_HOME`, or create an ignored `local.properties` with `sdk.dir`
for your machine, then run from the repository root:

```
gradlew.bat assembleDebug
gradlew.bat :app:testDebugUnitTest
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.
Package `com.ivory.magicgardenspatial`, version 1.0 (code 1), minimum and
target API 35, ABI arm64-v8a.

## Install

Use a PICO OS 6 Spatial device or the PICO Emulator with developer mode
enabled:

```
adb -s <DEVICE_SERIAL> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <DEVICE_SERIAL> shell am start -n com.ivory.magicgardenspatial/.platform.LaunchActivity
```

Ivy needs controllers and a completed room setup with at least one detected
wall, and must first be unlocked at the Magic Tree.

## What this snapshot contains and leaves out

Contains: application source, JVM and instrumented test source, build
configuration, the Gradle wrapper and the project's own models, textures and
icon artwork, all taken from development commit `25e61fd`.

Left out, the same categories as the first snapshot in this repository:

- development notes, handoff documents, agent/tool guidance and asset scripts;
- SDK template leftovers (example tests, a sample model, the unused template
  adaptive icon, one unused template string, template comments in the
  manifest);
- one test that replays a recorded SDK input trace, and the trace itself;
- keys, local SDK configuration, user saves, build outputs and submission
  archives.

Because of these omissions, an APK built from this snapshot will not be
byte-identical to the submitted APK. The submitted APK was built from the
full development tree at `25e61fd`. This snapshot was not built separately
before publishing.
