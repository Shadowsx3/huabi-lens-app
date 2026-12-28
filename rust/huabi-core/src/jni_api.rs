//! JNI entry points for `com.huabi.lens.nativebridge.HuabiNative`.
//!
//! Every exported function:
//! * is `extern "system"` with the standard `Java_<package>_<Class>_<method>`
//!   name (the Kotlin methods are members of a Kotlin `object`, so the second
//!   argument is the singleton instance `jobject`);
//! * wraps its body in `catch_unwind` so a Rust panic never unwinds across the
//!   FFI boundary (it becomes a Java `IllegalStateException`, or an empty
//!   result for the release/version helpers);
//! * never leaks handles: compiled [`MatcherSet`]s live in a bounded table
//!   (oldest handle evicted beyond [`MAX_HANDLES`]) and can be released
//!   explicitly with `nativeReleaseMatcher`.

use crate::engine::{MatcherMeta, MatcherSet, RawVariant};
use crate::fsrs::{
    clip_weights, encode_step_outcome, initial_memory, next_interval_for_stability,
    next_interval_for_state, optimize_weights, retrievability, scale_memory_to_interval,
    schedule_all, schedule_step, validate_weights, CardState, FsrsState, MemoryState,
    OptimizeOptions, OptimizeStatus, Parameters, Rating, ReviewEvent, SchedulerConfig,
    DEFAULT_WEIGHTS, PARAM_LEN, S_MAX, S_MIN, STEP_RESULT_LEN,
};
use jni::objects::{JBooleanArray, JDoubleArray, JIntArray, JObject, JObjectArray, JString};
use jni::sys::{
    jboolean, jdouble, jdoubleArray, jint, jintArray, jlong, jobjectArray, JNI_FALSE, JNI_TRUE,
};
use jni::JNIEnv;
use std::collections::{HashMap, VecDeque};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{Arc, Mutex, OnceLock};

/// Upper bound on live compiled matcher sets in this process. The app only
/// ever creates one (GrammarDatabase loads once); tests and hot reloads create
/// a handful. Beyond the bound the oldest handle is evicted.
pub const MAX_HANDLES: usize = 32;

#[derive(Default)]
struct HandleTable {
    last_id: i64,
    map: HashMap<i64, Arc<MatcherSet>>,
    order: VecDeque<i64>,
}

impl HandleTable {
    fn insert(&mut self, set: MatcherSet) -> i64 {
        while self.map.len() >= MAX_HANDLES {
            match self.order.pop_front() {
                Some(old) => {
                    self.map.remove(&old);
                }
                None => break,
            }
        }
        self.last_id += 1;
        let id = self.last_id;
        self.map.insert(id, Arc::new(set));
        self.order.push_back(id);
        id
    }

    fn get(&self, id: i64) -> Option<Arc<MatcherSet>> {
        self.map.get(&id).cloned()
    }

    fn remove(&mut self, id: i64) -> bool {
        let removed = self.map.remove(&id).is_some();
        if removed {
            self.order.retain(|&x| x != id);
        }
        removed
    }

    #[cfg(test)]
    fn len(&self) -> usize {
        self.map.len()
    }
}

fn handles() -> &'static Mutex<HandleTable> {
    static TABLE: OnceLock<Mutex<HandleTable>> = OnceLock::new();
    TABLE.get_or_init(|| Mutex::new(HandleTable::default()))
}

fn panic_message(payload: Box<dyn std::any::Any + Send>) -> String {
    if let Some(s) = payload.downcast_ref::<&str>() {
        (*s).to_string()
    } else if let Some(s) = payload.downcast_ref::<String>() {
        s.clone()
    } else {
        "unknown panic payload".to_string()
    }
}

fn read_string_array(env: &mut JNIEnv, arr: &JObjectArray) -> Result<Vec<String>, String> {
    let len = env
        .get_array_length(arr)
        .map_err(|e| format!("get_array_length(string[]): {e}"))?;
    let mut out = Vec::with_capacity(len.max(0) as usize);
    for i in 0..len {
        let obj = env
            .get_object_array_element(arr, i)
            .map_err(|e| format!("get_object_array_element({i}): {e}"))?;
        let jstr = JString::from(obj);
        let s: String = env
            .get_string(&jstr)
            .map_err(|e| format!("get_string(element {i}): {e}"))?
            .into();
        out.push(s);
    }
    Ok(out)
}

fn read_int_array(env: &mut JNIEnv, arr: &JIntArray) -> Result<Vec<jint>, String> {
    let len = env
        .get_array_length(arr)
        .map_err(|e| format!("get_array_length(int[]): {e}"))?;
    let mut buf = vec![0 as jint; len.max(0) as usize];
    if !buf.is_empty() {
        env.get_int_array_region(arr, 0, &mut buf)
            .map_err(|e| format!("get_int_array_region: {e}"))?;
    }
    Ok(buf)
}

fn read_bool_array(env: &mut JNIEnv, arr: &JBooleanArray) -> Result<Vec<bool>, String> {
    let len = env
        .get_array_length(arr)
        .map_err(|e| format!("get_array_length(boolean[]): {e}"))?;
    let mut buf = vec![0 as jboolean; len.max(0) as usize];
    if !buf.is_empty() {
        env.get_boolean_array_region(arr, 0, &mut buf)
            .map_err(|e| format!("get_boolean_array_region: {e}"))?;
    }
    Ok(buf.into_iter().map(|b| b != 0).collect())
}

