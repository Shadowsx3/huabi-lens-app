//! `huabi_core` — native core for Huabi Lens.
//!
//! Two layers:
//! * [`engine`]: pure-Rust grammar matcher (unit-testable without a JVM);
//! * `jni_api`: the `Java_com_huabi_lens_nativebridge_HuabiNative_*` exports
//!   consumed by `HuabiNative.kt`. (The package/class names are spelled out
//!   in each exported symbol; a project-wide rename has to update both.)

pub mod engine;
pub mod korean;
mod jni_api;
