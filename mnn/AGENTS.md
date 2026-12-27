# mnn/AGENTS.md - MNN native runtime library (bundled third-party engine)

Read root `AGENTS.md` first. `:mnn` is an Android library (`com.huabi.lens.mnn`) that wraps the vendored MNN runtime for on-device LLM inference, general session inference (OCR models) and Silero VAD.

## Important: bundled third-party code

- `mnn/third-party/MNN/` is a **git submodule** of `https://github.com/dominostars/MNN.git`, branch `playtranslate-android` (see `.gitmodules`). It is third-party code with its own upstream `AGENTS.md`, `CLAUDE.md`, licences and build files. **Do not edit it for app work**, do not reformat it, and do not treat its docs as rules for this repo. Upstream changes happen only by deliberate submodule bump/rebase.
- `mnn/src/main/cpp/` is our wrapper (`mnn_chat.cpp`, `mnn_infer.cpp`, `mnn_chat_core.hpp`, `mnn_engine_options.cmake`, `logging.h`). `mnn/src/main/java/com/huabi/lens/mnn/` is our Kotlin facade.
- `mnn/.cxx/`, `mnn/build/` are generated; never edit.

## Layout

- `build.gradle.kts`: Android library, `namespace = "com.huabi.lens.mnn"`, `compileSdk = 36`, `minSdk = 29`, `ndkVersion = "28.2.13676358"`, CMake `3.22.1`, **`abiFilters += listOf("arm64-v8a")` only**. `:app` still ships `armeabi-v7a` for ML Kit/other paths but intentionally has no MNN libs on 32-bit; `OnDeviceLlmBackend.supportsRequiredAbi()` hides MNN rows there. Do not add 32-bit without a full kernel/perf review.
- Build options passed from Gradle and defaulted in `src/main/cpp/mnn_engine_options.cmake`: `MNN_BUILD_LLM=ON`, `MNN_LOW_MEMORY=ON`, `MNN_SUPPORT_TRANSFORMER_FUSE=ON`, `MNN_ARM82=ON`, `MNN_USE_LOGCAT=ON`, `BUILD_SHARED_LIBS=ON`; OpenCL off (Thor benchmark), vision/audio/diffusion/OpenCV/Omni/KleidiAI off. `mnn_engine_options.cmake` is shared with the Mac harness `scripts/mnn-host` so both run the same engine; keep it option-for-option. It also checks that every runtime-config key pinned in `mnn_chat_core.hpp` exists in the vendored MNN `llmconfig.hpp` (fails configure otherwise).
- Kotlin:
  - `MnnChat.kt` + `internal/MnnChatImpl.kt`: autoregressive LLM chat handle (used by `app` `translation/mnn/MnnTranslator.kt`, `translation/llm`, `translation/gemma`, `translation/qwen`, `translation/hymt`).
  - `MnnInterpreter.kt`: general Session-API fixed-graph inference (`run(FloatArray, shape)` and multi-IO named float/int32 tensors). Used by OCR sessions (`ocr/meiki`, `ocr/paddle`, `ocr/mangaocr`).
  - `MnnModule.kt`: Express-Module inference for graphs with subgraphs (control flow), e.g. Silero VAD (`audio/vad/SileroVad.kt`). `forward` inputs must match load-time names/order.
  - `MmapWeightCache.kt`: memory-mapped weight cache (see `PrefsDebugForceMmapTest`); `InferenceEngine.kt`: load options helper.
- `src/main/cpp/mnn_chat.cpp`, `mnn_infer.cpp`, `mnn_chat_core.hpp`: JNI and runtime config. JNI symbols are instance methods under `Java_com_huabi_lens_mnn_*`; renaming Kotlin classes/methods or packages requires matching C++ edits.
- `scripts/mnn-host/`: host (Mac) and on-device shell harness for comparing models and runtime changes. It includes the same `mnn_engine_options.cmake` and `mnn_chat_core.hpp`. It is not part of the app build.

## Native rules

- Keep `-femulated-tls` and `-Wl,-z,max-page-size=16384` in the CMake flags. The app's `VerifyNoArmElfTlsTask` rejects any packaged ARM `.so` with PT_TLS; x86-host ARM translators crash on it. Do not remove flags when changing CMake.
- Keep `MNN_USE_LOGCAT` on so native diagnostics go to logcat; log tag is `mnn-chat`.
- Keep the `MNN_OPENCL=OFF` default unless you have device benchmarks; re-enabling is a deliberate change with a clean `:mnn` rebuild.
- **Not thread-safe per instance.** `MnnChatImpl`, `MnnInterpreter` and `MnnModule` handles must be serialized by the caller. One `MnnInterpreter` session must not run re-entrantly. `MnnTranslator` owns the app-side mutex/serial dispatcher for LLM use.
- Handles are native pointers in a `Long`; `close()` releases them and subsequent calls fail. Keep close idempotent and call it on unload/trim paths.
- Models are not stored here: the app downloads/installs them under `noBackupFilesDir/models/...` and passes paths to native code. Do not bake model paths or model data into `:mnn`.
- Rebuilding after C/C++ edits is slow (MNN is large). Never delete `.cxx/` casually; a clean rebuild of `:mnn` is minutes. Never run Gradle concurrently with any other build, and do not run Gradle at all during doc-only work.
- Tests touching this module live in `app/src/test/java/com/huabi/lens/mnn/MmapWeightCacheTest.kt` and translation/OCR tests; native code itself runs only on arm64 devices. Android `androidTest` benchmarks are device-only.