fn new_filled_int_array<'local>(
    env: &mut JNIEnv<'local>,
    values: &[jint],
) -> Result<JIntArray<'local>, String> {
    let arr = env
        .new_int_array(values.len() as jint)
        .map_err(|e| format!("new_int_array: {e}"))?;
    if !values.is_empty() {
        env.set_int_array_region(&arr, 0, values)
            .map_err(|e| format!("set_int_array_region: {e}"))?;
    }
    Ok(arr)
}

fn read_double_array(env: &mut JNIEnv, arr: &JDoubleArray) -> Result<Vec<f64>, String> {
    let len = env
        .get_array_length(arr)
        .map_err(|e| format!("get_array_length(double[]): {e}"))?;
    let mut buf = vec![0.0f64; len.max(0) as usize];
    if !buf.is_empty() {
        env.get_double_array_region(arr, 0, &mut buf)
            .map_err(|e| format!("get_double_array_region: {e}"))?;
    }
    Ok(buf)
}

fn new_filled_double_array<'local>(
    env: &mut JNIEnv<'local>,
    values: &[f64],
) -> Result<JDoubleArray<'local>, String> {
    let arr = env
        .new_double_array(values.len() as jint)
        .map_err(|e| format!("new_double_array: {e}"))?;
    if !values.is_empty() {
        env.set_double_array_region(&arr, 0, values)
            .map_err(|e| format!("set_double_array_region: {e}"))?;
    }
    Ok(arr)
}

/// Builds a `java.lang.String[]` with one element per entry in `values`.
fn new_filled_string_array<'local>(
    env: &mut JNIEnv<'local>,
    values: &[String],
) -> Result<JObjectArray<'local>, String> {
    let mut arr = env
        .new_object_array(values.len() as jint, "java/lang/String", JObject::null())
        .map_err(|e| format!("new_object_array: {e}"))?;
    for (i, value) in values.iter().enumerate() {
        let jstr = env
            .new_string(value)
            .map_err(|e| format!("new_string({i}): {e}"))?;
        env.set_object_array_element(&arr, i as jint, jstr)
            .map_err(|e| format!("set_object_array_element({i}): {e}"))?;
    }
    // Silence the unused-mut warning on bindings where set_object_array_element
    // takes &mut; the call above uses &arr through auto-reborrow.
    let _ = &mut arr;
    Ok(arr)
}

fn build_handle(
    patterns: Vec<String>,
    sources: Vec<String>,
    variant_matcher: Vec<jint>,
    variant_literal: Vec<jint>,
    ids: Vec<String>,
    pattern_len: Vec<jint>,
    level_rank: Vec<jint>,
    skip: Vec<bool>,
) -> Result<jlong, String> {
    let n = patterns.len();
    if sources.len() != n || variant_matcher.len() != n || variant_literal.len() != n {
        return Err(format!(
            "variant metadata length mismatch: patterns={n}, sources={}, matcher={}, literal={}",
            sources.len(),
            variant_matcher.len(),
            variant_literal.len()
        ));
    }
    let m = ids.len();
    if pattern_len.len() != m || level_rank.len() != m || skip.len() != m {
        return Err(format!(
            "matcher metadata length mismatch: ids={m}, patternLen={}, levelRank={}, skip={}",
            pattern_len.len(),
            level_rank.len(),
            skip.len()
        ));
    }
    let metas: Vec<MatcherMeta> = (0..m)
        .map(|i| MatcherMeta {
            id: ids[i].clone(),
            pattern_len: pattern_len[i],
            level_rank: level_rank[i],
            skip: skip[i],
        })
        .collect();
    let mut variants = Vec::with_capacity(n);
    for i in 0..n {
        if variant_matcher[i] < 0 {
            return Err(format!("variant {i} has negative matcher index {}", variant_matcher[i]));
        }
        variants.push(RawVariant {
            matcher: variant_matcher[i] as usize,
            literal: variant_literal[i],
            source: sources[i].clone(),
            pattern: patterns[i].clone(),
        });
    }
    let set = MatcherSet::compile(&metas, &variants)?;
    let id = handles()
        .lock()
        .map_err(|_| "handle table mutex poisoned".to_string())?
        .insert(set);
    Ok(id)
}

