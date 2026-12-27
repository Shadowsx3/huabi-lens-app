# build-tools/AGENTS.md - host pack compiler

Read root `AGENTS.md` first. `:build-tools` is a plain Kotlin/JVM Gradle `application` module (not an Android module) that compiles gloss source databases into runtime language packs for the app.

## Layout

- `build.gradle.kts`: `kotlin.jvm` + `application`; `mainClass = "com.huabi.lens.buildtools.BuildTargetPackKt"`; working dir is the repo root; JDK 17 toolchain.
- `src/main/kotlin/com/huabi/lens/buildtools/BuildTargetPack.kt`: CLI entry point. Args: `--input <glosses.sqlite> --output <dir>`. Requires `manifest.json` next to the input SQLite file. Five passes:
  1. collect/intern strings from the `glosses` table (`pos, source, glosses, reading, examples, example_trans, misc`);
  2. write `strings.bin` (frequency-sorted string intern table, 1-indexed ids, little-endian offsets);
  3. build `data.bin` + `index.fst` (keys ordered by `source_lang, written` via SQLite `ORDER BY`, grouped by `(source_lang, written)`, sense rows with reading/pos/source/gloss/misc/example ids);
  4. run `SelfTest` against the generated files;
  5. write `manifest.json` (files, sizes, sha256, licences) and zip `manifest.json`, `index.fst`, `data.bin`, `strings.bin` into `<output>/<lang>.zip` (strips `target-` prefix from `langId`).
- `PackWriter.kt`: `StringIntern`, `writeStringsBin`, `GlossRow`, varint encoding helpers, key-block writing.
- `FstWriter.kt`: Lucene `FST<Long>` writer (`PositiveIntOutputs`) and `writeFst`.
- `SelfTest.kt`: reads the produced FST/data/strings back and checks them against the SQLite source rows; this is the built-in integrity gate and must keep passing for emitted packs.
- `build/` is generated output. Never edit it.

## Dependencies and constraints

- Uses `org.apache.lucene:lucene-core`, `org.xerial:sqlite-jdbc`, `com.google.gson:gson` from `gradle/libs.versions.toml`.
- Must remain pure JVM: no Android imports, no `android.*`, no `Context`. The app consumes the resulting binary format through its own reader (`language/FstTargetGlossDatabase.kt`, `language/TargetGlossDatabase.kt` and related classes).
- The on-disk format is shared between this writer and the app reader (`strings.bin`, `data.bin`, `index.fst`, `manifest.json`). A format change is a two-module change: update the app reader and bump the manifest/schema version; check `app/src/test/java/com/huabi/lens/language/*` pack/manifest tests and `scripts/verify_pack.py`.
- Generation order is part of the contract: keys must be added to the FST in strictly increasing lexicographic byte order; `FstWriter` relies on SQLite's BINARY collation under `ORDER BY source_lang, written`. Do not sort or group differently in Kotlin without updating the FST key order.
- Do not embed personal paths, API keys or licences you cannot redistribute. `manifest.json` licences/attribution come from the input source manifest and must be preserved.
- Data-building scripts under `scripts/` (`build_target_pack.py`, `build_jmdict.py`, `build_zh_dict.py`, `build_latin_dict.py`, `build_all_target_packs.py`, etc.) prepare the SQLite inputs and call this tool in some flows; do not duplicate their logic here.

## Build and run

From repo root with `JAVA_HOME=/opt/homebrew/opt/openjdk@17`:

```bash
./gradlew :build-tools:run --args="--input <path/to/glosses.sqlite> --output <out-dir>"
```

There is no separate unit-test source set in this module; its self-test runs inside every generation. Do not run this module concurrently with other Gradle tasks (single Gradle invocation at a time), and do not run it during doc-only work.
