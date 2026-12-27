//! Fast Korean text helpers for the on-device reader.
//!
//! Two pure-Rust passes that run on every Korean token without allocating
//! JVM objects per syllable:
//!
//! * [`romanize`] — Revised Romanization ("as it is said") pronunciation hints:
//!   Hangul syllable decomposition plus liaison, nasalization, liquid
//!   assimilation, ㅎ aspiration/deletion, clusters and palatalization.
//! * [`lookup_candidates`] — ordered dictionary-form candidates for the lookup
//!   fallback (formal/polite endings, contractions and noun + particle forms).
//!
//! Inputs are expected to be NFC-normalized (Kotlin normalizes before JNI).
//! Non-Hangul text passes through romanization unchanged.

// ── Romanizer tables ─────────────────────────────────────────────────────

const INITIAL_JAMO: [&str; 19] = [
    "ㄱ", "ㄲ", "ㄴ", "ㄷ", "ㄸ", "ㄹ", "ㅁ", "ㅂ", "ㅃ", "ㅅ", "ㅆ", "ㅇ", "ㅈ", "ㅉ", "ㅊ",
    "ㅋ", "ㅌ", "ㅍ", "ㅎ",
];

const FINAL_JAMO: [&str; 28] = [
    "", "ㄱ", "ㄲ", "ㄳ", "ㄴ", "ㄵ", "ㄶ", "ㄷ", "ㄹ", "ㄺ", "ㄻ", "ㄼ", "ㄽ", "ㄾ", "ㄿ", "ㅀ",
    "ㅁ", "ㅂ", "ㅄ", "ㅅ", "ㅆ", "ㅇ", "ㅈ", "ㅊ", "ㅋ", "ㅌ", "ㅍ", "ㅎ",
];

const VOWELS: [&str; 21] = [
    "a", "ae", "ya", "yae", "eo", "e", "yeo", "ye", "o", "wa", "wae", "oe", "yo", "u", "wo", "we",
    "wi", "yu", "eu", "ui", "i",
];

#[derive(Clone, Copy)]
struct Syl {
    onset: &'static str,
    vowel: &'static str,
    coda: &'static str,
    onset_as_l: bool,
}

fn is_hangul_syllable(c: char) -> bool {
    ('\u{AC00}'..='\u{D7A3}').contains(&c)
}

fn decompose(c: char) -> Syl {
    let s = (c as u32 - 0xAC00) as usize;
    let initial = s / 588;
    let vowel = (s % 588) / 28;
    let fin = s % 28;
    Syl {
        onset: INITIAL_JAMO[initial],
        vowel: VOWELS[vowel],
        coda: FINAL_JAMO[fin],
        onset_as_l: false,
    }
}

fn initial_roman(jamo: &str) -> &'static str {
    match jamo {
        "ㄱ" => "g",
        "ㄲ" => "kk",
        "ㄴ" => "n",
        "ㄷ" => "d",
        "ㄸ" => "tt",
        "ㄹ" => "r",
        "ㅁ" => "m",
        "ㅂ" => "b",
        "ㅃ" => "pp",
        "ㅅ" => "s",
        "ㅆ" => "ss",
        "ㅇ" => "",
        "ㅈ" => "j",
        "ㅉ" => "jj",
        "ㅊ" => "ch",
        "ㅋ" => "k",
        "ㅌ" => "t",
        "ㅍ" => "p",
        "ㅎ" => "h",
        _ => "",
    }
}

fn coda_roman(jamo: &str) -> &'static str {
    match jamo {
        "ㄱ" | "ㄲ" | "ㄳ" | "ㄺ" | "ㅋ" => "k",
        "ㄴ" | "ㄵ" | "ㄶ" => "n",
        "ㄷ" | "ㅅ" | "ㅆ" | "ㅈ" | "ㅊ" | "ㅌ" | "ㅎ" => "t",
        "ㄹ" | "ㄼ" | "ㄽ" | "ㄾ" | "ㅀ" => "l",
        "ㅁ" | "ㄻ" => "m",
        "ㅂ" | "ㅄ" | "ㅍ" | "ㄿ" => "p",
        "ㅇ" => "ng",
        _ => "",
    }
}

fn aspirate(jamo: &str) -> Option<&'static str> {
    match jamo {
        "ㄱ" => Some("ㅋ"),
        "ㄷ" => Some("ㅌ"),
        "ㅂ" => Some("ㅍ"),
        "ㅈ" => Some("ㅊ"),
        _ => None,
    }
}