fn throw(env: &mut JNIEnv, msg: String) {
    let _ = env.throw_new("java/lang/IllegalStateException", msg.as_str());
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_huabi_lens_nativebridge_HuabiNative_nativeCreateMatcher<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    patterns: JObjectArray<'local>,
    sources: JObjectArray<'local>,
    variant_matcher: JIntArray<'local>,
    variant_literal: JIntArray<'local>,
    matcher_ids: JObjectArray<'local>,
    matcher_pattern_len: JIntArray<'local>,
    matcher_level_rank: JIntArray<'local>,
    matcher_skip: JBooleanArray<'local>,
) -> jlong {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<jlong, String> {
        let patterns = read_string_array(&mut env, &patterns)?;
        let sources = read_string_array(&mut env, &sources)?;
        let variant_matcher = read_int_array(&mut env, &variant_matcher)?;
        let variant_literal = read_int_array(&mut env, &variant_literal)?;
        let ids = read_string_array(&mut env, &matcher_ids)?;
        let pattern_len = read_int_array(&mut env, &matcher_pattern_len)?;
        let level_rank = read_int_array(&mut env, &matcher_level_rank)?;
        let skip = read_bool_array(&mut env, &matcher_skip)?;
        build_handle(
            patterns,
            sources,
            variant_matcher,
            variant_literal,
            ids,
            pattern_len,
            level_rank,
            skip,
        )
    }));
    match outcome {
        Ok(Ok(handle)) => handle,
        Ok(Err(msg)) => {
            throw(&mut env, format!("huabi_core createMatcher failed: {msg}"));
            0
        }
        Err(payload) => {
            throw(
                &mut env,
                format!("huabi_core createMatcher panicked: {}", panic_message(payload)),
            );
            0
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_HuabiNative_nativeMatchSentence<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
    sentence: JString<'local>,
    max: jint,
) -> jintArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<jint>, String> {
        let text: String = env
            .get_string(&sentence)
            .map_err(|e| format!("get_string(sentence): {e}"))?
            .into();
        let set: Option<Arc<MatcherSet>> = handles()
            .lock()
            .map_err(|_| "handle table mutex poisoned".to_string())?
            .get(handle);
        let Some(set) = set else {
            return Err(format!("unknown matcher handle {handle}"));
        };
        let indices = set.match_sentence(&text, max);
        Ok(indices.into_iter().map(|i| i as jint).collect())
    }));
    match outcome {
        Ok(Ok(values)) => match new_filled_int_array(&mut env, &values) {
            Ok(arr) => arr.into_raw(),
            Err(msg) => {
                throw(&mut env, format!("huabi_core matchSentence failed: {msg}"));
                std::ptr::null_mut()
            }
        },
        Ok(Err(msg)) => {
            throw(&mut env, format!("huabi_core matchSentence failed: {msg}"));
            std::ptr::null_mut()
        }
        Err(payload) => {
            throw(
                &mut env,
                format!("huabi_core matchSentence panicked: {}", panic_message(payload)),
            );
            std::ptr::null_mut()
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_HuabiNative_nativeReleaseMatcher<'local>(
    _env: JNIEnv<'local>,
    _this: JObject<'local>,
    handle: jlong,
) -> jboolean {
    let removed = catch_unwind(AssertUnwindSafe(|| {
        handles()
            .lock()
            .map(|mut table| table.remove(handle))
            .unwrap_or(false)
    }))
    .unwrap_or(false);
    if removed {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_HuabiNative_nativeCoreVersion<'local>(
    env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> JString<'local> {
    let text = catch_unwind(|| {
        format!("{}/{}", env!("CARGO_PKG_VERSION"), std::env::consts::ARCH)
    })
    .unwrap_or_else(|_| "unknown".to_string());
    env.new_string(text).unwrap_or_default()
}

/// Korean pronunciation hint (Revised Romanization, "as it is said") for one
/// token. Pure Rust; called on every token in the reader/word chips.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_HuabiNative_nativeRomanizeKorean<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    text: JString<'local>,
) -> JString<'local> {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<String, String> {
        let input: String = env
            .get_string(&text)
            .map_err(|e| format!("get_string(text): {e}"))?
            .into();
        Ok(crate::korean::romanize(&input))
    }));
    match outcome {
        Ok(Ok(result)) => env.new_string(result).unwrap_or_default(),
        Ok(Err(msg)) => {
            throw(&mut env, format!("huabi_core romanizeKorean failed: {msg}"));
            env.new_string("").unwrap_or_default()
        }
        Err(payload) => {
            throw(
                &mut env,
                format!(
                    "huabi_core romanizeKorean panicked: {}",
                    panic_message(payload)
                ),
            );
            env.new_string("").unwrap_or_default()
        }
    }
}

/// Ordered dictionary-form candidates for a Korean surface or lemma.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_HuabiNative_nativeKoreanLookupCandidates<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    text: JString<'local>,
) -> jobjectArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<String>, String> {
        let input: String = env
            .get_string(&text)
            .map_err(|e| format!("get_string(text): {e}"))?
            .into();
        Ok(crate::korean::lookup_candidates(&input))
    }));
    match outcome {
        Ok(Ok(values)) => match new_filled_string_array(&mut env, &values) {
            Ok(arr) => arr.into_raw(),
            Err(msg) => {
                throw(
                    &mut env,
                    format!("huabi_core koreanLookupCandidates failed: {msg}"),
                );
                std::ptr::null_mut()
            }
        },
        Ok(Err(msg)) => {
            throw(
                &mut env,
                format!("huabi_core koreanLookupCandidates failed: {msg}"),
            );
            std::ptr::null_mut()
        }
        Err(payload) => {
            throw(
                &mut env,
                format!(
                    "huabi_core koreanLookupCandidates panicked: {}",
                    panic_message(payload)
                ),
            );
            std::ptr::null_mut()
        }
    }
}

// ===========================================================================
// Sentence-boundary exports for com.huabi.lens.nativebridge.HuabiNative
// ===========================================================================
//
// The Kotlin `SentenceBoundaries` / `JapaneseSentenceSplitter` wrappers pass
// the Java String directly (no Kotlin char[] copy) and receive a flat `int[]`
// of UTF-16 offsets. The JNI layer reads the Java String's UTF-16 code units
// directly via GetStringLength/GetStringRegion, so offsets are exact Kotlin
// String indices (surrogate pairs and lone surrogates included) with no
// intermediate modified-UTF-8 decode. Every entry point catches panics and
// throws `IllegalStateException` on failure, matching the grammar exports.

