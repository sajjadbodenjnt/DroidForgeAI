# DroidForgeAI

Android app-building workspace: import a project ZIP, run a real Gradle build on GitHub Actions, retrieve the APK, and open Android's package installer. An offline Qwen2.5-Coder GGUF runtime is integrated through llama.cpp for ARM64.

## Current implementation

- ZIP extraction into app-private storage with path traversal checks, file-count and expanded-size limits, and Gradle project-root detection.
- Remote Gradle build client: uploads a ZIP to a **private** GitHub repository, dispatches the Actions workflow, polls the run, downloads the APK artifact, and removes the temporary source ZIP.
- GitHub Actions workflow executes the imported project's Gradle task on an Ubuntu runner and uploads the resulting APK.
- APK installation hand-off through Android FileProvider and the system package installer.
- llama.cpp CMake/JNI integration for CPU inference on arm64-v8a. The user selects a local GGUF model file; no model weights are bundled in the APK.

## Required setup

1. Change this repository to **Private** before uploading any personal or confidential Android project ZIP. The app refuses remote builds while the repository is public because the source ZIP would be publicly visible.
2. Create a GitHub fine-grained personal access token for this repository with:
   - Contents: Read and write
   - Actions: Read and write
3. In the app, enter the token when starting a build. It is not saved to preferences and is cleared from the input after the build attempt.
4. Import a complete Android Gradle project ZIP, then tap Build APK. Build dependencies must be accessible to GitHub-hosted runners.

## Offline Qwen model

The app expects a compatible Qwen2.5 GGUF file selected from device storage. Recommended coding model: [Qwen2.5-Coder-3B-Instruct GGUF](https://huggingface.co/Qwen/Qwen2.5-Coder-3B-Instruct-GGUF), Q4_K_M quantization (about 2.1 GB on the official repository). Download the model file separately and select it in the app. Keep several GB of free storage; runtime memory use depends on quantization, context size, and Android device memory.

The model is not included in the APK. Initial llama.cpp native compilation requires network access to fetch the llama.cpp source during CMake configuration. The CMake dependency currently tracks llama.cpp `master`; pin a reviewed commit before making a production release.

## Build / verification status

The implementation has been committed, but an end-to-end Android build, native llama.cpp compilation, real GGUF inference, remote workflow run, and physical-device APK installation have **not yet been verified**. Do not treat code being present in GitHub as proof those tests passed.

## Important limitations

- The remote build runs imported Gradle scripts from the supplied ZIP. Only import source code you trust; Gradle build scripts can execute arbitrary code in the ephemeral CI runner.
- GitHub Contents API upload is limited here to 80 MiB compressed ZIP size.
- The current remote runner installs Android SDK 35, build-tools 35.0.0, NDK 26.1.10909125 and CMake 3.22.1. Projects requiring other SDK/NDK/toolchain versions may need workflow adjustments.
- The current app requests `assembleDebug`; release signing and arbitrary custom build variants are not configured.
- The Qwen JNI implementation is CPU-only and intended for arm64-v8a. Performance and memory suitability must be measured on the target phone.
- Android may require the user to allow this app to install unknown apps. The app opens the relevant system settings and never silently installs an APK.

## CI

Pushes and pull requests run the DroidForgeAI Android debug build. A manual workflow dispatch with `archive_path` and `build_task` runs the imported project build and uploads its APK as an Actions artifact.