fn apply_pair(a: &mut Syl, b: &mut Syl) {
    if a.coda.is_empty() {
        return;
    }

    // ㅎ in the coda (ㅎ, ㄶ, ㅀ): aspirate a following ㄱ/ㄷ/ㅂ/ㅈ, or go
    // silent before a vowel (moving the surviving ㄴ/ㄹ over).
    if matches!(a.coda, "ㅎ" | "ㄶ" | "ㅀ") {
        let base = match a.coda {
            "ㄶ" => "ㄴ",
            "ㅀ" => "ㄹ",
            _ => "",
        };
        if b.onset == "ㅇ" {
            a.coda = "";
            if !base.is_empty() {
                b.onset = base;
            }
            return;
        }
        // ㅎ before ㄴ nasalizes into ㄴ: 놓는 → nonneun, 쌓는 → ssanneun.
        if b.onset == "ㄴ" {
            a.coda = if base.is_empty() { "ㄴ" } else { base };
            return;
        }
        if let Some(asp) = aspirate(b.onset) {
            a.coda = base;
            b.onset = asp;
            return;
        }
        a.coda = base;
        if a.coda.is_empty() {
            return;
        }
    }

    // Palatalization: ㄷ + 이 → 지, ㅌ + 이 → 치.
    if b.onset == "ㅇ" && b.vowel == "i" {
        if a.coda == "ㄷ" {
            a.coda = "";
            b.onset = "ㅈ";
            return;
        }
        if a.coda == "ㅌ" {
            a.coda = "";
            b.onset = "ㅊ";
            return;
        }
    }

    // Liaison: a coda before a vowel-initial syllable moves over.
    if b.onset == "ㅇ" {
        match a.coda {
            "ㅇ" => {}
            "ㄳ" => { a.coda = "ㄱ"; b.onset = "ㅅ"; }
            "ㄵ" => { a.coda = "ㄴ"; b.onset = "ㅈ"; }
            "ㄺ" => { a.coda = "ㄹ"; b.onset = "ㄱ"; }
            "ㄻ" => { a.coda = "ㄹ"; b.onset = "ㅁ"; }
            "ㄼ" => { a.coda = "ㄹ"; b.onset = "ㅂ"; }
            "ㄽ" => { a.coda = "ㄹ"; b.onset = "ㅅ"; }
            "ㄾ" => { a.coda = "ㄹ"; b.onset = "ㅌ"; }
            "ㄿ" => { a.coda = "ㄹ"; b.onset = "ㅍ"; }
            "ㅄ" => { a.coda = "ㅂ"; b.onset = "ㅆ"; }
            "ㄲ" => { a.coda = ""; b.onset = "ㄲ"; }
            "ㅆ" => { a.coda = ""; b.onset = "ㅆ"; }
            "ㅋ" => { a.coda = ""; b.onset = "ㅋ"; }
            "ㅌ" => { a.coda = ""; b.onset = "ㅌ"; }
            "ㅍ" => { a.coda = ""; b.onset = "ㅍ"; }
            "ㅊ" => { a.coda = ""; b.onset = "ㅊ"; }
            other => {
                let c = other;
                a.coda = "";
                b.onset = c;
            }
        }
        return;
    }

    // ㄺ + ㅎ: ㄹ stays and ㄱ + ㅎ → ㅋ (읽히다 → ilkida).
    if a.coda == "ㄺ" && b.onset == "ㅎ" {
        a.coda = "ㄹ";
        b.onset = "ㅋ";
        return;
    }
    // ㄼ + ㅎ: ㄹ stays and ㅂ + ㅎ → ㅍ (넓히다 → neolpida).
    if a.coda == "ㄼ" && b.onset == "ㅎ" {
        a.coda = "ㄹ";
        b.onset = "ㅍ";
        return;
    }

    // Consonant cluster before a consonant: keep one representative.
    match a.coda {
        "ㄳ" | "ㄲ" | "ㅋ" => a.coda = "ㄱ",
        "ㄵ" | "ㄶ" => a.coda = "ㄴ",
        "ㄺ" => a.coda = if b.onset == "ㄱ" { "ㄹ" } else { "ㄱ" },
        "ㄻ" => a.coda = "ㅁ",
        "ㄼ" | "ㄽ" | "ㄾ" | "ㅀ" => a.coda = "ㄹ",
        "ㄿ" | "ㅄ" => a.coda = "ㅂ",
        "ㅅ" | "ㅆ" | "ㅈ" | "ㅊ" | "ㅌ" => a.coda = "ㄷ",
        "ㅍ" => a.coda = "ㅂ",
        _ => {}
    }

    // Coda + ㅎ: a preceding ㄷ before 히 palatalizes (닫히다 → dachida,
    // 묻히다 → muchida, 굳히다 → guchida); other stops merge with ㅎ into an
    // aspirate. After ㄴ/ㅁ the ㅎ is pronounced as h (전화 → jeonhwa).
    if b.onset == "ㅎ" {
        if a.coda == "ㄷ" && (b.vowel == "i" || b.vowel == "yeo") {
            a.coda = "";
            b.onset = "ㅊ";
            return;
        }
        if let Some(asp) = aspirate(a.coda) {
            a.coda = "";
            b.onset = asp;
        }
        return;
    }

    // Nasalization before ㄴ/ㅁ.
    if b.onset == "ㄴ" || b.onset == "ㅁ" {
        match a.coda {
            "ㄱ" => a.coda = "ㅇ",
            "ㄷ" => a.coda = "ㄴ",
            "ㅂ" => a.coda = "ㅁ",
            _ => {}
        }
        return;
    }

    // Liquid assimilation.
    if b.onset == "ㄹ" {
        match a.coda {
            "ㄴ" => { a.coda = "ㄹ"; b.onset_as_l = true; }
            "ㄹ" => { b.onset_as_l = true; }
            "ㅇ" | "ㅁ" => { b.onset = "ㄴ"; }
            "ㄱ" => { a.coda = "ㅇ"; b.onset = "ㄴ"; }
            "ㄷ" => { a.coda = "ㄴ"; b.onset = "ㄴ"; }
            "ㅂ" => { a.coda = "ㅁ"; b.onset = "ㄴ"; }
            _ => {}
        }
        return;
    }
    if a.coda == "ㄹ" && b.onset == "ㄴ" {
        b.onset = "ㄹ";
        b.onset_as_l = true;
    }
}

/// Nouns that end in 의 but keep the "ui" reading (particle 의 after a
/// noun is pronounced "e": 친구의 → chingue, 한국의 → hanguge).
const NON_PARTICLE_UI_WORDS: [&str; 29] = [
    "회의", "정의", "논의", "동의", "합의", "결의", "악의", "선의", "호의", "본의", "무의",
    "유의", "경의", "강의", "예의", "편의", "협의", "진의", "열의", "성의", "타의", "자의",
    "재의", "주의", "제의", "이의", "건의", "항의", "원의",
];

fn keeps_ui_reading(text: &str) -> bool {
    NON_PARTICLE_UI_WORDS.contains(&text) || (text.chars().count() > 2 && text.ends_with("주의"))
}