fn read_jstring_utf16(env: &mut JNIEnv, text: &JString) -> Result<Vec<u16>, String> {
    use jni::sys::{jchar, JNIEnv as RawJniEnv};
    let raw_ptr = env.get_raw();
    if raw_ptr.is_null() {
        return Err("null JNIEnv".to_string());
    }
    // `get_raw` returns `*mut sys::JNIEnv` where `sys::JNIEnv` is itself a
    // pointer to the JNI function table; JNI functions take that outer
    // pointer as the environment argument.
    let table = unsafe {
        let raw_env: RawJniEnv = *raw_ptr;
        if raw_env.is_null() {
            return Err("null JNI function table".to_string());
        }
        &*raw_env
    };
    let len_fn = table
        .GetStringLength
        .ok_or_else(|| "JNI GetStringLength unavailable".to_string())?;
    let len = unsafe { len_fn(raw_ptr, text.as_raw()) };
    if len <= 0 {
        return Ok(Vec::new());
    }
    let mut buf: Vec<u16> = vec![0u16; len as usize];
    let region_fn = table
        .GetStringRegion
        .ok_or_else(|| "JNI GetStringRegion unavailable".to_string())?;
    unsafe {
        region_fn(
            raw_ptr,
            text.as_raw(),
            0,
            len,
            buf.as_mut_ptr() as *mut jchar,
        );
    }
    Ok(buf)
}

fn finish_int_array(
    env: &mut JNIEnv,
    outcome: std::thread::Result<Result<Vec<jint>, String>>,
    what: &str,
) -> jintArray {
    match outcome {
        Ok(Ok(values)) => match new_filled_int_array(env, &values) {
            Ok(arr) => arr.into_raw(),
            Err(msg) => {
                throw(env, format!("huabi_core {what} failed: {msg}"));
                std::ptr::null_mut()
            }
        },
        Ok(Err(msg)) => {
            throw(env, format!("huabi_core {what} failed: {msg}"));
            std::ptr::null_mut()
        }
        Err(payload) => {
            throw(
                env,
                format!(
                    "huabi_core {what} panicked: {}",
                    panic_message(payload)
                ),
            );
            std::ptr::null_mut()
        }
    }
}

/// `SentenceBoundaries.ends`: terminal end offsets (UTF-16), excluding a
/// trailing unterminated piece.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_HuabiNative_nativeSentenceEnds<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    text: JString<'local>,
    start: jint,
    end: jint,
    break_on_newline: jboolean,
    ellipsis_as_boundary: jboolean,
) -> jintArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<jint>, String> {
        let units = read_jstring_utf16(&mut env, &text)?;
        Ok(crate::sentence::sentence_ends_units(
            &units,
            start,
            end,
            break_on_newline != 0,
            ellipsis_as_boundary != 0,
        ))
    }));
    finish_int_array(&mut env, outcome, "sentenceEnds")
}

/// `SentenceBoundaries.ranges` as flat `[start, end, ...]` (end-exclusive).
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_HuabiNative_nativeSentenceRanges<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    text: JString<'local>,
    start: jint,
    end: jint,
    break_on_newline: jboolean,
    ellipsis_as_boundary: jboolean,
) -> jintArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<jint>, String> {
        let units = read_jstring_utf16(&mut env, &text)?;
        Ok(crate::sentence::sentence_ranges_units(
            &units,
            start,
            end,
            break_on_newline != 0,
            ellipsis_as_boundary != 0,
        ))
    }));
    finish_int_array(&mut env, outcome, "sentenceRanges")
}

/// `JapaneseSentenceSplitter.split` as flat `[start, end, ...]` slices
/// (trimmed, non-empty, end-exclusive).
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_HuabiNative_nativeSentenceSlices<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    text: JString<'local>,
) -> jintArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<jint>, String> {
        let units = read_jstring_utf16(&mut env, &text)?;
        Ok(crate::sentence::sentence_slices_units(&units))
    }));
    finish_int_array(&mut env, outcome, "sentenceSlices")
}

// ===========================================================================
// FSRS-7 exports for com.huabi.lens.nativebridge.FsrsNative
// ===========================================================================
//
// Every function below wraps its body in `catch_unwind`. Invalid inputs throw
// `java/lang/IllegalArgumentException`; panics and JNI/environment failures
// throw `java/lang/IllegalStateException`. No function aborts the process.
// Array-returning functions return a null reference when a Java exception is
// pending. The Kotlin wrapper (`FsrsNative.kt`) checks the library on load and
// rethrows load failures, so these entry points are only reached with the
// native library present.
//
// Result conventions (see `crate::fsrs::encode_step_outcome` for the step
// layout): all numeric fields are returned as `double`, including integer
// fields (epoch milliseconds are exact in IEEE-754 doubles); NaN marks an
// absent optional value (`retrievabilityBefore`, `lastReviewedAtMs`).

fn throw_illegal_argument(env: &mut JNIEnv, msg: String) {
    let _ = env.throw_new("java/lang/IllegalArgumentException", msg.as_str());
}

