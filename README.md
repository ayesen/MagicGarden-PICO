# Magic Garden - V4 source snapshot

**This repository is a source-only snapshot for review.** It matches the V4
submission build, development commit `751bde3` (November 17, 2026), which
replaces the earlier `25e61fd` snapshot. It is not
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

- **Three plants.** Magic Tree (progress and rewards), To-Do Tree (task
  list) and Pomodoro Plant (25-minute focus timer). Each plant can be moved
  and has its own panel.
- **Guided first launch (new in `751bde3`).** A new player starts with only
  the Magic Tree, which is ready with a first gift: the To-Do Tree. A short
  guide in the Magic Tree panel leads through adding and finishing a task,
  claiming the Pomodoro Plant and, after Magic Ivy, entering the garden to
  draw. The guide can be skipped and never claims or creates anything
  itself. Existing players keep their plants and do not see it.
- **Reward popups (new).** Each claim shows "You received ..." with an icon,
  the item name and one line. The new plant appears after Confirm; closing
  the app before Confirm loses nothing.
- **To-Do list (new).** Example task suggestions for an empty list. Finished
  tasks fade out and leave the list (they stay in the saved data, so a task
  cannot be rewarded twice). The header counts open tasks.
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
- **Readability and comfort.** Text colour is defined together with its
  background (light on the dark panels, dark on yellow and green controls
  and on the yellow task input), and the menus have lower default heights.
- **Name and icon.** The app is called "Magic Garden" and has its own layered
  launcher icon.

Known limits: everything was developed and checked in the PICO Emulator
6.1.0. Ivy drawing and performance are not yet verified on a physical
headset. The first-launch guide and popup text and icons are first drafts.
This is a debug build with a developer (DEV) panel.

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
icon artwork, all taken from development commit `751bde3`.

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
full development tree at `751bde3`. This snapshot was not built separately
before publishing.
