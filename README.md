# DroidForgeAI Offline

DroidForgeAI is an Android-based offline AI coding workspace. After the one-time setup and model/toolchain installation, AI inference and project editing run locally on the phone. The app does not need a GitHub token or a cloud build service.

## What is implemented

- Create a starter Android Gradle project in app-private storage.
- Import an existing Android Gradle project ZIP with path-traversal checks.
- Select a local Qwen GGUF model and run inference through llama.cpp JNI (ARM64 CPU).
- Ask the model to generate complete files using `// FILE: relative/path` headers and apply those files into the selected project.
- Export the project as a ZIP through Android's document picker.
- Import a locally built APK and hand it to Android's package installer.
- No INTERNET permission is requested by the app.

## Important distinction: offline build

Android apps run inside a sandbox and cannot automatically execute the separate Termux JDK/Gradle/Android SDK installation. This version uses Termux as the on-device local build host: export the project ZIP, then run Gradle locally in Termux. No GitHub Actions or cloud build is involved.

Install Termux (and the Termux:API companion only if your Termux distribution requires it) and set up shared-storage access. Enable external command requests in Termux by adding `allow-external-apps = true` to `~/.termux/termux.properties`, then run `termux-reload-settings`. Grant DroidForgeAI the `RUN_COMMAND` permission when Android prompts. Ensure a compatible JDK, Gradle 8.9 for the starter template, Android SDK platform/build-tools and required Gradle plugin/dependency caches are already installed. The first dependency download/cache population may require internet; subsequent builds can use Gradle's `--offline` mode. The app launches Termux's local command service to run the build and writes the APK back to Downloads. Select that APK in DroidForgeAI to install it.

Example for a project exported as `MyOfflineApp.zip` into Downloads:

```sh
termux-setup-storage
pkg install unzip
mkdir -p ~/DroidForgeBuild
cd ~/DroidForgeBuild
unzip -o ~/storage/downloads/MyOfflineApp.zip
cd MyOfflineApp
export ANDROID_HOME=$HOME/android-sdk
export PATH=$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH
gradle --offline assembleDebug
```

Set `ANDROID_HOME` to the actual SDK path on the phone. The generated APK is normally at `app/build/outputs/apk/debug/app-debug.apk`. Import that APK in DroidForgeAI and tap Install. Android will show its normal confirmation screen.

For a project imported from a ZIP, the top-level folder name may be `active`; enter the folder that contains `settings.gradle(.kts)` before running Gradle.

## Offline AI model

Choose a compatible Qwen2.5-Coder GGUF model from device storage. A 3B Q4 model can require multiple gigabytes of storage and memory. The model is not bundled in the APK. Download/copy it to the phone once before going offline.

The llama.cpp native library is compiled as part of the Android app build. CMake currently fetches llama.cpp source when configuring the native build, so a clean first compile requires the source to be available locally or network access during the developer build. For reproducible offline builds, vendor llama.cpp at a reviewed commit and pre-populate all Gradle/CMake caches.

## Build and verification status

The source changes are committed, but this project has **not** yet passed a verified Android build, native llama.cpp compile, on-device Qwen inference test, or physical APK installation. The offline build hand-off to Termux is implemented as ZIP export plus local build instructions; a direct in-app Gradle execution engine is not implemented because the Android sandbox cannot access Termux's private JDK/SDK environment directly.

## Security and limitations

- Only import project ZIPs and run Gradle scripts that you trust.
- AI-generated code should be reviewed before building.
- APK installation always requires Android's system installer and user confirmation.
- Current native inference target is ARM64 and CPU-only.
- The model and Android SDK/Gradle toolchain are user-provided; they are not embedded in the app.