fn finish_double_array(
    env: &mut JNIEnv,
    outcome: std::thread::Result<Result<Option<Vec<f64>>, String>>,
    what: &str,
) -> jdoubleArray {
    match outcome {
        Ok(Ok(Some(values))) => match new_filled_double_array(env, &values) {
            Ok(arr) => arr.into_raw(),
            Err(msg) => {
                throw(env, format!("huabi_core {what} failed: {msg}"));
                std::ptr::null_mut()
            }
        },
        // Explicit "no result" outcome (e.g. optimizer insufficient data).
        Ok(Ok(None)) => std::ptr::null_mut(),
        Ok(Err(msg)) => {
            throw_illegal_argument(env, format!("huabi_core {what}: {msg}"));
            std::ptr::null_mut()
        }
        Err(payload) => {
            throw(
                env,
                format!("huabi_core {what} panicked: {}", panic_message(payload)),
            );
            std::ptr::null_mut()
        }
    }
}

fn finish_double(
    env: &mut JNIEnv,
    outcome: std::thread::Result<Result<f64, String>>,
    what: &str,
) -> jdouble {
    match outcome {
        Ok(Ok(value)) => value,
        Ok(Err(msg)) => {
            throw_illegal_argument(env, format!("huabi_core {what}: {msg}"));
            0.0
        }
        Err(payload) => {
            throw(
                env,
                format!("huabi_core {what} panicked: {}", panic_message(payload)),
            );
            0.0
        }
    }
}

fn finish_jint(
    env: &mut JNIEnv,
    outcome: std::thread::Result<Result<jint, String>>,
    what: &str,
) -> jint {
    match outcome {
        Ok(Ok(value)) => value,
        Ok(Err(msg)) => {
            throw_illegal_argument(env, format!("huabi_core {what}: {msg}"));
            0
        }
        Err(payload) => {
            throw(
                env,
                format!("huabi_core {what} panicked: {}", panic_message(payload)),
            );
            0
        }
    }
}

fn finish_jboolean(
    env: &mut JNIEnv,
    outcome: std::thread::Result<Result<bool, String>>,
    what: &str,
) -> jboolean {
    match outcome {
        Ok(Ok(true)) => JNI_TRUE,
        Ok(Ok(false)) => JNI_FALSE,
        Ok(Err(msg)) => {
            throw_illegal_argument(env, format!("huabi_core {what}: {msg}"));
            JNI_FALSE
        }
        Err(payload) => {
            throw(
                env,
                format!("huabi_core {what} panicked: {}", panic_message(payload)),
            );
            JNI_FALSE
        }
    }
}

fn read_validated_weights(env: &mut JNIEnv, weights: &JDoubleArray) -> Result<[f64; PARAM_LEN], String> {
    let raw = read_double_array(env, weights)?;
    let params = Parameters::from_weights(&raw, false)?;
    Ok(*params.weights())
}

#[allow(clippy::too_many_arguments)]
fn build_card_from_jni(
    card_id: String,
    state: jint,
    stability: f64,
    stability_fast: f64,
    difficulty: f64,
    due_at_ms: jlong,
    last_reviewed_at_ms: jlong,
    last_rating: jint,
    reps: jint,
    lapses: jint,
    learning_step: jint,
    scheduled_days: f64,
    created_at_ms: jlong,
) -> Result<CardState, String> {
    let state = FsrsState::from_code(state)
        .ok_or_else(|| format!("unknown FSRS state code {state} (expected 0..=3)"))?;
    let last_rating = if last_rating == 0 {
        None
    } else {
        Some(
            Rating::from_value(last_rating)
                .ok_or_else(|| format!("unknown lastRating {last_rating} (expected 0..=4)"))?,
        )
    };
    // Negative lastReviewedAtMs is the JNI sentinel for "never reviewed".
    let last_reviewed_at_ms = if last_reviewed_at_ms < 0 {
        None
    } else {
        Some(last_reviewed_at_ms)
    };
    let card = CardState {
        card_id,
        state,
        stability,
        stability_fast,
        difficulty,
        due_at_ms,
        last_reviewed_at_ms,
        last_rating,
        reps,
        lapses,
        learning_step,
        scheduled_days,
        created_at_ms,
    };
    card.validate()?;
    Ok(card)
}

#[allow(clippy::too_many_arguments)]
fn build_config_from_jni(
    weights: &[f64; PARAM_LEN],
    desired_retention: f64,
    learning_steps: Vec<f64>,
    relearning_steps: Vec<f64>,
    graduating_interval_days: f64,
    allow_model_override: bool,
    enable_fuzz: bool,
    maximum_interval_days: f64,
) -> Result<SchedulerConfig, String> {
    let parameters = Parameters::from_weights(weights, false)?;
    let config = SchedulerConfig {
        desired_retention,
        learning_steps,
        relearning_steps,
        graduating_interval_days,
        allow_model_override,
        enable_fuzz,
        maximum_interval_days,
        parameters,
    };
    config.validate()?;
    Ok(config)
}

/// Returns the Rust engine identity string.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsVersion<'local>(
    env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> JString<'local> {
    let text = catch_unwind(|| {
        format!(
            "FSRS-7 (final, 34 weights, dual-stability); huabi-core {}",
            env!("CARGO_PKG_VERSION")
        )
    })
    .unwrap_or_else(|_| "unknown".to_string());
    env.new_string(text).unwrap_or_default()
}