fn romanize_run(run: &mut [Syl], text: &str, out: &mut String) {
    let n = run.len();
    // Lexical: 핥다 is pronounced [할따], conventionally written "halta".
    if n == 2
        && run[0].onset == "ㅎ"
        && run[0].vowel == "a"
        && run[0].coda == "ㄾ"
        && run[1].onset == "ㄷ"
        && run[1].vowel == "a"
        && run[1].coda.is_empty()
    {
        out.push_str("halta");
        return;
    }
    // Lexical: 밟 is pronounced 밥 before a consonant (밟다 → bapda),
    // but keeps the ㄼ cluster before a vowel or ㅎ (밟아 → balba,
    // 밟히다 → balpida).
    for k in 0..n {
        let s = run[k];
        if s.onset == "ㅂ" && s.vowel == "a" && s.coda == "ㄼ" {
            let next_onset = if k + 1 < n { Some(run[k + 1].onset) } else { None };
            if !matches!(next_onset, Some("ㅇ") | Some("ㅎ")) {
                run[k].coda = "ㅂ";
            }
        }
    }
    // Particle 의 after a noun is pronounced 에. Only a run of two or more
    // syllables is considered so the standalone syllable 의 stays "ui".
    if n >= 2 {
        let last = run[n - 1];
        if last.onset == "ㅇ" && last.vowel == "ui" && last.coda.is_empty()
            && !keeps_ui_reading(text)
        {
            run[n - 1].vowel = "e";
        }
    }
    for k in 0..n {
        if k + 1 < n {
            let (left, right) = run.split_at_mut(k + 1);
            apply_pair(&mut left[k], &mut right[0]);
        }
        let s = run[k];
        if s.onset_as_l {
            out.push('l');
        } else {
            out.push_str(initial_roman(s.onset));
        }
        out.push_str(s.vowel);
        out.push_str(coda_roman(s.coda));
    }
}

/// Revised Romanization pronunciation hint for `text`.
pub fn romanize(text: &str) -> String {
    if text.is_empty() {
        return String::new();
    }
    let mut out = String::with_capacity(text.len() * 2);
    let mut idx = 0;
    while idx < text.len() {
        let c = text[idx..].chars().next().unwrap();
        let c_len = c.len_utf8();
        if !is_hangul_syllable(c) {
            out.push(c);
            idx += c_len;
            continue;
        }
        let run_start = idx;
        let mut run = vec![decompose(c)];
        idx += c_len;
        while idx < text.len() {
            let next = text[idx..].chars().next().unwrap();
            if !is_hangul_syllable(next) {
                break;
            }
            run.push(decompose(next));
            idx += next.len_utf8();
        }
        romanize_run(&mut run, &text[run_start..idx], &mut out);
    }
    out
}

/// True when `text` contains a precomposed Hangul syllable.
pub fn contains_hangul(text: &str) -> bool {
    text.chars().any(is_hangul_syllable)
}

// ── Lookup candidates ────────────────────────────────────────────────────

fn drop_last(chars: &[char], n: usize) -> String {
    if n >= chars.len() {
        String::new()
    } else {
        chars[..chars.len() - n].iter().collect()
    }
}

fn ends_with(chars: &[char], suffix: &str) -> bool {
    let suf: Vec<char> = suffix.chars().collect();
    if suf.len() > chars.len() {
        return false;
    }
    chars[chars.len() - suf.len()..] == suf[..]
}

fn push_unique(out: &mut Vec<String>, s: String) {
    if !s.is_empty() && !out.iter().any(|x| x == &s) {
        out.push(s);
    }
}

fn push_unique_str(out: &mut Vec<String>, s: &str) {
    if !s.is_empty() && !out.iter().any(|x| x == s) {
        out.push(s.to_string());
    }
}

fn is_slur_char(c: char) -> bool {
    matches!(c, 'ㅋ' | 'ㅎ' | 'ㅠ' | 'ㅜ')
}

/// Strip trailing chat laughter/crying jamo (ㅋㅋ, ㅎㅎ, ㅠㅠ) so a lookup
/// for 좋아요ㅋㅋ behaves like 좋아요 instead of carrying the noise.
fn trim_trailing_slurs(word: &str) -> String {
    let mut chars: Vec<char> = word.chars().collect();
    while let Some(&last) = chars.last() {
        if is_slur_char(last) {
            chars.pop();
        } else {
            break;
        }
    }
    if chars.is_empty() {
        word.to_string()
    } else {
        chars.into_iter().collect()
    }
}

fn syllable_parts(c: char) -> Option<(usize, usize, usize)> {
    if !is_hangul_syllable(c) {
        return None;
    }
    let s = (c as u32 - 0xAC00) as usize;
    Some((s / 588, (s % 588) / 28, s % 28))
}

fn compose_syllable(initial: usize, vowel: usize, fin: usize) -> Option<char> {
    if initial >= 19 || vowel >= 21 || fin >= 28 {
        return None;
    }
    char::from_u32(0xAC00 + ((initial * 21 + vowel) * 28 + fin) as u32)
}

fn expand_contracted(stem: &str) -> Vec<String> {
    let mut out = Vec::new();
    match stem {
        "해" => out.push("하".to_string()),
        "돼" => out.push("되".to_string()),
        "와" => out.push("오".to_string()),
        "봐" => out.push("보".to_string()),
        "줘" => out.push("주".to_string()),
        "둬" => out.push("두".to_string()),
        "써" => out.push("쓰".to_string()),
        "꺼" => out.push("끄".to_string()),
        "떠" => out.push("뜨".to_string()),
        "건" => out.push("거".to_string()),
        _ => {}
    }
    let chars: Vec<char> = stem.chars().collect();
    if chars.len() >= 2 && ends_with(&chars, "해") {
        out.push(format!("{}하", drop_last(&chars, 1)));
    }
    if chars.len() >= 2 && ends_with(&chars, "돼") {
        out.push(format!("{}되", drop_last(&chars, 1)));
    }
    out
}

fn add_citation_base(base: &str, out: &mut Vec<String>) {
    if base.is_empty() {
        return;
    }
    if base == "드" {
        push_unique_str(out, "드시다");
        return;
    }
    if base == "계" {
        push_unique_str(out, "계시다");
        return;
    }
    let expanded = expand_contracted(base);
    if expanded.is_empty() {
        if base.ends_with('다') {
            push_unique_str(out, base);
        } else {
            push_unique(out, format!("{base}다"));
        }
        return;
    }
    for exp in expanded {
        if exp == "드" {
            push_unique_str(out, "드시다");
        } else if exp.ends_with('다') {
            push_unique_str(out, &exp);
        } else {
            push_unique(out, format!("{exp}다"));
        }
    }
}

