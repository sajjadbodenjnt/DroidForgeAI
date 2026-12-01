# DroidForgeAI — Offline Android App Builder

DroidForgeAI is an Android app-development workspace. Source editing, offline AI inference, and APK compilation are separate systems; a feature is not advertised as working until it is verified.

## Implemented in this branch

- Native Android project workspace stored in app-private storage.
- Create and switch between projects.
- Starter Android Gradle project template.
- Source file browser, create, edit and save.
- ZIP project import with path-traversal and decompressed-size/file-count checks.
- ZIP export using Android's Storage Access Framework.
- APK selection and launch of Android's system installer through FileProvider.
- Offline build-engine readiness diagnostics.
- One-tap resumable Qwen2.5-Coder-3B-Instruct Q4_K_M model download from the official Hugging Face repository, with GGUF header/size validation and partial-download resume.
- Offline AI response can be reviewed and applied as multiple project files using `// FILE:` blocks and path-traversal checks.
- Build adapter that invokes Gradle with offline mode only if configured runtime files exist; it rejects stale or invalid APK outputs.
- CI workflow builds the DroidForgeAI host application and uploads a debug APK artifact.

## Not yet verified / not complete

**This is not yet a complete standalone offline APK builder.** The app does not ship a verified Android ARM64 JDK, Gradle runtime, Android SDK/build-tools, or the complete offline Maven dependency closure. The local APK build action therefore reports missing prerequisites instead of pretending to compile projects.

**Offline Qwen inference still requires physical-device verification.** The APK now packages the ARM64 llama.cpp JNI libraries and provides a resumable one-tap Q4_K_M model download, but model download, RAM use, model load and a real inference response have not yet been verified on a physical ARM64 Android device.

## Why a 1–2 GB bundle is not enough by itself

Desktop Linux JDK/SDK binaries cannot be assumed to execute inside an Android app on ARM64. A real offline toolchain needs Android-compatible runtime binaries, a pinned Gradle/AGP/Kotlin dependency cache, SDK platform/build tools, signing utilities, process-execution validation, and device testing. A directory containing files is not proof that those tools run.

## Intended architecture

1. **Workspace** — local project tree, editor, templates, ZIP import/export and AI-generated file application.
2. **Offline AI** — Qwen2.5-Coder-3B-Instruct Q4_K_M download, GGUF validation and llama.cpp ARM64 JNI inference; device testing is still required.
3. **Build engine** — Android ARM64 runtime, Gradle, SDK/build tools and complete offline dependency repository; enabled only after physical-device smoke tests.
4. **Installer** — APK validation, SHA-256, FileProvider and Android package installer confirmation.
5. **Diagnostics** — build logs, exit code, fresh APK checks, storage/RAM checks and explicit unsupported-feature status.

## Build and test

The Clean rebuild Android CI workflow compiles the Android host app on GitHub Actions. A successful workflow proves only that DroidForgeAI itself compiles; it does not prove local offline project compilation or Qwen inference on a phone.

## Safety

Only import source projects you trust. Review generated code and Gradle scripts before building. Android's system installer controls final installation confirmation.
