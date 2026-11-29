# DroidForgeAI

An Android-first app-building workspace. The project is being developed in verifiable milestones; a visible button is never treated as proof that an APK build works.

## Current milestone: Android project bootstrap

- Native Android application module using Kotlin.
- Android project ZIP picker and copy into app-private storage.
- GitHub Actions workflow that builds a debug APK and uploads it as an artifact.
- APK build button remains disabled until a real build backend is implemented and tested.

## Planned milestones

1. ZIP extraction, archive safety checks, and Android/Gradle project validation.
2. Project workspace, source editor, project metadata, and build-log viewer.
3. Real build execution: evaluate supported on-device Gradle execution versus a remote GitHub Actions build service. Do not claim arbitrary ZIP projects are buildable until verified.
4. APK artifact retrieval, package installation flow, and signing support.
5. Offline Qwen2.5-3B code assistant using llama.cpp JNI for supported ARM64 devices.
6. Automated tests, device testing, crash handling, and release packaging.

## Build in GitHub Actions

Push to `main` or open a pull request to run **Android CI**. The workflow uses JDK 17 and Gradle 8.9, then uploads `DroidForgeAI-debug` as a workflow artifact.

## Local build

Install JDK 17 and Android SDK Platform 35, then run:

```bash
gradle --no-daemon assembleDebug
```

If using the Gradle wrapper, add a checked-in wrapper generated from Gradle 8.9 and run `./gradlew assembleDebug`.

## Important status

This repository is at an initial scaffold stage. ZIP selection/copy is implemented, but ZIP extraction, arbitrary project compilation, offline model inference, APK installation, and end-to-end device tests are not implemented yet. Do not distribute this scaffold as a completed app builder.
