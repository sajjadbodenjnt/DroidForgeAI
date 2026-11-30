# DroidForgeAI Clean Rebuild

This branch is the isolated clean-rebuild track. The existing `main` branch is preserved.

## Product contract

DroidForgeAI is an Android project editor and build orchestrator. It must never report a build as successful unless a newly produced APK exists, passes ZIP/container validation, and has a recorded build result.

### Separate engines

1. **AI generation engine** — optional offline Qwen2.5-3B GGUF through llama.cpp JNI. It generates and edits project source; it does not compile APKs.
2. **Project workspace** — source tree, editor buffers, project metadata, import/export ZIP, and build logs.
3. **Build engine interface** — a backend contract with explicit capability/status reporting.
4. **On-device backend** — enabled only after the actual ARM64 JDK, Gradle, Android SDK platform/build-tools, NDK/CMake, and Maven dependency closure have been installed and smoke-tested on the target Android version/device. No Linux x86_64 SDK executables may be assumed to run on Android ARM64.
5. **Remote backend** — GitHub Actions workflow builds an uploaded project archive on a supported Linux runner. This is a separate capability and must be labelled remote.
6. **APK installer/exporter** — validates APK output, shares it through FileProvider, and launches Android's package installer. It must not silently install or bypass Android user confirmation.

## Non-negotiable correctness rules

- Never bundle or claim a complete JDK/SDK/Gradle toolchain merely because paths exist.
- Validate executable architecture and run version/smoke commands, not only `File.isFile`.
- Build in an isolated per-project directory; reject ZIP path traversal and unsafe symlinks.
- Clear or uniquely version prior outputs before a build. Only return an APK produced by the current build.
- Capture stdout/stderr, exit code, timeout, cancellation, and backend identity.
- A successful Gradle exit without a fresh valid APK is a failed build.
- Keep model download optional, resumable, checksum-verified, and outside the base APK.
- Do not download a multi-gigabyte model during first launch.
- Do not use CMake FetchContent at normal offline build time. Pin and vendor or separately provision native dependencies, and verify source checksums.
- Keep secrets out of source code, APKs, workflow logs, and repository files.

## Delivery stages

### Stage 0 — reproducible baseline
- Minimal Kotlin Android application, no native build and no model download.
- Gradle wrapper and pinned Android Gradle Plugin/Kotlin versions.
- CI builds debug APK and runs unit tests.
- CI artifact includes APK plus build metadata and SHA-256.

### Stage 1 — workspace and editor
- Create/open/import/export Android project.
- File tree, editor, save/dirty state, project settings, safe ZIP extraction.
- Project templates with a known-good minimal Android app.

### Stage 2 — remote APK build
- Upload project ZIP to a workflow dispatch input using a scoped token or GitHub App.
- Validate archive and Gradle task allowlist.
- Build on GitHub Actions, upload artifact, return job state and artifact link.
- Never expose a personal access token in app logs or source.

### Stage 3 — APK install and diagnostics
- Validate manifest entry and APK structure, calculate SHA-256, show build log.
- Open Android package installer through FileProvider and ACTION_VIEW with correct MIME type and URI permission.
- Explain that Android controls final installation confirmation.

### Stage 4 — offline Qwen coding assistant
- Add llama.cpp JNI only after Stage 0–3 are stable.
- Pin a verified llama.cpp release/commit; build ARM64 native library in CI.
- Model download manager: resumable HTTP range, free-space check, SHA-256, cancellation, atomic rename.
- Inference runs on a background dispatcher with bounded context, cancellation, and memory-aware defaults.
- Model is not required to open projects or build APKs.

### Stage 5 — on-device build feasibility gate
- Prototype a minimal ARM64 runtime separately.
- Verify each binary actually executes on supported Android versions and devices.
- Verify SDK tools, NDK, CMake, Maven dependency closure, filesystem permissions, process execution, and memory limits.
- Enable the local backend only on a passing device profile; otherwise clearly offer remote build.
- Do not claim universal on-device Gradle builds until device-matrix tests pass.

## Acceptance tests

- Fresh clone builds in CI from an empty Gradle cache.
- Unit tests cover ZIP traversal, invalid project roots, stale APK rejection, cancellation, and checksum mismatch.
- A generated sample Android project produces a fresh APK in CI.
- APK hash shown in UI matches the downloaded artifact.
- Installer opens the Android system confirmation screen.
- App remains usable without a model and without network access.
- Local build status reports unavailable unless runtime smoke tests pass.

## Initial implementation principle

Build a small, testable product in stages. A real remote build is preferable to a fake local-build button. Local ARM64 build is an explicit engineering milestone, not a marketing claim.
