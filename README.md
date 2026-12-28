# Huabi Lens

**Tap the word. Keep the story.**

> Huabi Lens began as a fork of [PlayTranslate](https://github.com/dominostars/playtranslate), created by [dominostars](https://github.com/dominostars). We are grateful to dominostars and the PlayTranslate community for the foundation.

[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-2E775C.svg)](LICENSE)
[![Platform: Android 10+](https://img.shields.io/badge/Android-10%2B%20%28API%2029%2B%29-3DDC84.svg)](#requirements)

Huabi Lens is a free, open-source Android app for reading and playing in Japanese, Korean and Chinese. It puts on-device OCR, dictionary lookup, sentence translation, a book and manga reader, grammar study, review cards and a built-in eight-console retro handheld in one warm, paper-and-ink phone app. No account, no ads, no cloud required.

- **Landing page:** <https://shadowsx3.github.io/huabi-lens/>
- **Source code:** <https://github.com/Shadowsx3/huabi-lens-app>
- **Releases (APK):** <https://github.com/Shadowsx3/huabi-lens/releases>

## Features

- **Tap to look up:** tap a word on a captured game screen, image, manga page or book to see readings, dictionary definitions, kanji details, conjugation and grammar notes.
- **Screen capture and translation:** one-shot capture, continuous Auto mode and custom capture regions over games and other apps. Results appear in a floating card or the in-app panel.
- **Built-in retro handheld:** play your own games for eight systems: Game Boy Advance, Game Boy and Game Boy Color, Nintendo DS, NES, SNES, PlayStation, PSP and Nintendo 3DS. Every screen supports tap-to-lookup, a multi-tab lookup readout (Word, Sentence, Kanji, Grammar), furigana/pinyin/romanization, word grading, read-aloud, a persistent per-game dialogue log, save states, cheats on seven systems, four console skins, on-screen controls and gamepad shortcuts. PS1 `.cue` + `.bin` folders import in one tap; 3DS loads decrypted `.cia`, `.3ds`, `.cci` and `.cxi` files. **No games, ROMs, BIOS, firmware or keys are bundled.**
- **Reader library:** read EPUB, PDF, CBZ/comic archives, plain text, image folders and single images, with original starter stories in English, Spanish, Japanese, Korean and Chinese, per-book language, furigana or pinyin, tap-to-look-up, local word knowledge, bookmarks, reading stats, progress and read-aloud.
- **Daily news:** graded Japanese, Korean and Thai news stories plus your own RSS/Atom feeds, with readings, CEFR A1-C2 estimates, sentence translation, vocabulary saving, offline caching and Anki send.
- **Grammar and study:** a 588-point Japanese grammar guide (N5 to N1), a 62-point Korean grammar guide (A1 to B2), a Chinese grammar guide (HSK 1 to 6), a 70-point Thai grammar guide (A1 to B2), a local Review deck with FSRS-7 scheduling (Rust engine with an on-device weight optimizer), named decks, cloze cards, full card editing and quizzes, a searchable word log with definitions and sentence context, TSV sharing, reading stats and optional Anki card creation.
- **Anki deck export:** export review cards and saved words as a real `.apkg` deck file, with cloze note types, multiple named decks, optional schedules and share/save support.
- **Save and share media:** save page images, captures and phone-generated text-to-speech audio to your Pictures, Music or Downloads folders, and share them with other apps.
- **Backup and restore:** export one local zip of word knowledge, review cards, lookup log, reader metadata, reading stats, saved news, emulator saves and states, dialogue logs and settings, then restore by merge or replace. Books, ROMs, BIOS, firmware, model packs and API keys are never included.
- **Camera and image import:** point the camera at text in the world, or share screenshots, images, PDFs and comic archives to Huabi Lens.
- **Speech and audio:** device text-to-speech voices, optional online voices, optional pronunciation clips and optional game-audio capture for study cards.
- **LAN companion page:** an optional, token-protected web page served on your own Wi-Fi for a second screen. No account and no outside service.
- **Smart online + offline translation:** Lingva online translation is enabled by default, with automatic offline fallback when there is no internet for the session. Other online translation or voice providers and the optional known-word sync server are opt-in.

## Screenshots

Real app captures from the current build are on the [landing page](https://shadowsx3.github.io/huabi-lens/#screens), and the same captures live in [`site/assets/screenshots/`](site/assets/screenshots/).

## Download and install

Huabi Lens is distributed as an APK from GitHub Releases. No store account or subscription is needed.

1. Download the latest APK from the [Releases page](https://github.com/Shadowsx3/huabi-lens/releases) or the [landing page](https://shadowsx3.github.io/huabi-lens/).
2. When Android asks, allow your browser or file manager to install unknown apps (**Settings → Apps → Special app access → Install unknown apps**).
3. Open the downloaded APK and tap **Install**.
4. On first launch, choose your languages and the packs you want, and grant only the optional permissions you need.

The current build is `4.6.0-huabi.1` (version code 32). Updates are manual: install the newer APK over the existing app. If Android reports a signing mismatch, uninstall the old app first (this clears its local data).

## Requirements

**On a device**

- Android 10 (API 29) or newer.
- An ARM device: native libraries are packaged for `arm64-v8a` and `armeabi-v7a` only. There are no x86/x86_64 libraries, so x86 emulator images are not supported; use a physical phone or an ARM system image. On-device LLM translation and the 3DS core are `arm64-v8a` only.
- Roughly 300 MB for the release APK, plus storage for any packs, games and models you download. Dictionary and target-language packs are generally tens of megabytes (up to about 100 MB); optional on-device LLM packs are about 0.7 to 2.9 GB each.
- An internet connection for downloads, daily news and optional online services. Once the packs you use are installed, lookup, reading, grammar and the handheld work offline.

**For building from source**

| Tool | Version / notes |
| --- | --- |
| JDK | 17 (`JAVA_HOME`). The Gradle daemon and Kotlin toolchain are pinned to 17. |
| Gradle | Wrapper 9.5.1 (`./gradlew`); Android Gradle Plugin 9.2.0; Kotlin 2.3.21 |
| Android SDK | `ANDROID_HOME` or `sdk.dir` in `local.properties`; compileSdk 37 (minor 1), targetSdk 36, minSdk 29; platform-tools and build-tools |
| NDK / CMake | NDK `28.2.13676358` and CMake `3.22.1` (used by `:mnn`, `:bergamot` and `:audioprobe`) |
| Rust | Stable 1.80 or newer, with targets `aarch64-linux-android` and `armv7-linux-androideabi` |
| Git | Submodules initialized (needed for native builds) |

## Building from source

```bash
git clone https://github.com/Shadowsx3/huabi-lens-app.git
cd huabi-lens-app
git submodule update --init --recursive
```

Create `local.properties` in the repository root (it is gitignored):

```properties
sdk.dir=/absolute/path/to/Android/Sdk
# Optional overrides:
# huabi.rust.abis=arm64-v8a                # default: arm64-v8a,armeabi-v7a
# huabi.ndk.version=28.2.13676358
```

Make sure `JAVA_HOME` points at a JDK 17, then add the Rust Android targets and build a debug APK:

```bash
export JAVA_HOME=/path/to/jdk-17
rustup target add aarch64-linux-android armv7-linux-androideabi
./gradlew :app:assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Install it on a connected device with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The first build compiles the native C++ and Rust components, so it takes noticeably longer than later builds.

### Native and Rust build notes

- `rust/huabi-core/` is a Rust crate (`huabi-core`) that implements the grammar matcher behind a JNI bridge. Gradle calls Cargo automatically: `cargoBuildHuabiHost` builds the host library for JVM unit tests, and `cargoBuildHuabiArm64V8a` / `cargoBuildHuabiArmeabiV7a` cross-compile `libhuabi_core.so` for each Android ABI using the NDK clang wrappers. Cargo is taken from the `CARGO` environment variable, `~/.cargo/bin/cargo` or `PATH`.
- `:mnn` (on-device inference runtime) and `:bergamot` (offline neural translation) are CMake modules built for `arm64-v8a` only; `:audioprobe` builds for both ABIs. They require the submodules under `mnn/third-party/` and `bergamot/third-party/`.
- The libretro emulator cores (`libmgba_libretro_android.so`, `libmelondsds_libretro_android.so`, `libnestopia_libretro_android.so`, `libbsnes_libretro_android.so`, `libpcsx_rearmed_libretro_android.so`, `libppsspp_libretro_android.so` per ABI, plus `libazahar_libretro_android.so` for arm64-v8a) are committed prebuilts in `app/src/main/jniLibs/`. Their provenance and licences are described in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) and `app/src/main/assets/emulator/NOTICE.txt`.
- Packaging an APK runs a check that packaged ARM libraries do not define ELF thread-local storage, because x86 hosts' ARM translation layers cannot load such libraries safely.
- Build artifacts, R8 mapping files, APKs and `local.properties` are gitignored and must stay out of commits.

### Release build

```bash
./gradlew :app:assembleRelease   # app/build/outputs/apk/release/app-release.apk
./gradlew :app:bundleRelease     # Android App Bundle, same checks
```

- **R8 shrinking** is enabled: code minification and resource shrinking run with the default optimized rules plus `app/proguard-rules.pro`.
- **Signing:** the build config signs releases with the standard development debug keystore (`~/.android/debug.keystore`). Those builds are intended for sideloading and self-distribution, not store publishing. Configure your own release signing config and bump `versionName` / `versionCode` in `app/build.gradle.kts` before publishing your own build.
- **Crash deobfuscation:** each release build archives its R8 mapping to `releases/mapping-<versionName>-<versionCode>-<mapId>.txt` (gitignored, local only).

## Tests

```bash
# JVM unit tests (JUnit 4 + Robolectric); also builds the host Rust library
./gradlew :app:testDebugUnitTest --console=plain

# One test class while iterating
./gradlew :app:testDebugUnitTest --tests 'com.huabi.lens.ui.HomeDecisionTest' --console=plain

# Rust crate unit tests
cargo test --manifest-path rust/huabi-core/Cargo.toml
```

- Unit tests live in `app/src/test/java/com/huabi/lens/`; HTML results are written to `app/build/reports/tests/testDebugUnitTest/index.html`.
- Robolectric is pinned to SDK 34 in `app/src/test/resources/robolectric.properties` because the toolchain is JDK 17.
- On-device instrumented tests live in `app/src/androidTest/`. They include OCR synthetic screens, parser corpus checks and benchmarks; run them with `./gradlew :app:connectedDebugAndroidTest` on an ARM device or ARM emulator.
- GitHub Actions runs the JVM unit tests and Rust tests on pushes and pull requests (`.github/workflows/ci.yml`).

## How data and models are shipped

- **In the repository and APK:** all source code and the bundled assets needed on first launch (grammar data, emulator notices and cores, the Korean Kengdic supplement, the VAD model, PaddleOCR starter models, icons and fonts).
- **Downloaded on demand:** large language packs, dictionaries, additional OCR models, offline neural translation models and on-device LLM translation models are not stored in this repository or APK. The app downloads them when you choose a language, pack or model, using the catalog in `app/src/main/assets/langpack_catalog.json`, and keeps them in app-private storage. Model packs keep their own licences.
- **Not in this repository:** the optional Mida + VOCR6 OCR weights are not part of the source tree because their licence is non-commercial only. The app has other OCR readers and can download supported packs on demand.
- **Never included:** games, ROMs, BIOS, firmware, console keys, copyrighted books, or API keys for online services. The emulator library starts empty and only plays game files you add yourself. Online providers use keys you enter; those secrets are stored encrypted with AES-256-GCM under a key held in the Android Keystore.

## Privacy and on-device design

Huabi Lens is built to work without an account, a cloud or a connection.

- **On-device by default:** OCR, tokenization, dictionary lookup, grammar analysis and offline translation run on the phone. There are no analytics, advertising or crash-reporting SDKs, and no telemetry.
- **Smart online + offline translation:** Lingva is enabled by default for online translation, and when the device has no internet the app automatically uses the offline translators for that session and returns to Lingva when connectivity comes back. Other online providers still require adding a key or enabling them; optional online voices remain opt-in.
- **History is off by default:** translation history and captured-image history are opt-in. The word log, reader library, settings and saves are stored in app-private storage on the device.
- **Network use is deliberate:** the app goes online only to download packs or models you request, refresh daily news, use an online service you configured, use the LAN companion page while you have started it, or load optional extras you ask for while viewing a word (such as additional example sentences or pronunciation recordings). Update checks are never automatic; updates are installed from Releases.
- **Optional known-word sync:** only contacts the server URL you enter, and only after you configure it.
- **LAN companion page:** runs only while you start it, on ports 8765 to 8775, and every request must carry a random per-session token. It is reachable only from your local network.

## Permissions and why they are needed

Permissions are requested in context, and you can decline optional ones and enable them later in Settings.

| Permission or capability | Why Huabi Lens uses it |
| --- | --- |
| `INTERNET`, `ACCESS_NETWORK_STATE` | On-demand pack and model downloads, daily news, the optional LAN companion page and online services you enable. Install-time permissions; capture, lookup, reading and grammar analysis do not require a connection. |
| `POST_NOTIFICATIONS` | Progress and completion notifications for capture sessions and downloads (runtime permission on Android 13+). Optional. |
| `SYSTEM_ALERT_WINDOW` | Floating lens icon, word pop-ups and translation overlays over other apps. Optional. |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION` | Keeps the OCR and translation capture session alive while you capture, including screen capture through Android's MediaProjection consent. |
| Accessibility service (`BIND_ACCESSIBILITY_SERVICE`) | Optional, and off until you enable it in Android Settings. Lets Huabi Lens read a chosen display without taking over the screen, and receive optional hardware hotkeys. |
| `RECORD_AUDIO` | Optional. Used only with Android's playback-audio capture (`AudioPlaybackCapture`) to attach a game's own audio to study cards. Huabi Lens does not record from the microphone. |
| `CAMERA` | Optional. Only for the camera translation tool. Camera hardware is declared as not required. |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Optional. Opens Android's battery-optimisation dialog from the "Keep running" help page so long capture sessions are not closed in the background. |
| `REQUEST_INSTALL_PACKAGES` | Optional. Lets the built-in updater hand a downloaded Huabi Lens APK to Android's package installer. No update check runs automatically. |
| Read/write-database permissions for compatible flashcard apps | Optional. Used only if you connect a compatible flashcard app, so Huabi Lens can add cards to its local deck. |

Huabi Lens does not request location, contacts, SMS, call logs, microphone recording or broad storage permissions. Images and books are opened through the system picker, share intents or document tree access you grant per folder.

## Project structure

```text
app/                     Android application (Kotlin, Jetpack Compose + XML Views)
  src/main/java/com/huabi/lens/   Feature packages: capture, ocr, dictionary, language,
                                  translation, reader, emulator, news, grammar, audio, ui, ...
  src/main/assets/                Bundled data: grammar guides, OCR/VAD starter models, pack catalog
  src/main/jniLibs/               Prebuilt libretro emulator cores per ARM ABI
  src/test/                       JVM unit tests (JUnit 4, Robolectric)
  src/androidTest/                Synthetic OCR, parser corpus and benchmark tests
  build.gradle.kts                App config, Rust/NDK build wiring, R8 mapping archive
mnn/                     On-device MNN inference runtime (arm64-v8a)
bergamot/                Offline Bergamot/slimt neural translation module (arm64-v8a)
audioprobe/              Low-latency audio path probe (both ABIs)
build-tools/             Host JVM compiler for dictionary and language packs
rust/huabi-core/         Rust JNI grammar matcher crate
site/                    Landing page and real app screenshots
gradle/libs.versions.toml  Dependency and plugin version catalog
vendor/                  OpenCL headers and loader submodules used by the native modules
```

## Licence and third-party notices

Huabi Lens is free software released under the **GNU General Public License v3.0**. See [LICENSE](LICENSE) for the full text. If you distribute a modified build, you must also make its source available under the same licence.

The Huabi Lens name, icon and visual identity identify this project; see [TRADEMARK.md](TRADEMARK.md). Modified or unofficial builds should use a different name, icon and application ID and must not imply they are official releases.

Huabi Lens builds on other open-source projects, datasets and models, each under its own licence. The summary is in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md), with fuller notices beside bundled assets (`app/src/main/assets/emulator/NOTICE.txt`, `app/src/main/assets/grammar/NOTICE.txt`, font and model licence files) and in the app under **Settings → Support → Thanks & credits**.

## Contributing

Contributions are welcome: bug fixes, device compatibility reports, translations, documentation and focused improvements.

- **Issues:** search existing issues first, then open one issue per topic. Include the app version (Settings), Android version, device model, exact steps to reproduce, expected versus actual behaviour, and logs or screenshots if useful. Remove personal data before posting. Do not attach ROMs, game dumps or copyrighted book text.
- **Pull requests:** branch from `main`, keep each change focused, follow the surrounding code style, and add or update unit tests for logic changes. Run `./gradlew :app:testDebugUnitTest --console=plain` and `cargo test --manifest-path rust/huabi-core/Cargo.toml` before opening the request, and describe the device or emulator testing you did.
- **Do not commit:** `local.properties`, API keys, APKs, downloaded packs or models, `releases/mapping-*.txt`, or local OCR test fixtures.
- By contributing, you agree that your contributions are licensed under GPL-3.0. For larger changes, open an issue first so the approach can be agreed before you invest time.

## Security

Please do not report security vulnerabilities in public issues. Use GitHub's private vulnerability reporting on the [Security tab](https://github.com/Shadowsx3/huabi-lens-app/security/advisories/new) and include the affected version and build, the component involved (for example pack download, companion page, or an optional online service), reproduction steps and potential impact. Please allow a reasonable window for a fix before disclosing publicly.

## Credits

Thank you to everyone who contributes code, translations, testing, documentation and issue reports, and to the authors and maintainers of the open-source projects, dictionaries, models and datasets that Huabi Lens depends on. The full list is on the in-app **Thanks & credits** page.

Special thanks to [dominostars](https://github.com/dominostars), creator of [PlayTranslate](https://github.com/dominostars/playtranslate), which Huabi Lens was originally forked from.

Huabi Lens is an independent project and is not affiliated with, endorsed by or sponsored by Nintendo or any console manufacturer.
