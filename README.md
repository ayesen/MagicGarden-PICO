# Magic Garden - 1.0.0 source snapshot

**This repository is a source-only snapshot for review.** Tag `v1.0.0` matches
the store-ready MVP build 1.0.0 (version code 2), development tag `v1.0.0`,
commit `a2b166c` (November 21, 2026). It replaces the earlier V4 snapshot
(`751bde3`). It is not the development repository: it has no development
history, internal notes or build outputs. Confidential - PICO NDA; no
open-source license is granted.

## What Magic Garden is

Magic Garden is a spatial productivity garden for PICO OS 6, written as a
native Android/Kotlin app on the PICO Spatial SDK. You finish To-Do tasks and
Pomodoro focus sessions; that work nourishes a Magic Tree; the Magic Tree
grows seeds that unlock new things for your garden, including Ivy you draw on
your walls. It runs as a Shared Space volume (the workspace) and as a Full
Space room garden, with the same tasks, timer and progress in both.

## New in 1.0.0

- **PICO Spatial SDK 6.2.8** (was 6.1.9).
- **Room-aware placement.** The app asks for spatial data access. On the
  first visit to the garden each plant is set on a detected surface in front
  of the player (desk or floor). While a plant is dragged, the surfaces it
  can stand on are highlighted, and it lands on the surface under the
  release point.
- **Ivy on a real headset.** Strokes stay continuous while the headset
  refines its wall estimate, plants no longer catch the painting ray, the
  toolbar stays in reach in front of walls, and A or X leaves the mode.
  Plant Ivy is locked until the Magic Ivy reward is claimed.
- **Timer.** A session keeps counting while the app is minimised or in the
  background and completes once. Only closing the app discards an unfinished
  session.
- **Release build.** Signed release variant without the developer panel.
  The guide no longer asks the player to visit the other space.

## Main features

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

Known limits: the Ivy, placement and release-build checks on a physical
headset were manual runs by the developer; automated native tests run in the
PICO Emulator. The first-launch guide and popup text and icons are first
drafts. The timer panel title still says "Pomodoro Potato Plant".

## Build

Requirements: JDK 21, Android SDK with API 35, and access to the PICO Spatial
SDK dependencies (BOM 6.2.8; resolved by Gradle, not checked in). The project
uses Gradle 8.13, Android Gradle Plugin 8.13.2 and Kotlin 2.1.20 through the
included wrapper.

Set `ANDROID_HOME`, or create an ignored `local.properties` with `sdk.dir`
for your machine, then run from the repository root:

```
gradlew.bat assembleDebug assembleRelease
gradlew.bat :app:testDebugUnitTest
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. The
debug variant contains the developer (DEV) panel; the release variant does
not. Package `com.ivory.magicgardenspatial`, version 1.0.0 (code 2), minimum
and target API 35, ABI arm64-v8a.

Release signing: the release variant is signed only when the four Gradle
properties `MAGIC_GARDEN_RELEASE_STORE_FILE`, `MAGIC_GARDEN_RELEASE_STORE_PASSWORD`,
`MAGIC_GARDEN_RELEASE_KEY_ALIAS` and `MAGIC_GARDEN_RELEASE_KEY_PASSWORD` are set
in the user-level Gradle properties. Without them the build writes
`app/build/outputs/apk/release/app-release-unsigned.apk`. No keystore or
password is part of this repository.

## Install

Use a PICO OS 6 Spatial device or the PICO Emulator with developer mode
enabled:

```
adb -s <DEVICE_SERIAL> install -r app/build/outputs/apk/debug/app-debug.apk
adb -s <DEVICE_SERIAL> shell am start -n com.ivory.magicgardenspatial/.platform.LaunchActivity
```

Ivy needs controllers, spatial data access and a completed room setup with at
least one detected wall, and must first be unlocked at the Magic Tree.

## What this snapshot contains and leaves out

Contains: application source, JVM and instrumented test source, build
configuration, the Gradle wrapper and the project's own models, textures and
icon artwork, all taken from development commit `a2b166c`.

Left out, the same categories as the earlier snapshots in this repository:

- development notes, handoff documents, agent/tool guidance and asset scripts;
- SDK template leftovers (example tests, a sample model, the unused template
  adaptive icon, one unused template string, template comments in the
  manifest);
- one test that replays a recorded SDK input trace, and the trace itself;
- keys, local SDK configuration, user saves, build outputs and submission
  archives.

Because of these omissions, an APK built from this snapshot will not be
byte-identical to the submitted APK. The submitted APK
(SHA-256 `d45d052f8227ae9765091c540fe281be30b4cb6ea721eedc47c1ccf9a4f5d1b3`)
was built from the full development tree at `a2b166c` and signed with the
developer's release key. This snapshot was built before publishing:
`assembleDebug`, `assembleRelease` and `:app:testDebugUnitTest` (622 tests) passed.
