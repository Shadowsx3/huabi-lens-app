# app/AGENTS.md - Huabi Lens application module

Read the root `AGENTS.md` first. This file covers only the `:app` module (`com.huabi.lens`).

## What lives here

- `src/main/java/com/huabi/lens/`: Kotlin sources. Root files are app shell and services (`MainActivity`, `CaptureService`, `HuabiApplication`, `Prefs`, `AnkiManager`, `OcrManager`, `ThemeUtils`, ...). Subpackages are feature areas: `ui/`, `capture/`, `overlay/`, `ocr/`, `translation/`, `language/`, `dictionary/`, `yomitan/`, `grammar/`, `ask/`, `audio/`, `tts/`, `camera/`, `imageimport/`, `companion/`, `cloud/`, `translationlog/`, `sluka/`, `vocab/`, `security/`, `net/`, `diagnostics/`, `model/`, `processtext/`, `region/`, `update/`.
- `src/main/res/`: XML layouts, drawables, strings, theme tokens. The app is still mostly XML Views; only the home/settings root is being moved to Compose.
- `src/main/assets/`: runtime assets. Read `src/main/assets/AGENTS.md` before changing anything there.
- `src/test/java/com/huabi/lens/`: JUnit 4 + Robolectric unit tests (685 files at doc time). `src/test/resources/` holds fixtures; `robolectric.properties` pins SDK 34.
- `src/androidTest/java/com/huabi/lens/`: device-only probes, benchmarks and OCR/ML Kit/Yomitan fixture tests (23 files). Not part of normal JVM test runs.
- `build.gradle.kts`, `proguard-rules.pro`: module build and R8 config.

## Build configuration facts

- Plugins: Android application, Kotlin serialization, Kotlin Compose.
- `namespace` and `applicationId` are `com.huabi.lens`; `compileSdk = 36`, `targetSdk = 36`, `minSdk = 29`; `versionCode = 26`, `versionName = "4.1.1-huabi.1"`.
- `buildFeatures`: `viewBinding`, `buildConfig`, `compose` are all on. Both ViewBinding and Compose are supported during migration.
- ABIs packaged: `arm64-v8a`, `armeabi-v7a` (no x86_64). `:mnn` and `:bergamot` only supply arm64-v8a libs, so 32-bit installs fall back to ML Kit/other paths; keep runtime ABI gates (`supportsRequiredAbi()`, `Process.is64Bit()`).
- Release build: `isMinifyEnabled = true`, `isShrinkResources = true`, R8 with `proguard-android-optimize.txt` + `proguard-rules.pro`, signed with the debug signing config. `verifyCatalogUrls` runs before `assembleRelease`/`bundleRelease` and requires live network. `archiveReleaseMapping` copies the R8 mapping to `releases/`. `verify<Variant>NoArmElfTls` checks every packaged ARM `.so` for ELF TLS.
- `packaging.resources.excludes` strips HanLP's classpath data by explicit names. Do NOT replace those with `data/dictionary/**`: opencc4j needs its own `data/dictionary` files or Traditional Chinese conversion crashes.
- Unit tests: `unitTests.isIncludeAndroidResources = true`, `unitTests.isReturnDefaultValues = true`.
- `DEEPL_API_KEY` is a `BuildConfig` field read from `local.properties` (`deepl.api.key`, usually empty). Never commit API keys.
- `androidResources.generateLocaleConfig = true`; locale folders and `res/resources.properties` drive the system App Languages entry. Add new strings to `values/strings.xml` only; do not hand-edit generated `res/xml/localeConfig`.

## Compose home migration rules

- The Compose entry point is the settings/home surface in `ui/SettingsBottomSheet.kt`: it hosts a `ComposeView` and calls `HuabiHomeTheme { HuabiHomeScreen(uiState, homeUi, controller) }`.
- Add reactive state to `ui/RootSettingsViewModel` for prefs-backed values; add live system state and actions to `ui/HomeController` (constructed with a `SettingsRenderer.Callbacks` implementation from `SettingsBottomSheet`). Keep `HomeUi` immutable data classes so Compose recomposes cleanly.
- `ui/HomeScreen.kt` owns `HomePalette`, `LocalHomePalette`, `HuabiHomeTheme` and `HuabiHomeScreen`. Colours come from `Context.themeColor(R.attr.pt*)` and `isEffectivelyDark`; Material3 colour schemes are built from that palette. Never hardcode hex in Compose.
- Keep pure decisions (like `decideHome` in `ui/HomeDecision.kt`) free of Android types so they stay JVM-testable.
- Do not migrate overlays or WebView definition lists to Compose. `CaptureResultOverlay`, `MagnifierLens`, `WordBoxesView`, `TranslationOverlayView`, `DefinitionsDocument`, `WordRowList` and `OverlayWindowRoot` are `WindowManager`/WebView based and stay Views.
- Do not delete legacy `SettingsRenderer.kt`. It still defines `SettingsRenderer.Callbacks` and is covered by tests; remove only proven-unused members in a dedicated change.
- New Compose UI must use `stringResource`/`Context.getString` for user-visible text, never inlined English.

