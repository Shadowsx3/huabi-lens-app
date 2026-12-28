//! `huabi_core` — native core for Huabi Lens.
//!
//! Layers:
//! * [`engine`]: pure-Rust grammar matcher (unit-testable without a JVM);
//! * [`fsrs`]: the authoritative FSRS-7 memory model, scheduler and weight
//!   optimizer (pure Rust, no JVM required for tests);
//! * [`korean`]: Korean romanization and lookup candidates;
//! * [`sentence`]: UTF-16 sentence-boundary scanning for JA/ZH/KO/TH/EN;
//! * `jni_api`: the `Java_com_huabi_lens_nativebridge_HuabiNative_*` and
//!   `Java_com_huabi_lens_nativebridge_FsrsNative_*` exports consumed by
//!   `HuabiNative.kt` / `FsrsNative.kt`. (The package/class names are spelled
//!   out in each exported symbol; a project-wide rename has to update both.)

pub mod engine;
pub mod fsrs;
pub mod korean;
pub mod thai_grammar;
pub mod chinese_grammar;
pub mod sentence;
mod jni_api;