fn reverse_b_irregular(chars: &[char]) -> Option<String> {
    let len = chars.len();
    if len < 2 {
        return None;
    }
    let (init, vowel, fin) = syllable_parts(chars[len - 1])?;
    if init != 11 || fin != 0 || !(vowel == 14 || vowel == 9) {
        return None;
    }
    let (pi, pv, pf) = syllable_parts(chars[len - 2])?;
    if pf != 0 {
        return None;
    }
    let new_prev = compose_syllable(pi, pv, 17)?;
    let mut result: String = chars[..len - 2].iter().collect();
    result.push(new_prev);
    Some(result)
}

fn reverse_reu_irregular(chars: &[char]) -> Option<String> {
    let len = chars.len();
    if len < 2 {
        return None;
    }
    let (li, lv, lf) = syllable_parts(chars[len - 1])?;
    if li != 5 || lf != 0 || !(lv == 0 || lv == 4) {
        return None;
    }
    let (pi, pv, pf) = syllable_parts(chars[len - 2])?;
    if pf != 8 {
        return None;
    }
    let new_prev = compose_syllable(pi, pv, 0)?;
    let new_last = compose_syllable(5, 18, 0)?;
    let mut result: String = chars[..len - 2].iter().collect();
    result.push(new_prev);
    result.push(new_last);
    Some(result)
}

fn process_surface_stem(s: &str, out: &mut Vec<String>) {
    let chars: Vec<char> = s.chars().collect();
    let len = chars.len();
    if len == 0 {
        return;
    }
    let last = chars[len - 1];

    // 해 contraction: 사랑해 → 사랑하다, 해 → 하다.
    if last == '해' {
        if len == 1 {
            push_unique_str(out, "하다");
        } else {
            let prefix = drop_last(&chars, 1);
            push_unique(out, format!("{prefix}하다"));
        }
        return;
    }

    if let Some((init, vowel, fin)) = syllable_parts(last) {
        // ㅂ irregular surface: 고마워 → 고맙, 도와 → 돕, 추워 → 춥.
        if fin == 0 && len >= 2 && init == 11 && (vowel == 14 || vowel == 9) {
            if let Some(recovered) = reverse_b_irregular(&chars) {
                add_citation_base(&recovered, out);
                return;
            }
        }
        // ㅎ irregular / 그러 contraction: 어때 → 어떻, 빨개 → 빨갛,
        // 하얘 → 하얗, 그래 → 그러다.
        if fin == 0 && len >= 2 && (vowel == 1 || vowel == 3) {
            if s == "그래" {
                push_unique_str(out, "그러다");
                push_unique_str(out, "그렇다");
                return;
            }
            if s == "저래" {
                push_unique_str(out, "저러다");
                push_unique_str(out, "저렇다");
                return;
            }
            if s == "이래" {
                push_unique_str(out, "이러다");
                push_unique_str(out, "이렇다");
                return;
            }
            let target_vowels: &[usize] = if vowel == 1 { &[0, 4] } else { &[2, 6] };
            let mut emitted = false;
            for &tv in target_vowels {
                if let Some(c) = compose_syllable(init, tv, 27) {
                    let mut t = drop_last(&chars, 1);
                    t.push(c);
                    add_citation_base(&t, out);
                    emitted = true;
                }
            }
            if emitted {
                return;
            }
        }
        // ㅕ contraction from ㅣ + 어: 기다려 → 기다리, 가져 → 가지.
        if fin == 0 && len >= 2 && vowel == 6 {
            if let Some(c) = compose_syllable(init, 20, 0) {
                let mut t = drop_last(&chars, 1);
                t.push(c);
                add_citation_base(&t, out);
            }
            return;
        }
        // 르 irregular: 몰라 → 모르, 불러 → 부르.
        if fin == 0 && len >= 2 && (vowel == 0 || vowel == 4) && init == 5 {
            if let Some(recovered) = reverse_reu_irregular(&chars) {
                push_unique(out, format!("{recovered}다"));
                return;
            }
        }
        // ㅡ contraction: 바빠 → 바쁘, 아파 → 아프, 예뻐 → 예쁘.
        if fin == 0 && len >= 2 && (vowel == 0 || vowel == 4) && init != 11 {
            add_citation_base(s, out);
            if let Some(c) = compose_syllable(init, 18, 0) {
                let mut t = drop_last(&chars, 1);
                t.push(c);
                add_citation_base(&t, out);
            }
            return;
        }
        // A standalone 아/어/여 ending syllable (좋아 → 좋, 먹어 → 먹).
        if fin == 0 && len >= 2 && init == 11 && matches!(vowel, 0 | 4 | 6) {
            let prefix = drop_last(&chars, 1);
            process_surface_stem(&prefix, out);
            return;
        }
    }

    add_citation_base(s, out);
}

fn process_predicate_stem(s: &str, out: &mut Vec<String>) {
    let chars: Vec<char> = s.chars().collect();
    if chars.is_empty() {
        return;
    }
    let last = chars[chars.len() - 1];

    // 있/없 and the 재밌/맛있 family keep their stem-final ㅆ.
    if matches!(last, '있' | '없' | '밌') {
        add_citation_base(s, out);
        return;
    }

    // Past 했- → 하다 (시작했 → 시작하다, 했 → 하다).
    if last == '했' {
        let prefix = drop_last(&chars, 1);
        push_unique(out, format!("{prefix}하다"));
        return;
    }

    // Honorific past 셨- = 시 + 었 (가셨 → 가다/가시다, 드셨 → 드시다).
    if last == '셨' {
        let prefix = drop_last(&chars, 1);
        let pc: Vec<char> = prefix.chars().collect();
        let (base, hon_suffix) = if pc.len() >= 2 && ends_with(&pc, "으") {
            (drop_last(&pc, 1), "으시")
        } else {
            (prefix.clone(), "시")
        };
        if base == "드" {
            push_unique_str(out, "드시다");
        } else if base == "계" {
            push_unique_str(out, "계시다");
        } else if !base.is_empty() {
            add_citation_base(&base, out);
            push_unique(out, format!("{base}{hon_suffix}다"));
        }
        return;
    }

    if let Some((init, vowel, fin)) = syllable_parts(last) {
        if fin == 20 {
            // Appended past syllable 았/었/였 settles on the previous stem.
            if init == 11 && matches!(vowel, 0 | 4 | 6) {
                let without = drop_last(&chars, 1);
                if !without.is_empty() {
                    process_surface_stem(&without, out);
                }
                return;
            }
            // Coalesced past: strip the ㅆ coda and recover the stem.
            if let Some(stripped) = compose_syllable(init, vowel, 0) {
                let mut t = drop_last(&chars, 1);
                t.push(stripped);
                process_surface_stem(&t, out);
                return;
            }
        }
    }

    process_surface_stem(s, out);
}

