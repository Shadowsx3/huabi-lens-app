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

fn romanize_run(run: &mut [Syl], out: &mut String) {
    let n = run.len();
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
    let mut chars = text.chars().peekable();
    while let Some(c) = chars.next() {
        if !is_hangul_syllable(c) {
            out.push(c);
            continue;
        }
        let mut run = vec![decompose(c)];
        while let Some(&next) = chars.peek() {
            if !is_hangul_syllable(next) {
                break;
            }
            run.push(decompose(next));
            chars.next();
        }
        romanize_run(&mut run, &mut out);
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

fn remove_final_coda(c: char) -> Option<char> {
    if !is_hangul_syllable(c) {
        return None;
    }
    let code = c as u32 - 0xAC00;
    let fin = code % 28;
    if fin == 0 {
        None
    } else {
        char::from_u32(c as u32 - fin)
    }
}

fn has_coda_ssang_siot(c: char) -> bool {
    if !is_hangul_syllable(c) {
        return false;
    }
    (c as u32 - 0xAC00) % 28 == 20
}

fn is_appended_past(c: char) -> bool {
    if !is_hangul_syllable(c) {
        return false;
    }
    let s = c as u32 - 0xAC00;
    let initial = s / 588;
    let vowel = (s % 588) / 28;
    let fin = s % 28;
    initial == 11 && fin == 20 && (vowel == 0 || vowel == 4 || vowel == 6)
}

fn emit_base(stem: &str, add: &mut Vec<String>) {
    if stem.is_empty() {
        return;
    }
    push_unique_str(add, &format!("{stem}다"));
    for expanded in expand_contracted(stem) {
        push_unique(add, format!("{expanded}다"));
    }
    if stem.ends_with('다') {
        push_unique_str(add, stem);
    }
}

fn add_predicate(stem: &str, add: &mut Vec<String>) {
    if stem.is_empty() {
        return;
    }
    let chars: Vec<char> = stem.chars().collect();
    let mut s = stem.to_string();

    if chars.len() >= 2 && ends_with(&chars, "겠") {
        s = drop_last(&chars, 1);
    }
    let chars2: Vec<char> = s.chars().collect();
    if chars2.len() >= 2 && ends_with(&chars2, "시") {
        let mut t = drop_last(&chars2, 1);
        let tc: Vec<char> = t.chars().collect();
        if tc.len() >= 2 && ends_with(&tc, "으") {
            t = drop_last(&tc, 1);
        }
        s = t;
    }

    let sc: Vec<char> = s.chars().collect();
    if sc.is_empty() {
        return;
    }
    let last = sc[sc.len() - 1];
    if sc.len() >= 2 && is_appended_past(last) {
        emit_base(&drop_last(&sc, 1), add);
        return;
    }
    if sc.len() >= 2 && last == '했' {
        emit_base(&format!("{}하", drop_last(&sc, 1)), add);
        return;
    }
    if has_coda_ssang_siot(last) {
        if let Some(without) = remove_final_coda(last) {
            emit_base(&without.to_string(), add);
            return;
        }
    }
    emit_base(&s, add);
}

fn add_with_contractions(stem: &str, add: &mut Vec<String>) {
    add_predicate(stem, add);
    for expanded in expand_contracted(stem) {
        add_predicate(&expanded, add);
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
pub fn lookup_candidates(word: &str) -> Vec<String> {
    let trimmed = word.trim();
    if trimmed.is_empty() {
        return Vec::new();
    }
    let chars: Vec<char> = trimmed.chars().collect();
    let w = trimmed;
    let mut out: Vec<String> = Vec::with_capacity(12);
    push_unique_str(&mut out, w);

    if ends_with(&chars, "합니다") {
        let base = drop_last(&chars, 3);
        if !base.is_empty() {
            push_unique(&mut out, format!("{base}하다"));
            push_unique(&mut out, base.clone());
        }
    }
    if ends_with(&chars, "됩니다") {
        let base = drop_last(&chars, 3);
        if !base.is_empty() {
            push_unique(&mut out, format!("{base}되다"));
            push_unique(&mut out, base.clone());
        }
    }
    if ends_with(&chars, "입니다") {
        let base = drop_last(&chars, 3);
        if !base.is_empty() {
            push_unique(&mut out, format!("{base}이다"));
            push_unique(&mut out, base.clone());
        }
    }
    for ending in ["습니다", "습니까"] {
        if ends_with(&chars, ending) {
            let stem = drop_last(&chars, ending.chars().count());
            if !stem.is_empty() {
                add_predicate(&stem, &mut out);
            }
        }
    }
    if ends_with(&chars, "해요") {
        let base = drop_last(&chars, 2);
        if !base.is_empty() {
            push_unique(&mut out, format!("{base}하다"));
        }
    }
    if ends_with(&chars, "이에요") {
        let base = drop_last(&chars, 3);
        if !base.is_empty() {
            push_unique(&mut out, format!("{base}이다"));
            push_unique(&mut out, base.clone());
        }
    }
    if ends_with(&chars, "예요") {
        let base = drop_last(&chars, 2);
        if !base.is_empty() {
            push_unique(&mut out, format!("{base}이다"));
            push_unique(&mut out, base.clone());
        } else {
            push_unique_str(&mut out, "이다");
        }
    }
    for ending in ["아요", "어요", "여요"] {
        if ends_with(&chars, ending) {
            let stem = drop_last(&chars, ending.chars().count());
            if !stem.is_empty() {
                add_with_contractions(&stem, &mut out);
            }
        }
    }
    if ends_with(&chars, "요") && chars.len() >= 2 {
        let stem = drop_last(&chars, 1);
        add_with_contractions(&stem, &mut out);
    }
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
}