## Local rules and pitfalls

- `MainActivity.kt` is 3300+ lines. Keep edits small and local. Home routing is `route()` -> `showReadyHome()` -> `decideHome`.
- `HuabiApplication.onCreate` is the composition root: it registers translation backends, inits OCR/pack stores, Sluka warmup, cleanup, error pills and connectivity. New process-wide singletons need explicit init and test reset here.
- `OcrManager.instance` is a singleton. New OCR prefs must be mirrored from `Prefs` in `HuabiApplication` and in `OcrManager`.
- `Prefs.kt` stores settings in SharedPreferences `huabi_prefs`; secrets use `security/SecretCipher`. Add a typed property plus a stable key constant; migrations for renamed keys live in `Prefs.migrateLegacyPrefs`. Sluka uses its own `huabi_sluka` prefs.
- `yomitan/` boundary: outside that package only `YomitanDataStore` may be imported for dictionary data (see its KDoc). Do not add another Yomitan store.
- `OverlayMode` and other persisted enums are stored by name, not ordinal; do not reorder or rename stored names without a migration.
- `res/values/strings.xml` has thousands of strings grouped by feature with XML comments. Match the local group, add the key to `values/`, avoid em dashes in new text, and do not add app names beyond existing provider labels/Companion. The file currently still contains legacy em dashes in some existing string values and comments.
- Resource tokens: `pt_*` colours/dimens, `pt*` theme attrs, `Theme.Huabi` / `Theme.Huabi.White`, `ThemeOverlay.PT.Accent.*`, `Text.PT.*`, `Widget.Huabi.*`. Use `ThemeTokens`/`Context.themeColor` at runtime. Activity themes must be applied before `super.onCreate()` via `applyTheme()` (or `Theme.Huabi.Transparent` variants) plus `applyEdgeToEdge` for edge-to-edge.
- `SettingsSubPageActivity` is the base for settings sub-pages: pass `layoutResId` and wire in `onContentCreated`; it applies theme, insets and toolbar back.
- Source-language engines live in `language/`, dictionary resolution in `dictionary/` and `language/DefinitionResolver`, display/document rendering in `ui/DefinitionsDocument.kt` + `DefRowHtml.kt` + `WordRowList.kt`. Keep HTML/CSS generation pure where possible (unit-tested).
- `translation/GroupTranslator` is the single translate handshake for capture, camera, import and select-to-translate, over `TranslationCache.shared`. Do not bypass it with ad-hoc backend calls except `translateOnce`/`translateWith` seams meant for single deliberate texts.
- `companion/CompanionServer` is a plain `ServerSocket` HTTP server requiring the per-start token, ports 8765-8775, serving `assets/companion_web.html`. Do not add third-party HTTP server dependencies.
- `AnkiManager` talks to AnkiDroid-compatible `ContentProvider`s directly; all I/O calls must be off the main thread. Note type creation is serialized with a lock.
- `SlukaStore` accepts the user-entered server's self-signed cert only; do not relax trust elsewhere. It stores the Sluka user/password/token in `huabi_sluka` prefs; avoid logging them.
- `build/generated/`, `R.java`, `BuildConfig`, ViewBinding classes and APKs are generated. Never edit them. `proguard-rules.pro` matters for release-only reflection (serialization, JNI entry points); run a release build if touching it.
- Tests: run from repo root with `JAVA_HOME`/`ANDROID_HOME` set, one Gradle process at a time. Prefer focused `--tests`. Robolectric tests need SDK 34 and JDK 17. Several tests touch static singletons; if adding a new process-wide registry, follow the reset pattern in `HuabiApplication`. `androidTest` is not runnable on a plain JVM and `OcrGroupingHarnessTest` skips when `ocr-grouping/assets` is absent.
- Do not run Gradle in parallel with any other build, and do not run it at all as part of doc-only work.
