# audioprobe/AGENTS.md - AAudio fast-path probe library

Read root `AGENTS.md` first. `:audioprobe` is a tiny Android library (`com.huabi.lens.audioprobe`) with one plain C JNI file used by the game-audio recorder to check whether a low-latency shared AAudio output stream (MMAP fast path) can be opened on this device.

## Layout

- `build.gradle.kts`: Android library, `namespace = "com.huabi.lens.audioprobe"`, `compileSdk = 36`, `minSdk = 29`, `ndkVersion = "28.2.13676358"`, CMake `3.22.1`, `abiFilters += listOf("arm64-v8a", "armeabi-v7a")` (both app ABIs; unlike `:mnn` and `:bergamot` this is plain C with no 64-bit-only kernels), `ANDROID_STL=none` (no C++ runtime), `-Wl,-z,max-page-size=16384`.
- `src/main/java/com/huabi/lens/audioprobe/FastPathProbe.kt`: `openAndStart(): IntArray?` returns `[openResult, startResult]` as AAudio result codes (0 = `AAUDIO_OK`; startResult is 0 when open failed), or null if `libaudioprobe.so` cannot load. `ensureLoaded()` caches the load result, so a missing ABI or JVM test returns null instead of throwing.
- `src/main/cpp/fast_path_probe.c`: JNI symbol `Java_com_huabi_lens_audioprobe_FastPathProbe_nativeOpenAndStart`. Creates an AAudio output stream builder, sets direction OUTPUT, performance mode LOW_LATENCY and sharing mode SHARED, leaves rate/channels/format/device unspecified to match any open shared endpoint, opens the stream, requests start, stops and closes it. It never writes frames and has no data callback.
- `src/main/cpp/CMakeLists.txt`: builds `libaudioprobe.so` linking `aaudio`; adds `-femulated-tls` and `-ffile-prefix-map=${MODULE_ROOT}/=` to keep ARM ELF TLS out and avoid embedding build paths.
- `consumer-rules.pro`: keeps native method names and `FastPathProbe` for R8.
- `.cxx/` and `build/` are generated. Do not edit.

## Rules and cautions

- `openAndStart()` is blocking and can hang indefinitely on a device whose audio service is stuck. Never call it on the main thread or on a thread anything waits on. The app's `capture/FastPathWatch.kt` runs it on a throwaway daemon thread via `runOffMain`; keep that contract.
- The probe only reports raw AAudio result codes. Interpretation, Android version gates and retry policy live in `app/src/main/java/com/huabi/lens/capture/FastPathWatch.kt` and `GameAudioRecorder.kt`. Do not move policy into this module.
- Keep the library plain C with `ANDROID_STL=none`; do not introduce C++ or new link dependencies without updating the build and size/ABI review.
- Keep `-femulated-tls` and the 16 KB page alignment flag. `app`'s packaging check rejects ARM `.so` files that define ELF thread-locals; this file has none and the flag keeps it that way.
- Renaming `FastPathProbe`, its package, or `nativeOpenAndStart` requires updating the C JNI symbol name and `consumer-rules.pro`.
- No unit tests live in this module; the app tests `FastPathWatch`/capture behaviour in `app/src/test/java/com/huabi/lens/capture/*`. Rebuilding after C edits requires a Gradle build (`:app:assembleDebug` or the module task), run serially, never concurrently with another Gradle invocation. Do not run Gradle during doc-only work.
