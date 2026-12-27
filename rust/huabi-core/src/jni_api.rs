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
use jni::objects::{JBooleanArray, JIntArray, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jint, jintArray, jlong, jobjectArray, JNI_FALSE, JNI_TRUE};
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