/// Returns the official optimized FSRS-7 default weights (34 doubles).
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsDefaultWeights<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
) -> jdoubleArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Option<Vec<f64>>, String> {
        Ok(Some(DEFAULT_WEIGHTS.to_vec()))
    }));
    finish_double_array(&mut env, outcome, "fsrsDefaultWeights")
}

/// Clips a 34-value weights array to the FSRS-7 bounds and cross-parameter
/// rules; throws `IllegalArgumentException` when the length is not 34 or any
/// value is non-finite.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsClipWeights<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    weights: JDoubleArray<'local>,
) -> jdoubleArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Option<Vec<f64>>, String> {
        let raw = read_double_array(&mut env, &weights)?;
        let clipped = clip_weights(&raw)?;
        Ok(Some(clipped.to_vec()))
    }));
    finish_double_array(&mut env, outcome, "fsrsClipWeights")
}

/// Returns true when the array has 34 finite weights satisfying all bounds.
/// Never throws for a syntactically valid array.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsValidateWeights<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    weights: JDoubleArray<'local>,
) -> jboolean {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<bool, String> {
        let raw = read_double_array(&mut env, &weights)?;
        Ok(validate_weights(&raw).is_ok())
    }));
    finish_jboolean(&mut env, outcome, "fsrsValidateWeights")
}

/// Initial memory state `[stability, stabilityFast, difficulty]` for a first
/// rating 1..=4.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsInitialMemory<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    rating: jint,
    weights: JDoubleArray<'local>,
) -> jdoubleArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Option<Vec<f64>>, String> {
        let rating = Rating::from_value(rating)
            .ok_or_else(|| format!("unknown FSRS rating {rating} (expected 1..=4)"))?;
        let weights = read_validated_weights(&mut env, &weights)?;
        let memory = initial_memory(&weights, rating);
        Ok(Some(vec![
            memory.stability,
            memory.stability_fast,
            memory.difficulty,
        ]))
    }));
    finish_double_array(&mut env, outcome, "fsrsInitialMemory")
}

/// Symmetric-state recall prediction `(S, S_f = S, D = 5)` with the official
/// default weights at `elapsedDays` (fractional days). Negative elapsed time
/// counts as zero; non-finite arguments throw `IllegalArgumentException`.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsPredictRetrievability<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    stability: jdouble,
    elapsed_days: jdouble,
) -> jdouble {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<f64, String> {
        if !stability.is_finite() {
            return Err(format!("stability must be finite; got {stability}"));
        }
        if !elapsed_days.is_finite() {
            return Err(format!("elapsedDays must be finite; got {elapsed_days}"));
        }
        let s = stability.clamp(S_MIN, S_MAX);
        let memory = MemoryState {
            stability: s,
            stability_fast: s,
            difficulty: 5.0,
        };
        Ok(retrievability(&DEFAULT_WEIGHTS, &memory, elapsed_days))
    }));
    finish_double(&mut env, outcome, "fsrsPredictRetrievability")
}

/// Full-state recall prediction with explicit memory state and weights.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsRetrievability<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    stability: jdouble,
    stability_fast: jdouble,
    difficulty: jdouble,
    elapsed_days: jdouble,
    weights: JDoubleArray<'local>,
) -> jdouble {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<f64, String> {
        let weights = read_validated_weights(&mut env, &weights)?;
        let memory = MemoryState::new(stability, stability_fast, difficulty)?;
        if !elapsed_days.is_finite() {
            return Err(format!("elapsedDays must be finite; got {elapsed_days}"));
        }
        Ok(retrievability(&weights, &memory, elapsed_days))
    }));
    finish_double(&mut env, outcome, "fsrsRetrievability")
}

/// Whole-day interval for a single stability using the symmetric state and
/// official default weights: `floor(fractionalIntervalDays)` in `0..=36500`.
/// Use `nativeFsrsNextIntervalDays` when fractional days are needed.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsNextInterval<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    stability: jdouble,
    desired_retention: jdouble,
) -> jint {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<jint, String> {
        let days =
            next_interval_for_stability(&DEFAULT_WEIGHTS, stability, desired_retention)?;
        Ok(days.floor().clamp(0.0, S_MAX) as jint)
    }));
    finish_jint(&mut env, outcome, "fsrsNextInterval")
}

/// Fractional interval in days for a single stability (symmetric state
/// `(S, S, 5)`) with explicit weights.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsNextIntervalDays<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    stability: jdouble,
    desired_retention: jdouble,
    weights: JDoubleArray<'local>,
) -> jdouble {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<f64, String> {
        let weights = read_validated_weights(&mut env, &weights)?;
        next_interval_for_stability(&weights, stability, desired_retention)
    }));
    finish_double(&mut env, outcome, "fsrsNextIntervalDays")
}

/// Fractional interval in days at which the supplied memory state reaches
/// `desiredRetention`, with explicit weights.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsNextIntervalForMemory<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    stability: jdouble,
    stability_fast: jdouble,
    difficulty: jdouble,
    desired_retention: jdouble,
    weights: JDoubleArray<'local>,
) -> jdouble {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<f64, String> {
        let weights = read_validated_weights(&mut env, &weights)?;
        let memory = MemoryState::new(stability, stability_fast, difficulty)?;
        next_interval_for_state(&weights, &memory, desired_retention)
    }));
    finish_double(&mut env, outcome, "fsrsNextIntervalForMemory")
}

