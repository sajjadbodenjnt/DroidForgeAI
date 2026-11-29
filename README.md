# DroidForgeAI

DroidForgeAI is an Android app-development workspace with local project management and an experimental offline Qwen/llama.cpp coding assistant.

## Current implemented features

- Create a starter Android Gradle project in app-private storage.
- Import an Android project ZIP with path-traversal validation.
- Select a local GGUF model and call the bundled JNI inference interface (ARM64).
- Ask the model to produce project files and apply parsed `// FILE: path` sections.
- Export a project ZIP through Android's document picker.
- Select an existing APK and open Android's system package installer.

## Important: what is not implemented

**This repository does not yet contain a standalone, on-device Android build engine.** The current app cannot take an arbitrary Android project and compile it into an APK by itself. It also does not bundle a compatible JDK, Gradle runtime, Android SDK platform/build-tools, Kotlin/AGP plugin caches, or an offline dependency repository.

The old Termux build hand-off is not part of the current app workflow. The app does not require Termux, but that also means there is currently no working local Build button. APK installation only works after the user selects an APK that was built elsewhere.

## Offline AI status

- The GGUF model is selected by the user and is not bundled in the current APK.
- The native CMake configuration currently fetches llama.cpp from the moving `master` branch. This is not reproducible and a clean native build needs network access.
- The JNI interface and model loading have not yet been validated against a pinned llama.cpp revision on a physical ARM64 phone.
- No verified Qwen inference result is available yet.

## Standalone build-engine requirements

A true no-Termux, no-cloud, offline build requires all of the following to be ported, packaged and tested for Android ARM64:

1. An Android-compatible Java runtime capable of running the selected Gradle version.
2. Gradle distribution, Android Gradle Plugin, Kotlin plugin and all transitive artifacts.
3. Android SDK platform files and Android-compatible AAPT2, D8/R8, zipalign and apksigner.
4. A complete offline Maven/Gradle dependency cache, with deterministic dependency resolution.
5. Process execution, storage management, cancellation, build logs and memory/disk checks inside the app sandbox.
6. Optional NDK/CMake toolchain for projects that contain native code.
7. End-to-end tests that generate, build, sign, install and launch a sample APK without network access or another app.

Bundling ordinary desktop Linux JDK/SDK executables is not sufficient: the tools must actually run on Android/ARM64 and comply with Android's app sandbox and execution constraints.

## Verification status

The latest GitHub Actions run is being used to verify that the Android app itself compiles. A successful CI APK build would verify only the host app compilation; it would **not** verify the standalone build engine, local Qwen inference, or on-device APK creation. Those require separate physical-device tests.

## Safety

Only import projects and execute build scripts that you trust. AI-generated code should be reviewed. Android's system installer will always request user confirmation for installing another APK on a normal, non-rooted device.

## Embedded build-engine prototype

The app now includes an **EmbeddedBuildEngine adapter** and UI actions to inspect the private engine directory and request an offline debug build. It expects an Android-host-compatible package under:

`files/engine/`

Required prototype layout:

- `runtime/jdk/bin/java`
- `gradle/bin/gradle`
- `sdk/platforms/android-35/android.jar`
- `sdk/build-tools/35.0.0/aapt2`
- `offline-maven/`

The adapter launches Gradle through Android's system shell with `--offline`, a private Gradle user home, and a limited worker count. It deliberately refuses to build if required engine components are missing.

**This is an integration foundation, not a completed standalone toolchain.** The repository does not yet contain verified Android ARM64-compatible JDK/Gradle/SDK binaries or the full offline plugin/dependency repository. The NDK/CMake toolchain is also not yet ported to run on-device. A successful CI build only checks that the DroidForgeAI host application compiles; physical-device offline build and install tests remain mandatory.
