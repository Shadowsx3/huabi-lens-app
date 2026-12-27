# Third-party notices

Huabi Lens is released under the **GNU General Public License v3.0** (see [LICENSE](LICENSE)). It builds on open-source libraries, models, dictionaries and data sets that remain under their own licences. This file is a summary; the authoritative notices ship with the app and beside each bundled or downloaded asset.

## Emulator frontend and cores

- **LibretroDroid 0.14.0** — GPL-3.0. <https://github.com/Swordfish90/LibretroDroid>
- **mGBA libretro core** (GBA, GB, GBC) — Mozilla Public License 2.0, with inih (BSD-3-Clause) and blip_buf (LGPL-2.1) inside the core. <https://github.com/mgba-emu/mgba>
- **melonDS DS libretro core** (NDS) — GPL-3.0-or-later. <https://github.com/JesseTG/melonds-ds>
- **Nestopia libretro core** (NES) — GPL-2.0-or-later, with nes_ntsc under LGPL-2.1-or-later. <https://github.com/libretro/nestopia>
- **bsnes libretro core** (SNES) — GPL-3.0 only, with libco, nall, ruby and hiro under ISC-style licences. <https://github.com/libretro/bsnes>
- **PCSX-ReARMed libretro core** (PS1) — GPL-2.0-or-later. <https://github.com/libretro/pcsx_rearmed>
- **PPSSPP libretro core** (PSP) — GPL-2.0-or-later, bundling compatible permissive components such as zlib, Lua 5.4, libdeflate and snappy. <https://github.com/hrydgard/ppsspp>
- **Azahar libretro core** (3DS, arm64-v8a only), based on Citra — GPL-3.0-or-later. <https://github.com/azahar-emu/azahar> (master commit `303e667`). The bundled build enables Azahar's CPU software renderer with a one-line CMake option change, recorded in `tools/patches/azahar-software-renderer.patch` in the source repository.

The prebuilt `app/src/main/jniLibs/<abi>/lib<core>_libretro_android.so` libraries are packaged per ABI (Azahar is arm64-v8a only). Full licence texts and provenance are in `app/src/main/assets/emulator/`. No games, ROMs, BIOS, firmware or console keys are distributed.

## OCR, translation and inference

- **Google ML Kit** text recognition and translation (on-device SDK).
- **PaddleOCR / PP-OCR** detector and recognizer models — Apache-2.0.
- **MNN** inference runtime — Apache-2.0. <https://github.com/alibaba/MNN>
- **ONNX Runtime** — MIT.
- **OpenCV** — Apache-2.0.
- **Silero VAD** — MIT (full licence in `app/src/main/assets/vad/SILERO_LICENSE.txt`).
- **slimt / Mozilla Bergamot** offline translation engine — MPL-2.0 / Apache-2.0; model assets keep their own licences. <https://github.com/jerinphilip/slimt>
- **Sudachi** and **SudachiDict** — Apache-2.0.
- **HanLP** — Apache-2.0.
- **KOMORAN** Korean morphological analyzer — Apache-2.0.
- **Kengdic-derived Korean dictionary supplement** (`app/src/main/assets/korean/ko_supplement.sqlite`) — MPL-2.0 / LGPL-2.0-or-later; see `app/src/main/assets/korean/NOTICE.txt`.
- **Revised Romanization of Korean** and the original Huabi Lens 59-point Korean grammar guide.
- **OpenCC4j** and OpenCC dictionaries — Apache-2.0.
- **Apache Lucene** analyzers and **Snowball** stemmers — Apache-2.0.
- Optional downloadable OCR models (for example Meiki OCR and other reader packs) are fetched on demand and keep the licence shipped by their authors. The non-commercial Mida + VOCR6 weights are not part of this source tree.

## Dictionaries and language data

- **JMdict, KANJIDIC2 and JMnedict** — EDRDG, Creative Commons Attribution-ShareAlike 4.0. <https://www.edrdg.org/>
- **CC-CEDICT** — Creative Commons Attribution-ShareAlike 4.0. <https://cc-cedict.org/>
- **Unihan Database** — Unicode License v3.
- **OpenJLPT grammar data** — Creative Commons Attribution-ShareAlike 4.0. <https://github.com/evanclan/OpenJLPT>
- **Tatoeba example sentences** — Creative Commons Attribution 2.0.
- **PanLex** — CC0.
- **Wiktionary-derived data** — Creative Commons Attribution-ShareAlike.
- **Jiten-style deconjugation rules** (`app/src/main/assets/jiten/deconjugator.json`) and the Chinese/Japanese/Korean grammar notes authored for Huabi Lens. The Huabi Lens-authored grammar explanations and edits are released under the same licence as the rest of this repository.

Downloadable dictionary, translation and model packs are fetched only when you choose them and keep their own notices; the app's **Settings → Support → Thanks & credits** page lists them in the app.

## Fonts

- **Zen Maru Gothic** — SIL Open Font License 1.1 (see `app/src/main/assets/fonts/OFL-ZenMaruGothic.txt`).
- **LXGW WenKai** — SIL Open Font License 1.1 (see `app/src/main/assets/fonts/OFL-LXGWWenKai.txt`).

## Other libraries

AndroidX / Jetpack Compose, Kotlin coroutines, OkHttp, Gson, Coil, CameraX, Material Components and other Maven dependencies keep their respective licences; their coordinates and versions are listed in `gradle/libs.versions.toml` and `app/build.gradle.kts`.

## Bundled notices

- `app/src/main/assets/emulator/NOTICE.txt`
- `app/src/main/assets/emulator/LICENSE-GPL-3.0.txt`
- `app/src/main/assets/emulator/LICENSE-MPL-2.0.txt`
- `app/src/main/assets/grammar/NOTICE.txt`
- `app/src/main/assets/vad/SILERO_LICENSE.txt`
- `app/src/main/assets/fonts/OFL-LXGWWenKai.txt`
- `app/src/main/assets/fonts/OFL-ZenMaruGothic.txt`