/// Scales a neutral stability shape to `intervalDays` at `targetRetention`
/// (SM-2 migration helper; `fsrs-rs` `scale_memory_state_to_interval`).
/// Returns `[stability, stabilityFast, difficulty]`.
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsScaleMemoryToInterval<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    interval_days: jdouble,
    target_retention: jdouble,
    difficulty: jdouble,
    shape_stability: jdouble,
    shape_stability_fast: jdouble,
    weights: JDoubleArray<'local>,
) -> jdoubleArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Option<Vec<f64>>, String> {
        let weights = read_validated_weights(&mut env, &weights)?;
        let state = scale_memory_to_interval(
            &weights,
            interval_days,
            target_retention,
            difficulty,
            shape_stability,
            shape_stability_fast,
        )?;
        Ok(Some(vec![
            state.stability,
            state.stability_fast,
            state.difficulty,
        ]))
    }));
    finish_double_array(&mut env, outcome, "fsrsScaleMemoryToInterval")
}

/// Grades a card once. Returns the 22-slot step result layout documented on
/// `fsrs::STEP_RESULT_LEN`. `lastReviewedAtMs < 0` means "never reviewed";
/// `lastRating == 0` means "no previous rating".
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsStep<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    card_id: JString<'local>,
    state: jint,
    stability: jdouble,
    stability_fast: jdouble,
    difficulty: jdouble,
    due_at_ms: jlong,
    last_reviewed_at_ms: jlong,
    last_rating: jint,
    reps: jint,
    lapses: jint,
    learning_step: jint,
    scheduled_days: jdouble,
    created_at_ms: jlong,
    rating: jint,
    now_ms: jlong,
    weights: JDoubleArray<'local>,
    desired_retention: jdouble,
    learning_steps_minutes: JDoubleArray<'local>,
    relearning_steps_minutes: JDoubleArray<'local>,
    graduating_interval_days: jdouble,
    allow_model_override: jboolean,
    enable_fuzz: jboolean,
    maximum_interval_days: jdouble,
) -> jdoubleArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Option<Vec<f64>>, String> {
        let card_id: String = env
            .get_string(&card_id)
            .map_err(|e| format!("get_string(cardId): {e}"))?
            .into();
        let weights = read_validated_weights(&mut env, &weights)?;
        let learning_steps = read_double_array(&mut env, &learning_steps_minutes)?;
        let relearning_steps = read_double_array(&mut env, &relearning_steps_minutes)?;
        let rating = Rating::from_value(rating)
            .ok_or_else(|| format!("unknown FSRS rating {rating} (expected 1..=4)"))?;
        let card = build_card_from_jni(
            card_id,
            state,
            stability,
            stability_fast,
            difficulty,
            due_at_ms,
            last_reviewed_at_ms,
            last_rating,
            reps,
            lapses,
            learning_step,
            scheduled_days,
            created_at_ms,
        )?;
        let config = build_config_from_jni(
            &weights,
            desired_retention,
            learning_steps,
            relearning_steps,
            graduating_interval_days,
            allow_model_override != 0,
            enable_fuzz != 0,
            maximum_interval_days,
        )?;
        let result = schedule_step(&card, rating, now_ms, &config)?;
        Ok(Some(encode_step_outcome(&result).to_vec()))
    }));
    finish_double_array(&mut env, outcome, "fsrsStep")
}

/// Computes all four grade outcomes in Again, Hard, Good, Easy order; returns
/// 4 * 22 doubles (four concatenated `nativeFsrsStep` layouts).
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsPreview<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    card_id: JString<'local>,
    state: jint,
    stability: jdouble,
    stability_fast: jdouble,
    difficulty: jdouble,
    due_at_ms: jlong,
    last_reviewed_at_ms: jlong,
    last_rating: jint,
    reps: jint,
    lapses: jint,
    learning_step: jint,
    scheduled_days: jdouble,
    created_at_ms: jlong,
    now_ms: jlong,
    weights: JDoubleArray<'local>,
    desired_retention: jdouble,
    learning_steps_minutes: JDoubleArray<'local>,
    relearning_steps_minutes: JDoubleArray<'local>,
    graduating_interval_days: jdouble,
    allow_model_override: jboolean,
    enable_fuzz: jboolean,
    maximum_interval_days: jdouble,
) -> jdoubleArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Option<Vec<f64>>, String> {
        let card_id: String = env
            .get_string(&card_id)
            .map_err(|e| format!("get_string(cardId): {e}"))?
            .into();
        let weights = read_validated_weights(&mut env, &weights)?;
        let learning_steps = read_double_array(&mut env, &learning_steps_minutes)?;
        let relearning_steps = read_double_array(&mut env, &relearning_steps_minutes)?;
        let card = build_card_from_jni(
            card_id,
            state,
            stability,
            stability_fast,
            difficulty,
            due_at_ms,
            last_reviewed_at_ms,
            last_rating,
            reps,
            lapses,
            learning_step,
            scheduled_days,
            created_at_ms,
        )?;
        let config = build_config_from_jni(
            &weights,
            desired_retention,
            learning_steps,
            relearning_steps,
            graduating_interval_days,
            allow_model_override != 0,
            enable_fuzz != 0,
            maximum_interval_days,
        )?;
        let results = schedule_all(&card, now_ms, &config)?;
        let mut flat = Vec::with_capacity(4 * STEP_RESULT_LEN);
        for result in &results {
            flat.extend_from_slice(&encode_step_outcome(result));
        }
        Ok(Some(flat))
    }));
    finish_double_array(&mut env, outcome, "fsrsPreview")
}