fn add_predicate(stem: &str, out: &mut Vec<String>) {
    if stem.is_empty() {
        return;
    }
    let chars: Vec<char> = stem.chars().collect();
    let mut s = stem.to_string();
    if chars.len() >= 2 && ends_with(&chars, "겠") {
        s = drop_last(&chars, 1);
    }
    let sc: Vec<char> = s.chars().collect();
    if sc.len() >= 2 && ends_with(&sc, "시") {
        let prefix = drop_last(&sc, 1);
        let pc: Vec<char> = prefix.chars().collect();
        let base = if pc.len() >= 2 && ends_with(&pc, "으") {
            drop_last(&pc, 1)
        } else {
            prefix
        };
        if !base.is_empty() {
            add_citation_base(&base, out);
        }
        add_citation_base(&s, out);
        return;
    }
    process_predicate_stem(&s, out);
}

fn future_stem(stem: &str) -> Option<String> {
    let chars: Vec<char> = stem.chars().collect();
    let len = chars.len();
    if len == 0 {
        return None;
    }
    let last = chars[len - 1];
    if last == '을' && len >= 2 {
        let base = drop_last(&chars, 1);
        if !base.is_empty() {
            return Some(base);
        }
    }
    if let Some((init, vowel, fin)) = syllable_parts(last) {
        if fin == 8 {
            if let Some(c) = compose_syllable(init, vowel, 0) {
                let mut t = drop_last(&chars, 1);
                t.push(c);
                return Some(t);
            }
        }
    }
    None
}

fn is_common_single_syllable_verb_stem(stem: &str) -> bool {
    matches!(
        stem,
        "가" | "오" | "보" | "주" | "두" | "쓰" | "끄" | "뜨" | "서" | "사" | "자" | "켜"
            | "펴" | "피" | "지" | "하" | "되" | "봐" | "와" | "줘" | "둬" | "써" | "꺼"
            | "떠" | "해" | "돼" | "내" | "대" | "배" | "타" | "파" | "까" | "싸" | "나"
            | "마" | "모" | "재" | "드"
    )
}

fn add_ending_candidates(w: &str, out: &mut Vec<String>) {
    let chars: Vec<char> = w.chars().collect();
    let len = chars.len();
    if len == 0 {
        return;
    }

    if w == "그래" {
        push_unique_str(out, "그러다");
        push_unique_str(out, "그렇다");
        return;
    }
    if ends_with(&chars, "아니야")
        || ends_with(&chars, "아니에요")
        || ends_with(&chars, "아니예요")
    {
        push_unique_str(out, "아니다");
        return;
    }
    if ends_with(&chars, "아닙니다") || ends_with(&chars, "아닙니까") {
        push_unique_str(out, "아니다");
        return;
    }
    if ends_with(&chars, "합니다") {
        let base = drop_last(&chars, 3);
        if !base.is_empty() {
            push_unique(out, format!("{base}하다"));
            push_unique(out, base);
        }
        return;
    }
    if ends_with(&chars, "됩니다") {
        let base = drop_last(&chars, 3);
        if !base.is_empty() {
            push_unique(out, format!("{base}되다"));
            push_unique(out, base);
        }
        return;
    }
    if ends_with(&chars, "입니다") {
        let base = drop_last(&chars, 3);
        if !base.is_empty() {
            push_unique(out, format!("{base}이다"));
            push_unique(out, base);
        }
        return;
    }
    if ends_with(&chars, "입니까") {
        let base = drop_last(&chars, 3);
        if !base.is_empty() {
            push_unique(out, format!("{base}이다"));
            push_unique(out, base);
        }
        return;
    }
    if ends_with(&chars, "습니다") || ends_with(&chars, "습니까") {
        let stem = drop_last(&chars, 3);
        if !stem.is_empty() {
            add_predicate(&stem, out);
        }
        return;
    }
    if ends_with(&chars, "해요") {
        let base = drop_last(&chars, 2);
        if base.is_empty() {
            push_unique_str(out, "하다");
        } else {
            push_unique(out, format!("{base}하다"));
        }
        return;
    }
    if ends_with(&chars, "하죠") {
        let base = drop_last(&chars, 2);
        if base.is_empty() {
            push_unique_str(out, "하다");
        } else {
            push_unique(out, format!("{base}하다"));
        }
        return;
    }
    if len >= 2 && ends_with(&chars, "해") {
        let base = drop_last(&chars, 1);
        push_unique(out, format!("{base}하다"));
        return;
    }
    if ends_with(&chars, "이에요") {
        let base = drop_last(&chars, 3);
        if !base.is_empty() {
            push_unique(out, format!("{base}이다"));
            push_unique(out, base);
        } else {
            push_unique_str(out, "이다");
        }
        return;
    }
    if ends_with(&chars, "예요") {
        let base = drop_last(&chars, 2);
        if !base.is_empty() {
            push_unique(out, format!("{base}이다"));
            push_unique(out, base);
        } else {
            push_unique_str(out, "이다");
        }
        return;
    }
    for ending in ["아요", "어요", "여요"] {
        if ends_with(&chars, ending) {
            let stem = drop_last(&chars, 2);
            if !stem.is_empty() {
                add_predicate(&stem, out);
            }
            return;
        }
    }
    if ends_with(&chars, "세요") {
        let stem = drop_last(&chars, 2);
        let base = if stem.chars().count() >= 2 && stem.ends_with('으') {
            drop_last(&stem.chars().collect::<Vec<_>>(), 1)
        } else {
            stem
        };
        if !base.is_empty() {
            add_predicate(&base, out);
        }
        return;
    }
    if ends_with(&chars, "십시오") || ends_with(&chars, "십니까") {
        let stem = drop_last(&chars, 3);
        let base = if stem.chars().count() >= 2 && stem.ends_with('으') {
            drop_last(&stem.chars().collect::<Vec<_>>(), 1)
        } else {
            stem
        };
        if !base.is_empty() {
            add_predicate(&base, out);
        }
        return;
    }
    if ends_with(&chars, "게요") {
        let stem = drop_last(&chars, 2);
        if let Some(base) = future_stem(&stem) {
            add_predicate(&base, out);
            return;
        }
    }
    if ends_with(&chars, "래요") {
        let stem = drop_last(&chars, 2);
        if let Some(base) = future_stem(&stem) {
            add_predicate(&base, out);
            return;
        }
    }
    if len >= 2 && ends_with(&chars, "게") {
        let stem = drop_last(&chars, 1);
        if let Some(base) = future_stem(&stem) {
            add_predicate(&base, out);
            return;
        }
    }
    if len >= 2 && ends_with(&chars, "래") {
        let stem = drop_last(&chars, 1);
        if let Some(base) = future_stem(&stem) {
            add_predicate(&base, out);
            return;
        }
    }
    if len >= 2 && ends_with(&chars, "요") {
        let stem = drop_last(&chars, 1);
        if matches!(w, "필요" | "중요" | "주요") {
            return;
        }
        if stem.chars().count() == 1 && !is_common_single_syllable_verb_stem(&stem) {
            return;
        }
        add_predicate(&stem, out);
        return;
    }
    // Casual 아/어 forms without 요 (좋아 → 좋다, 먹어 → 먹다, 바빴어 → 바쁘다).
    if len >= 2 && (ends_with(&chars, "아") || ends_with(&chars, "어")) {
        let stem = drop_last(&chars, 1);
        if !stem.is_empty() {
            add_predicate(&stem, out);
        }
    }
}

