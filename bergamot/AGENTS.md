# bergamot/AGENTS.md - Bergamot (slimt) native translation library

Read root `AGENTS.md` first. `:bergamot` is an Android library (`com.huabi.lens.bergamot`) wrapping the vendored slimt engine (Firefox Translations / Bergamot Marian models) through CMake + JNI.

## Layout

- `build.gradle.kts`: Android library, `namespace = "com.huabi.lens.bergamot"`, `compileSdk = 36`, `minSdk = 29`, `ndkVersion = "28.2.13676358"`, CMake `3.22.1`, target `bergamot_jni`, `abiFilters += listOf("arm64-v8a")` (arm64 only; slimt's int8 gemmology kernels are aarch64-only and the app gates us with `Process.is64Bit()`).
- `src/main/java/com/huabi/lens/bergamot/BergamotNative.kt`: thin JNI facade. `ensureLoaded()`, `createService`, `destroyService`, `loadModel`, `destroyModel`, `translate(service, model, text)`, `pivot(service, firstModel, secondModel, text)`. Handles are raw native pointers (`Long`, 0 = failure). The native engine is single-threaded; callers must serialize every call (the app's `BergamotTranslator` owns the mutex).
- `src/main/cpp/CMakeLists.txt`: builds `slimt-static` from `third-party/slimt` with `WITH_GEMMOLOGY=ON`, `WITH_RUY=ON`, `USE_NEON=ON`, internal sentencepiece/pcre2, tests/JNI of slimt off; then `libbergamot_jni.so` linking `slimt-static`, `android`, `log`. Self-contained `c++_static` STL.
- `src/main/cpp/bergamot_jni.cpp`: JNI entry points `Java_com_huabi_lens_bergamot_BergamotNative_*`. Fail-soft (0/null on error, logs under tag `bergamot_jni`). Converts Java UTF-16 to standard UTF-8 explicitly for translate/pivot because JNI modified UTF-8 mangles supplementary CJK/emoji.
- `third-party/slimt`: vendored patched slimt fork (git submodule, branch `playtranslate-android`; see `.gitmodules`). Do not edit inside it for app work.
- `consumer-rules.pro`: keeps native method names and `BergamotNative` for R8.
- `src/main/cpp` builds into `.cxx/` and `build/` (generated, do not edit).

## Native rules (critical)

- **Keep `-femulated-tls`** on all C/C++ sources in this module. ARM libraries are packaged for devices/emulators that may run the arm64 slice through x86 binary translators, which mis-resolve ELF TLS descriptors and SIGSEGV. `app/build.gradle.kts` `VerifyNoArmElfTlsTask` fails the app build if any packaged ARM `.so` carries a PT_TLS segment.
- Keep `-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384` (16 KB page size).
- Keep `-ffile-prefix-map=${MODULE_ROOT}/=` so binaries do not embed the build machine's absolute path via `__FILE__`.
- Do not add x86_64 or armeabi-v7a to `abiFilters` without checking slimt's codegen and app-side ABI/bitness gates.
- Keep the JNI symbol names in the `com.huabi.lens.bergamot` package; renaming the class/package requires editing `bergamot_jni.cpp` and `consumer-rules.pro`.
- Do not edit `third-party/slimt` or upgrade the submodule casually; it is pinned with patches. The submodule must be checked out for native builds (`git submodule update --init --recursive`); without it CMake configuration fails.
- Models themselves are NOT in this module. The app downloads/installs model files under `noBackupFilesDir/models/bergamot-<direction>/` (`app/src/main/java/com/huabi/lens/translation/bergamot/`). Keep the library model-agnostic: `loadModel` takes paths and layer counts.
- The library has no unit tests of its own. Verification of the JNI wrapper happens through the app's JVM/Robolectric tests (for example `app/src/test/java/com/huabi/lens/language/BergamotCatalogArchTest.kt`) and device tests (`app/src/androidTest/java/com/huabi/lens/BergamotBatchTest.kt`). A full rebuild of this module is needed after C/C++ edits; never run Gradle concurrently with another build.
- Threading and lifecycle are the caller's job: `BergamotTranslator` (app) owns the process singleton and mutex. Do not call `BergamotNative` directly from UI code.