/// Fits FSRS-7 weights on flattened review sequences.
///
/// * `elapsedDays`: fractional days since the previous review for each event
///   (the first event of a sequence must be present; its elapsed value is
///   ignored, pass `0.0`).
/// * `ratings`: grades `1..=4` for each event.
/// * `sequenceLens`: number of events per card, concatenated in order; every
///   length must be > 0 and the sum must equal the array lengths.
/// * `maxEvaluations`: positive objective-evaluation budget.
///
/// Returns 34 fitted weights, or `null` when the history is insufficient for
/// optimization (too few trainable events / successes / lapses). Malformed
/// arrays throw `IllegalArgumentException`.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_FsrsNative_nativeFsrsOptimizeWeights<'local>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    elapsed_days: JDoubleArray<'local>,
    ratings: JIntArray<'local>,
    sequence_lens: JIntArray<'local>,
    max_evaluations: jint,
) -> jdoubleArray {
    let outcome = catch_unwind(AssertUnwindSafe(|| -> Result<Option<Vec<f64>>, String> {
        if max_evaluations <= 0 {
            return Err(format!(
                "maxEvaluations must be > 0; got {max_evaluations}"
            ));
        }
        let elapsed = read_double_array(&mut env, &elapsed_days)?;
        let ratings = read_int_array(&mut env, &ratings)?;
        let lens = read_int_array(&mut env, &sequence_lens)?;
        if elapsed.len() != ratings.len() {
            return Err(format!(
                "elapsedDays length {} != ratings length {}",
                elapsed.len(),
                ratings.len()
            ));
        }
        let mut sequences: Vec<Vec<ReviewEvent>> = Vec::with_capacity(lens.len());
        let mut offset = 0usize;
        for (seq_index, &len) in lens.iter().enumerate() {
            if len <= 0 {
                return Err(format!(
                    "sequenceLens[{seq_index}] must be > 0; got {len}"
                ));
            }
            let len = len as usize;
            let end = offset
                .checked_add(len)
                .ok_or_else(|| "sequenceLens sum overflows".to_string())?;
            if end > ratings.len() {
                return Err(format!(
                    "sequenceLens sum exceeds event count at sequence {seq_index}"
                ));
            }
            let mut seq = Vec::with_capacity(len);
            for i in offset..end {
                let rating = ratings[i];
                if Rating::from_value(rating).is_none() {
                    return Err(format!("ratings[{i}] must be in 1..=4; got {rating}"));
                }
                if !elapsed[i].is_finite() {
                    return Err(format!("elapsedDays[{i}] must be finite"));
                }
                if elapsed[i] < 0.0 {
                    return Err(format!(
                        "elapsedDays[{i}] must be >= 0; got {}",
                        elapsed[i]
                    ));
                }
                seq.push(ReviewEvent {
                    elapsed_days: elapsed[i],
                    rating: rating as u8,
                });
            }
            sequences.push(seq);
            offset = end;
        }
        if offset != ratings.len() {
            return Err(format!(
                "sequenceLens sum {offset} != event count {}",
                ratings.len()
            ));
        }
        let options = OptimizeOptions {
            max_evaluations: max_evaluations as usize,
            ..OptimizeOptions::default()
        };
        let result = optimize_weights(&sequences, &options)?;
        match result.status {
            OptimizeStatus::InsufficientData => Ok(None),
            OptimizeStatus::Optimized | OptimizeStatus::KeptInitialNoImprovement => {
                Ok(Some(result.weights.to_vec()))
            }
        }
    }));
    finish_double_array(&mut env, outcome, "fsrsOptimizeWeights")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn handles_are_bounded_and_evict_oldest() {
        let mut table = HandleTable::default();
        let metas = [MatcherMeta {
            id: "x".to_string(),
            pattern_len: 1,
            level_rank: 0,
            skip: false,
        }];
        let make = || {
            MatcherSet::compile(&metas, &[RawVariant {
                matcher: 0,
                literal: 2,
                source: "a".to_string(),
                pattern: "あ".to_string(),
            }])
            .unwrap()
        };
        let mut ids = Vec::new();
        for _ in 0..(MAX_HANDLES + 5) {
            ids.push(table.insert(make()));
        }
        assert_eq!(table.len(), MAX_HANDLES);
        // Oldest five evicted, newest still resolvable and releasable.
        for id in &ids[..5] {
            assert!(table.get(*id).is_none());
        }
        let newest = ids[ids.len() - 1];
        assert!(table.get(newest).is_some());
        assert!(table.remove(newest));
        assert!(table.get(newest).is_none());
        assert!(!table.remove(newest));
    }

    #[test]
    fn build_handle_rejects_mismatched_metadata() {
        let bad = build_handle(
            vec!["あ".to_string()],
            vec!["a".to_string()],
            vec![0],
            vec![2],
            vec!["x".to_string()],
            vec![],
            vec![0],
            vec![false],
        );
        assert!(bad.is_err());
        let ok = build_handle(
            vec!["あ".to_string()],
            vec!["a".to_string()],
            vec![0],
            vec![2],
            vec!["x".to_string()],
            vec![1],
            vec![0],
            vec![false],
        )
        .expect("valid handle");
        assert!(handles().lock().unwrap().remove(ok));
    }
}