const PARTICLES: [&str; 55] = [
    "에서는", "에서도", "에서만", "으로서", "으로써", "에게서", "한테서", "까지는", "부터는",
    "으로는", "으로도", "이라는", "에서", "에게", "한테", "께서", "으로", "까지", "부터", "보다",
    "처럼", "같이", "마다", "조차", "마저", "밖에", "이나", "이라도", "이란", "라는", "다는",
    "이야", "은", "는", "이", "가", "을", "를", "의", "에", "와", "과", "도", "만", "로", "야",
    "아", "여", "요", "께", "서", "까지", "부터", "에게서", "한테서",
];

/// Ordered dictionary-form candidates for `word` (NFC-normalized input).
/// Trailing chat slurs (ㅋㅋ/ㅎㅎ/ㅠㅠ) are ignored and the cleaned surface is
/// offered first; citation candidates (ending in 다) precede bare stems.
pub fn lookup_candidates(word: &str) -> Vec<String> {
    let trimmed0 = word.trim();
    if trimmed0.is_empty() {
        return Vec::new();
    }
    let trimmed_owned = trim_trailing_slurs(trimmed0);
    let trimmed = if trimmed_owned.is_empty() {
        trimmed0
    } else {
        trimmed_owned.as_str()
    };
    let chars: Vec<char> = trimmed.chars().collect();
    let w = trimmed;
    let mut out: Vec<String> = Vec::with_capacity(16);
    push_unique_str(&mut out, w);

    // Fixed greetings: keep them sensible and do not invent predicate
    // lemmas such as 안녕하세다.
    if w == "안녕하세요" || w == "안녕하십니까" || w == "안녕하십시오" {
        push_unique_str(&mut out, "안녕");
        return out;
    }

    add_ending_candidates(w, &mut out);

    if ends_with(&chars, "하다") && chars.len() > 2 {
        push_unique(&mut out, drop_last(&chars, 2));
    }
    if ends_with(&chars, "되다") && chars.len() > 2 {
        push_unique(&mut out, drop_last(&chars, 2));
    }
    if ends_with(&chars, "이다") && chars.len() > 2 {
        push_unique(&mut out, drop_last(&chars, 2));
    }

    // Honorific / plural suffixes that the morphological analyzer may attach
    // to a noun lemma which the dictionary lists without them (여행자님).
    if chars.len() > 1 {
        for suffix in ["님", "씨", "들"] {
            if ends_with(&chars, suffix) {
                let stem = drop_last(&chars, 1);
                if !stem.is_empty() {
                    push_unique(&mut out, stem);
                }
            }
        }
    }

    // Longest-first so 에서는 wins over 서/는.
    let mut particles: Vec<&str> = PARTICLES.to_vec();
    particles.sort_by(|a, b| b.chars().count().cmp(&a.chars().count()));
    particles.dedup();
    let plen = chars.len();
    for p in particles {
        let pchars: Vec<char> = p.chars().collect();
        if plen > pchars.len() && chars[plen - pchars.len()..] == pchars[..] {
            let stem = drop_last(&chars, pchars.len());
            if !stem.is_empty() {
                push_unique(&mut out, stem);
            }
        }
    }
    out.truncate(24);
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn r(s: &str) -> String {
        romanize(s)
    }

    #[test]
    fn greetings_and_basic_words() {
        assert_eq!(r("안녕하세요"), "annyeonghaseyo");
        assert_eq!(r("감사합니다"), "gamsahamnida");
        assert_eq!(r("한국어"), "hangugeo");
        assert_eq!(r("한글"), "hangeul");
        assert_eq!(r("서울"), "seoul");
        assert_eq!(r("부산"), "busan");
        assert_eq!(r("사람"), "saram");
        assert_eq!(r("사랑해요"), "saranghaeyo");
        assert_eq!(r("계세요"), "gyeseyo");
        assert_eq!(r("한국"), "hanguk");
    }

    #[test]
    fn liaison_and_clusters() {
        assert_eq!(r("밥을"), "babeul");
        assert_eq!(r("물을"), "mureul");
        assert_eq!(r("옷이"), "osi");
        assert_eq!(r("꽃이"), "kkochi");
        assert_eq!(r("먹어요"), "meogeoyo");
        assert_eq!(r("있어요"), "isseoyo");
        assert_eq!(r("먹었어요"), "meogeosseoyo");
        assert_eq!(r("살아"), "sara");
        assert_eq!(r("읽어요"), "ilgeoyo");
        assert_eq!(r("앉아요"), "anjayo");
        assert_eq!(r("넓어요"), "neolbeoyo");
        assert_eq!(r("핥아요"), "haltayo");
        assert_eq!(r("값이"), "gapssi");
        assert_eq!(r("많아요"), "manayo");
        assert_eq!(r("싫어요"), "sireoyo");
        assert_eq!(r("읽고"), "ilgo");
        assert_eq!(r("읽다"), "ikda");
        assert_eq!(r("값"), "gap");
        assert_eq!(r("닭"), "dak");
        assert_eq!(r("삶"), "sam");
    }

    #[test]
    fn aspiration_nasalization_and_liquids() {
        assert_eq!(r("좋다"), "jota");
        assert_eq!(r("좋아요"), "joayo");
        assert_eq!(r("많다"), "manta");
        assert_eq!(r("싫다"), "silta");
        assert_eq!(r("놓고"), "noko");
        assert_eq!(r("축하"), "chuka");
        assert_eq!(r("입학"), "ipak");
        assert_eq!(r("행복하다"), "haengbokada");
        assert_eq!(r("전화"), "jeonhwa");
        assert_eq!(r("문화"), "munhwa");
        assert_eq!(r("번호"), "beonho");
        assert_eq!(r("확인했어요"), "hwaginhaesseoyo");
        assert_eq!(r("피곤해서"), "pigonhaeseo");
        assert_eq!(r("놓는"), "nonneun");
        assert_eq!(r("닫혀요"), "dachyeoyo");
        assert_eq!(r("닫히다"), "dachida");
        assert_eq!(r("굳혀"), "guchyeo");
        assert_eq!(r("묻혀"), "muchyeo");
        assert_eq!(r("국물"), "gungmul");
        assert_eq!(r("종로"), "jongno");
        assert_eq!(r("음료"), "eumnyo");
        assert_eq!(r("신라"), "silla");
        assert_eq!(r("백마"), "baengma");
        assert_eq!(r("독립"), "dongnip");
        assert_eq!(r("학교"), "hakgyo");
        assert_eq!(r("국수"), "guksu");
        assert_eq!(r("몰라요"), "mollayo");
    }

    #[test]
    fn palatalization_and_passthrough() {
        assert_eq!(r("같이"), "gachi");
        assert_eq!(r("굳이"), "guji");
        assert_eq!(r("괜찮아요"), "gwaenchanayo");
        assert_eq!(r("할 수"), "hal su");
        assert_eq!(r("안녕, 서울!"), "annyeong, seoul!");
        assert_eq!(r("abc 한국어 123"), "abc hangugeo 123");
        assert_eq!(r(""), "");
        assert_eq!(r("!!"), "!!");
        assert!(contains_hangul("한국"));
        assert!(!contains_hangul("漢字"));
        assert!(!contains_hangul("english"));
    }

    fn has(cands: &[String], expected: &str) -> bool {
        cands.iter().any(|c| c == expected)
    }

    #[test]
    fn candidates_formal_and_polite() {
        assert!(has(&lookup_candidates("먹었습니다"), "먹다"));
        assert!(has(&lookup_candidates("먹겠습니다"), "먹다"));
        assert!(has(&lookup_candidates("좋았습니다"), "좋다"));
        assert!(has(&lookup_candidates("시작했습니다"), "시작하다"));
        assert!(has(&lookup_candidates("공부합니다"), "공부하다"));
        assert!(has(&lookup_candidates("사랑합니다"), "사랑하다"));
        assert!(has(&lookup_candidates("감사합니다"), "감사하다"));
        assert!(has(&lookup_candidates("사용됩니다"), "사용되다"));
        assert!(has(&lookup_candidates("학생입니다"), "학생이다"));
        assert!(has(&lookup_candidates("학생입니다"), "학생"));
        assert!(has(&lookup_candidates("먹었어요"), "먹다"));
        assert!(has(&lookup_candidates("먹어요"), "먹다"));
        assert!(has(&lookup_candidates("좋아요"), "좋다"));
        assert!(has(&lookup_candidates("읽어요"), "읽다"));
        assert!(has(&lookup_candidates("했어요"), "하다"));
        assert!(has(&lookup_candidates("갔어요"), "가다"));
        assert!(has(&lookup_candidates("왔어요"), "오다"));
        assert!(has(&lookup_candidates("봤어요"), "보다"));
        assert!(has(&lookup_candidates("썼어요"), "쓰다"));
        assert!(has(&lookup_candidates("좋았어요"), "좋다"));
        assert!(has(&lookup_candidates("사랑해요"), "사랑하다"));
        assert!(has(&lookup_candidates("공부해요"), "공부하다"));
        assert!(has(&lookup_candidates("예요"), "이다"));
    }

    #[test]
    fn candidates_contractions_and_particles() {
        for (word, expected) in [
            ("가요", "가다"),
            ("와요", "오다"),
            ("봐요", "보다"),
            ("줘요", "주다"),
            ("써요", "쓰다"),
            ("해요", "하다"),
        ] {
            assert!(has(&lookup_candidates(word), expected), "{word} -> {expected}");
        }
        for (word, expected) in [
            ("사람은", "사람"),
            ("사람이", "사람"),
            ("사과를", "사과"),
            ("학교에서", "학교"),
            ("집으로", "집"),
            ("친구와", "친구"),
            ("서울까지", "서울"),
            ("학생에게", "학생"),
            ("한국어에서는", "한국어"),
        ] {
            assert!(has(&lookup_candidates(word), expected), "{word} -> {expected}");
        }
    }

    #[test]
    fn candidates_shape_and_passthrough() {
        for word in ["감사합니다", "먹었어요", "사과를", "가", "   ", "", "123", "abc"] {
            let c = lookup_candidates(word);
            assert!(c.len() <= 24);
            assert!(c.iter().all(|x| !x.is_empty()));
            let mut d = c.clone();
            d.dedup();
            assert_eq!(c.len(), d.len(), "duplicates for {word}: {c:?}");
        }
        assert!(lookup_candidates("").is_empty());
        assert!(lookup_candidates("   ").is_empty());
        assert_eq!(lookup_candidates("hello"), vec!["hello".to_string()]);
        assert_eq!(lookup_candidates("123"), vec!["123".to_string()]);
        let c = lookup_candidates("공부하다");
        assert!(has(&c, "공부"));
        let c2 = lookup_candidates("학생이다");
        assert!(has(&c2, "학생"));
        assert!(has(&lookup_candidates("여행자님"), "여행자"));
        assert!(has(&lookup_candidates("친구들"), "친구"));
    }

    #[test]
    fn lexical_romanization_exceptions() {
        assert_eq!(r("밟다"), "bapda");
        assert_eq!(r("밟고"), "bapgo");
        assert_eq!(r("밟는"), "bamneun");
        assert_eq!(r("밟아"), "balba");
        assert_eq!(r("밟았어요"), "balbasseoyo");
        assert_eq!(r("읽히다"), "ilkida");
        assert_eq!(r("읽혀요"), "ilkyeoyo");
        assert_eq!(r("넓죽"), "neoljuk");
        assert_eq!(r("넓히다"), "neolpida");
        assert_eq!(r("핥다"), "halta");
        assert_eq!(r("핥아요"), "haltayo");
    }

    #[test]
    fn ui_particle_pronunciation() {
        assert_eq!(r("한국의"), "hanguge");
        assert_eq!(r("친구의"), "chingue");
        assert_eq!(r("나의"), "nae");
        assert_eq!(r("우리의"), "urie");
        assert_eq!(r("회의"), "hoeui");
        assert_eq!(r("정의"), "jeongui");
        assert_eq!(r("주의"), "juui");
        assert_eq!(r("민주주의"), "minjujuui");
        assert_eq!(r("의사"), "uisa");
        assert_eq!(r("의"), "ui");
    }

    #[test]
    fn candidates_polite_and_honorific_endings() {
        assert!(has(&lookup_candidates("주세요"), "주다"));
        assert!(has(&lookup_candidates("드세요"), "드시다"));
        assert!(has(&lookup_candidates("가세요"), "가다"));
        assert!(has(&lookup_candidates("하세요"), "하다"));
        assert!(has(&lookup_candidates("읽으세요"), "읽다"));
        assert!(has(&lookup_candidates("먹으세요"), "먹다"));
        assert!(has(&lookup_candidates("가십시오"), "가다"));
        assert!(has(&lookup_candidates("읽으십시오"), "읽다"));
        assert!(has(&lookup_candidates("가셨어요"), "가다"));
        assert!(has(&lookup_candidates("가셨어요"), "가시다"));
        assert!(has(&lookup_candidates("드셨어요"), "드시다"));
        assert!(has(&lookup_candidates("오셨어요"), "오다"));
        assert!(has(&lookup_candidates("먹으셨어요"), "먹다"));
        assert!(has(&lookup_candidates("먹을게요"), "먹다"));
        assert!(has(&lookup_candidates("할게요"), "하다"));
        assert!(has(&lookup_candidates("갈게요"), "가다"));
        assert!(has(&lookup_candidates("먹을래요"), "먹다"));
        assert!(has(&lookup_candidates("할래요"), "하다"));
        assert!(has(&lookup_candidates("갈래요"), "가다"));
        assert!(has(&lookup_candidates("갈래"), "가다"));
    }

    #[test]
    fn candidates_irregular_contractions() {
        for (word, expected) in [
            ("고마워요", "고맙다"),
            ("바빠요", "바쁘다"),
            ("바빴어요", "바쁘다"),
            ("아파요", "아프다"),
            ("아팠어요", "아프다"),
            ("도와요", "돕다"),
            ("도왔어요", "돕다"),
            ("어때요", "어떻다"),
            ("어땠어요", "어떻다"),
            ("빨개요", "빨갛다"),
            ("하얘요", "하얗다"),
            ("추워요", "춥다"),
            ("더워요", "덥다"),
            ("어려워요", "어렵다"),
            ("무서워요", "무섭다"),
            ("귀여워요", "귀엽다"),
            ("몰라요", "모르다"),
            ("기다려요", "기다리다"),
            ("가져요", "가지다"),
            ("사랑해", "사랑하다"),
        ] {
            assert!(has(&lookup_candidates(word), expected), "{word} -> {expected}");
        }
    }

    #[test]
    fn candidates_keep_ssang_siot_and_whole_eojeol_forms() {
        assert!(has(&lookup_candidates("있어요"), "있다"));
        assert!(has(&lookup_candidates("있습니다"), "있다"));
        assert!(has(&lookup_candidates("없어요"), "없다"));
        assert!(has(&lookup_candidates("없습니다"), "없다"));
        assert!(!has(&lookup_candidates("있어요"), "이다"));
        assert!(has(&lookup_candidates("멋있어요"), "멋있다"));
        assert!(has(&lookup_candidates("재밌어요"), "재밌다"));
        assert!(has(&lookup_candidates("아니야"), "아니다"));
        assert!(has(&lookup_candidates("아니에요"), "아니다"));
        assert!(has(&lookup_candidates("그래"), "그러다"));
        assert!(has(&lookup_candidates("그래요"), "그러다"));
        assert!(has(&lookup_candidates("가요"), "가다"));
        assert!(has(&lookup_candidates("좋아"), "좋다"));
        assert!(has(&lookup_candidates("들었어요"), "들다"));
        assert!(has(&lookup_candidates("검을"), "검"));
        let c = lookup_candidates("좋아요ㅋㅋ");
        assert_eq!(c.first().map(String::as_str), Some("좋아요"));
        assert!(has(&c, "좋다"));
        assert!(!c.iter().any(|x| x.contains('ㅋ')));
        let c = lookup_candidates("안녕하세요");
        assert_eq!(c.first().map(String::as_str), Some("안녕하세요"));
        assert!(has(&c, "안녕"));
        assert!(!c.iter().any(|x| x == "안녕하세다" || x == "안녕하다"));
        assert!(!lookup_candidates("필요").iter().any(|x| x == "필다"));
        assert!(!lookup_candidates("중요").iter().any(|x| x == "중다"));
        assert!(!lookup_candidates("주요").iter().any(|x| x == "주다"));
    }
}
