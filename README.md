# Magic Garden - 1.1.0 source snapshot

**This repository is a source-only snapshot for review.** Tag `v1.1.0` matches
build 1.1.0 (version code 3), development commit `0212457`
(December 6, 2026). It replaces the 1.0.0 snapshot (tag `v1.0.0`). It is not
the development repository: it has no development history, internal notes or
build outputs. Confidential - PICO NDA; no open-source license is granted.
Third-party sounds, music and models are credited in `ATTRIBUTION.md`.

## What Magic Garden is

Magic Garden is a spatial productivity garden for PICO OS 6, written as a
native Android/Kotlin app on the PICO Spatial SDK. You finish To-Do tasks and
Pomodoro focus sessions; that work nourishes a Magic Tree; the Magic Tree
grows seeds that unlock new things for your garden. It runs as a Shared Space
volume (the Workspace), as a Full Space garden in your real room, and as a
fully virtual Immersive Garden, with the same tasks, timer and progress in
all of them.

## New in 1.1.0

- **Immersive Garden.** A second, fully virtual garden (`StageStyle.Full`): a
  courtyard with a house, a fence, furniture, a painted sky and its own
  lighting. It keeps its own plant positions, Ivy and decorations in its own
  save files.
- **Magic Door and switching.** A door item placed in the room leads into the
  Immersive Garden; the courtyard house door leads back. The garden menu
  switches between the two gardens as well.
- **Room anchoring.** The room garden is tied to a world anchor of the real
  room; plant, decoration and Ivy poses are saved in that room's coordinates
  and survive a re-centred or moved Stage. Ivy strokes are restored on their
  wall within a small tolerance.
- **Inventory and decorations.** An Inventory tray of slots. Items are placed
  by a tap, dragged directly, turned with a rotate bar and taken back. New
  items: Flower Patch (floors and tables), Mushroom Cluster, Moonbell Lantern
  (hangs on walls) and the Magic Door.
- **Magic Meadow.** A meadow with its own ground, graded grass and flowers
  grows around the Magic Tree, one step per claimed seed.
- **Longer reward path.** The reward table
  (`app/src/main/assets/config/magic-tree-rewards.json`) has ten stages.
  Saves from 1.0.0 keep their claims and continue with the new stages.
- **Portal and arrival.** Entering and leaving a garden opens and closes a
  portal; plants grow in one after another.
- **Audio.** Sound effects for the main actions and looping garden music,
  with separate Sound and Music switches.
- **English and Simplified Chinese** from string resources, with a language
  choice in the menu that applies at once.
- **Hands and eyes.** Buttons, plant taps and drags, the rotate bar and the
  Inventory work with hand pinch and gaze-and-pinch as well as controllers;
  every press target shows the system hover effect.
- **Menus and panels.** One round system button with a compact menu replaces
  the menu panel. A thumbstick press brings it to the player. In the
  Workspace and in both gardens a plant's panel is placed automatically next
  to its plant, clear of the model at any turn. The Inventory tray, the menu
  and the Ivy tools rest below the view centre, are dragged freely by a small
  bar and follow only after the player really turns round.
- **Welcome back / Start over.** A returning player gets one card: Continue,
  or Start over. Start over keeps the current garden as a checked backup copy
  in the app's private storage and begins a new garden from the intro. It is
  also on the settings page.
- **Guide cues.** The first-launch guide pulses and highlights the control or
  plant it refers to.

## Known limits

- Painting and erasing Ivy needs the controllers.
- The thumbstick summon has no hand gesture.
- Room Ivy needs room setup, spatial data access and at least one detected
  wall; strokes whose wall is not found stay saved and are not shown.
- Physical-headset checks were manual runs by the developer; automated
  native tests run in the PICO Emulator, which does not show how things look.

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
not. Package `com.ivory.magicgardenspatial`, version 1.1.0 (code 3), minimum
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

1.1.0 installs over 1.0.0 and keeps its saves.

## What this snapshot contains and leaves out

Contains: application source, JVM and instrumented test source, build
configuration, the Gradle wrapper, the project's models, textures, sounds and
icon artwork, and `ATTRIBUTION.md`, all taken from development commit
`0212457`.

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
(SHA-256 `9abcdb53e1c3f62f3bb4486e6ba53e88991ab7fde4528472c23c344f72248e3b`) was built from the full development tree at `0212457`
and signed with the developer's release key.
