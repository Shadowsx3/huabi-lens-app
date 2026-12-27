//! Pure-Rust grammar matcher engine for Huabi Lens.
//!
//! `GrammarDatabase` on the Kotlin side keeps owning written-pattern parsing
//! (`buildRegex`, `politeVariants`, contextual alternatives). It hands the
//! resulting Java regex sources plus matcher metadata to [`MatcherSet::compile`]
//! once per process. Everything on the per-sentence hot path lives here:
//!
//! 1. translating the Java regex dialect Kotlin emits (`\Q...\E` quoting,
//!    Java's ASCII `\s`, Java's line-terminator set for `.`) and compiling the
//!    regexes once;
//! 2. scanning every variant regex over the sentence (the Kotlin version paid
//!    for 500-2500 `java.util.regex` scans per sentence);
//! 3. applying the context validators (`は` inside 行かなきゃ, passive れる
//!    inside 晴れる, ...), ported 1:1 from the original Kotlin validators;
//! 4. ranking hits and greedily accepting non-overlapping ranges.
//!
//! The returned order and matcher indices are byte-for-byte identical to the
//! former Kotlin implementation; `GrammarNativeParityTest` checks that on the
//! bundled corpus and the precision sentences.

use regex::Regex;

// ── Context validator rules ──────────────────────────────────────────────

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Rule {
    None,
    /// you-to-omou, you-mono-nara, you-ga-you-to,
    /// you-ga-mai-ga-you-to-mai-to, you-ni-mo-nai, you-de-wa-nai-ka
    YouOptionalYo,
    OuYou { context_ou: bool },
    ReruRareruPassive,
    EruRareruPotential,
    SeruSaseru,
    Garu,
    KanaKashira,
    TeAru,
    Taru,
    TsuTsu,
    Nari,
    NoKoto,
    MonoMon,
    Sae,
    Sura,
    Mai,
    Tote,
    SouDaAppearance,
    SouDaHearsay,
    Teki,
    KataHowToN5,
    WakeAri,
    WaWaDe,
    TeOku { casual_stem: bool },
    TeIku,
    TeIru,
    UeNi,
    Demo,
    OSuru,
    MonoDakara,
    YoriPrevNi,
    ShikaNai,
    MasuMasu,
    Tai,
    Gatai,
    Gachi,
    Buri,
    Hodo,
    Tara,
    TeKuru,
    TeMiru,
}

const CONTEXT_OU: &str = "context:ou";

fn rule_for(id: &str, source: &str) -> Rule {
    match id {
        "you-to-omou"
        | "you-mono-nara"
        | "you-ga-you-to"
        | "you-ga-mai-ga-you-to-mai-to"
        | "you-ni-mo-nai"
        | "you-de-wa-nai-ka" => Rule::YouOptionalYo,
        "ou-you" => Rule::OuYou {
            context_ou: source == CONTEXT_OU,
        },
        "reru-rareru-passive" => Rule::ReruRareruPassive,
        "eru-rareru-potential" => Rule::EruRareruPotential,
        "seru-saseru" => Rule::SeruSaseru,
        "garu" => Rule::Garu,
        "kana-kashira" => Rule::KanaKashira,
        "te-aru" => Rule::TeAru,
        "taru" => Rule::Taru,
        "tsu-tsu" => Rule::TsuTsu,
        "nari" => Rule::Nari,
        "no-koto-nominalizer" | "koto-instruction" => Rule::NoKoto,
        "mono-mon" => Rule::MonoMon,
        "sae" => Rule::Sae,
        "sura" => Rule::Sura,
        "mai" => Rule::Mai,
        "tote" => Rule::Tote,
        "sou-da-appearance" => Rule::SouDaAppearance,
        "sou-da-hearsay" => Rule::SouDaHearsay,
        "teki" => Rule::Teki,
        "kata-how-to-n5" => Rule::KataHowToN5,
        "wake-ari" => Rule::WakeAri,
        "wa-wa-de" => Rule::WaWaDe,
        "te-oku" => Rule::TeOku {
            casual_stem: source.starts_with("〜と") || source.starts_with("〜ど"),
        },
        "te-iku" => Rule::TeIku,
        "te-iru" => Rule::TeIru,
        "ue-ni" => Rule::UeNi,
        "de-mo-suggestion" => Rule::Demo,
        "o-suru" => Rule::OSuru,
        "mono-dakara-mono-de" => Rule::MonoDakara,
        "yori" => Rule::YoriPrevNi,
        "shika-nai" => Rule::ShikaNai,
        "masu" => Rule::MasuMasu,
        "tai" => Rule::Tai,
        "gatai" => Rule::Gatai,
        "gachi" => Rule::Gachi,
        "buri" => Rule::Buri,
        "hodo" => Rule::Hodo,
        "tara" | "tara-ta" => Rule::Tara,
        "te-kuru" => Rule::TeKuru,
        "te-miru" => Rule::TeMiru,
        _ => Rule::None,
    }
}

const O_ROW: &str = "おこごそとどのぼもろ";
const A_ROW: &str = "かがさざただなばまらわ";
const I_ROW: &str = "いきぎしじちぢにひびぴみり";
const E_ROW: &str = "えけげせぜてでねべぺめれ";
const U_ROW: &str = "うくぐすつぬぶむる";
const CLAUSE_END: &str = "。、！？!?…」』）)";
const TE_STEM_PREV: &str = "っんいきぎしじちぢにひびぴみりえけげせぜてでねべめれ";

/// Common lexical ichidan verbs ending in える that are not potential forms.
const LEXICAL_ERU: &[&str] = &[
    "教える", "考える", "答える", "覚える", "変える", "超える", "越える", "燃える", "消える",
    "見える", "聞こえる", "できる", "仕える", "訴える", "支える", "構える", "捕らえる", "堪える",
    "与える", "迎える", "抱える", "増える", "植える", "そなえる", "備える", "こたえる", "おしえる",
    "かんがえる", "おぼえる", "かえる", "こえる", "もえる", "きえる", "みえる", "きこえる",
    "あたえる", "むかえる", "かかえる", "ふまえる", "とらえる", "こらえる",
];

fn has_te_stem_before(prev: char) -> bool {
    TE_STEM_PREV.contains(prev) || ('\u{4E00}'..='\u{9FFF}').contains(&prev) || prev == '々'
}

fn is_volitional_boundary(next: char) -> bool {
    next == '\0' || CLAUSE_END.contains(next) || "とかねよがぜじなっ".contains(next)
}

fn is_volitional_o_ending(next: char) -> bool {
    next == '\0' || CLAUSE_END.contains(next) || "とかねよがぜじな".contains(next)
}

/// Last `budget_units` UTF-16 code units before `start`, plus the match
/// `[start, end)`. Mirrors Kotlin `sentence.substring(maxOf(0, start - N), end)`
/// for well-formed characters (a character that would straddle the window
/// boundary is excluded, like the lone surrogate Kotlin would leave behind).
fn window<'a>(sentence: &'a str, start: usize, end: usize, budget_units: usize) -> &'a str {
    let mut budget = budget_units;
    let mut idx = start;
    while idx > 0 {
        let ch = sentence[..idx].chars().next_back().expect("char boundary");
        let units = ch.len_utf16();
        if units > budget {
            break;
        }
        budget -= units;
        idx -= ch.len_utf8();
    }
    &sentence[idx..end]
}

struct Ctx<'a> {
    matched: &'a str,
    prev: char,
    next: char,
    before_prev: char,
    ctx3: &'a str,
    ctx4: &'a str,
    ctx_long: &'a str,
    after: &'a str,
}

impl<'a> Ctx<'a> {
    fn new(sentence: &'a str, start: usize, end: usize, rule: Rule) -> Self {
        let matched = &sentence[start..end];
        let before = &sentence[..start];
        let prev = before.chars().next_back().unwrap_or('\0');
        let next = sentence[end..].chars().next().unwrap_or('\0');
        let before_prev = match before.chars().next_back() {
            Some(p) => {
                let prev_start = start - p.len_utf8();
                sentence[..prev_start].chars().next_back().unwrap_or('\0')
            }
            None => '\0',
        };
        let ctx3 = if matches!(rule, Rule::Garu) {
            window(sentence, start, end, 2)
        } else {
            ""
        };
        let ctx4 = if matches!(
            rule,
            Rule::ReruRareruPassive
                | Rule::EruRareruPotential
                | Rule::SeruSaseru
                | Rule::Taru
                | Rule::Mai
        ) {
            window(sentence, start, end, 4)
        } else {
            ""
        };
        let ctx_long = window(sentence, start, end, 24);
        let after = &sentence[end..];
        Ctx {
            matched,
            prev,
            next,
            before_prev,
            ctx3,
            ctx4,
            ctx_long,
            after,
        }
    }
}

fn utf16_len(s: &str) -> usize {
    s.encode_utf16().count()
}

/// Port of `GrammarDatabase.isValidMatch` (Kotlin). Keep the branches in the
/// same order and with the same boundary sets as the Kotlin original.

/// True when the byte range `[start, end)` lies strictly inside a balanced
/// full-width `（…）` or ASCII `(…)` parenthetical, e.g. a reading gloss.
fn inside_parenthetical(sentence: &str, start: usize, end: usize) -> bool {
    let bytes = sentence.as_bytes();
    if end > bytes.len() || start >= end {
        return false;
    }
    let mut depth: i32 = 0;
    let mut open_at: Option<usize> = None;
    let mut i = 0;
    while i < start {
        match bytes[i] {
            b'\xEF' if i + 2 < bytes.len() && bytes[i + 1] == 0xBC && bytes[i + 2] == 0xA8 => {
                // U+FF28 FULLWIDTH LEFT PARENTHESIS （
                depth += 1;
                open_at = Some(i);
                i += 3;
                continue;
            }
            b'(' => {
                depth += 1;
                open_at = Some(i);
            }
            b'\xEF' if i + 2 < bytes.len() && bytes[i + 1] == 0xBC && bytes[i + 2] == 0xA9 => {
                // U+FF29 FULLWIDTH RIGHT PARENTHESIS ）
                depth -= 1;
                if depth <= 0 {
                    depth = 0;
                    open_at = None;
                }
                i += 3;
                continue;
            }
            b')' => {
                depth -= 1;
                if depth <= 0 {
                    depth = 0;
                    open_at = None;
                }
            }
            _ => {}
        }
        i += 1;
    }
    if depth <= 0 || open_at.is_none() {
        return false;
    }
    // Find the closing paren matching the innermost open paren; the range is
    // inside when that close sits at or after `end`.
    let mut d = depth;
    let mut j = start;
    while j < bytes.len() {
        match bytes[j] {
            b'\xEF' if j + 2 < bytes.len() && bytes[j + 1] == 0xBC && bytes[j + 2] == 0xA8 => {
                d += 1;
                j += 3;
                continue;
            }
            b'(' => {
                d += 1;
            }
            b'\xEF' if j + 2 < bytes.len() && bytes[j + 1] == 0xBC && bytes[j + 2] == 0xA9 => {
                d -= 1;
                if d <= 0 {
                    return j + 3 >= end;
                }
                j += 3;
                continue;
            }
            b')' => {
                d -= 1;
                if d <= 0 {
                    return j + 1 >= end;
                }
            }
            _ => {}
        }
        j += 1;
    }
    false
}

fn is_valid(rule: Rule, sentence: &str, start: usize, end: usize) -> bool {
    if rule == Rule::None {
        return true;
    }
    let ctx = Ctx::new(sentence, start, end, rule);
    let matched = ctx.matched;
    let prev = ctx.prev;
    let next = ctx.next;
    let before_prev = ctx.before_prev;
    match rule {
        Rule::None => true,
        Rule::YouOptionalYo => {
            if matched.starts_with('う') {
                O_ROW.contains(prev)
            } else {
                true
            }
        }
        Rule::OuYou { context_ou } => {
            if context_ou {
                // Godan volitional o-row + う. だろう / であろう / かろう are not volitional.
                if matched.starts_with('ろ') {
                    prev != 'だ' && prev != 'で' && prev != 'か' && is_volitional_o_ending(next)
                } else {
                    is_volitional_o_ending(next)
                }
            } else if matched.starts_with("よう") || matched.starts_with("おう") {
                is_volitional_boundary(next)
            } else {
                true
            }
        }
        Rule::ReruRareruPassive => {
            if matched == "れる" {
                if !A_ROW.contains(prev) {
                    return false;
                }
                if ctx.ctx4.ends_with("生まれる")
                    || ctx.ctx4.ends_with("恵まれる")
                    || ctx.ctx4.ends_with("うまれる")
                    || ctx.ctx4.ends_with("めぐまれる")
                {
                    return false;
                }
            }
            true
        }
        Rule::EruRareruPotential => {
            if matched == "える" && LEXICAL_ERU.iter().any(|w| ctx.ctx4.ends_with(w)) {
                return false;
            }
            true
        }
        Rule::SeruSaseru => {
            if matched == "せる" {
                if !A_ROW.contains(prev) {
                    return false;
                }
                if ctx.ctx4.ends_with("合わせる") || ctx.ctx4.ends_with("あわせる") {
                    return false;
                }
            }
            true
        }
        Rule::Garu => {
            if matched == "がる" {
                let blocked = ["上がる", "下がる", "曲がる", "逃がる", "あがる", "さがる", "まがる", "にがる"];
                if blocked.iter().any(|w| ctx.ctx3.ends_with(w)) {
                    return false;
                }
            }
            true
        }
        Rule::KanaKashira => {
            if matched == "かな" {
                let ok = next == '\0' || CLAUSE_END.contains(next) || "とねよっ".contains(next);
                if !ok {
                    return false;
                }
                if prev == 'な' {
                    return false;
                }
            } else if matched == "かしら" {
                let ok = next == '\0' || CLAUSE_END.contains(next) || "とっ".contains(next);
                if !ok {
                    return false;
                }
            }
            true
        }
        Rule::TeAru => {
            if matched.starts_with("であ") {
                prev == 'ん'
            } else {
                true
            }
        }
        Rule::Taru => {
            if matched == "たる" {
                let blocked = ["当たる", "語る", "渡る", "至る", "あたる", "かたる", "わたる", "いたる"];
                if blocked.iter().any(|w| ctx.ctx4.ends_with(w)) {
                    return false;
                }
            }
            true
        }
        Rule::TsuTsu => {
            if !matched.starts_with('つ') || !matched.ends_with('つ') || utf16_len(matched) > 12 {
                return false;
            }
            if !I_ROW.contains(prev) && !E_ROW.contains(prev) {
                return false;
            }
            // Kotlin: sentence[end - 2] (the code unit just before the final つ).
            let mut rev = matched.chars().rev();
            rev.next();
            let before_second = rev.next().unwrap_or('\0');
            if !I_ROW.contains(before_second) && !E_ROW.contains(before_second) {
                return false;
            }
            if matched.chars().any(|c| "。、！？!? \u{3000}".contains(c)) {
                return false;
            }
            true
        }
        Rule::Nari => {
            if matched == "なり" {
                if "たまな".contains(next) {
                    return false;
                }
                if prev == 'か' || prev == 'に' {
                    return false;
                }
            }
            true
        }
        Rule::NoKoto => {
            if matched == "こと" && "しなばさ".contains(next) {
                return false;
            }
            true
        }
        Rule::MonoMon => match matched {
            "もの" => next != 'す',
            "もん" => !"くど".contains(next),
            _ => true,
        },
        Rule::Sae => !(matched == "さえ" && (next == 'ぎ' || next == 'ず')),
        Rule::Sura => !(matched == "すら" && (next == 'す' || next == 'り')),
        Rule::Mai => {
            if matched == "まい" {
                let ok = next == '\0' || CLAUSE_END.contains(next) || "とかねよが".contains(next);
                if !ok {
                    return false;
                }
                let blocked = ["しまい", "うまい", "やまい", "じまい"];
                if blocked.iter().any(|w| ctx.ctx4.ends_with(w)) {
                    return false;
                }
            }
            true
        }
        Rule::Tote => !(matched == "とて" && next == 'つ'),
        Rule::SouDaAppearance => {
            if matched.starts_with("そう") {
                if U_ROW.contains(prev) || prev == 'だ' {
                    return false;
                }
                if prev == 'た' && !I_ROW.contains(before_prev) {
                    return false;
                }
                if prev == 'い' && I_ROW.contains(before_prev) {
                    return false;
                }
            }
            true
        }
        Rule::SouDaHearsay => {
            if matched.starts_with("そう") {
                if ('\u{4E00}'..='\u{9FFF}').contains(&prev) {
                    return false;
                }
                if "きぎしちにびみり".contains(prev) {
                    return false;
                }
                if prev == 'た' && I_ROW.contains(before_prev) {
                    return false;
                }
                if prev == 'い' && !I_ROW.contains(before_prev) {
                    return false;
                }
            }
            true
        }
        Rule::Teki => {
            if matched.starts_with('的') && (prev == '目' || prev == '標') {
                return false;
            }
            true
        }
        Rule::KataHowToN5 => {
            if matched.starts_with('方') && !I_ROW.contains(prev) && !E_ROW.contains(prev) {
                return false;
            }
            true
        }
        Rule::WakeAri => {
            // 訳あり (with reasons / imperfect goods) must not fire on 申し訳ありません.
            if matched.starts_with("訳あり") && next == 'ま' {
                return false;
            }
            true
        }
        Rule::WaWaDe => {
            if !matched.starts_with('わ') {
                return false;
            }
            let chars: Vec<char> = matched.chars().collect();
            let final_wa = if matched.ends_with('で') {
                match chars.len().checked_sub(2) {
                    Some(i) => i,
                    None => return false,
                }
            } else if matched.ends_with('わ') {
                match chars.len().checked_sub(1) {
                    Some(i) => i,
                    None => return false,
                }
            } else {
                return false;
            };
            if final_wa == 0 {
                return false;
            }
            if chars[final_wa] != 'わ' {
                return false;
            }
            let units_before: usize = chars[..final_wa].iter().map(|c| c.len_utf16()).sum();
            if units_before > 18 {
                return false;
            }
            let rows = "うくぐすつぬぶむるい";
            if !rows.contains(prev) {
                return false;
            }
            if !rows.contains(chars[final_wa - 1]) {
                return false;
            }
            true
        }
        Rule::TeOku { casual_stem } => {
            // Casual とく / どく contractions need an actual contracted stem
            // (買っといて / 読んどいた), so 弟といた or とくべつ never match.
            if casual_stem {
                if matched.starts_with('と') || matched.starts_with('ど') {
                    return prev == 'っ' || prev == 'ん';
                }
            }
            if matched.starts_with('で') {
                return prev == 'ん' || prev == 'い';
            }
            if matched.starts_with('て') {
                return has_te_stem_before(prev);
            }
            true
        }
        Rule::TeIku => {
            if matched.starts_with('で') {
                return prev == 'ん' || prev == 'い';
            }
            if matched.starts_with('て') && !has_te_stem_before(prev) {
                return false;
            }
            true
        }
        Rule::TeIru => {
            // Every ている form (not only the short contracted ones) needs a
            // real te-form before it: 本でない / 学生でなかった are not ている.
            if matched.starts_with('で') {
                return prev == 'ん' || prev == 'い';
            }
            if matched.starts_with('て') && !has_te_stem_before(prev) {
                return false;
            }
            true
        }
        Rule::TeKuru => {
            if matched.starts_with('で') {
                return prev == 'ん' || prev == 'い';
            }
            if matched.starts_with('て') && !has_te_stem_before(prev) {
                return false;
            }
            true
        }
        Rule::TeMiru => {
            if matched.starts_with('で') {
                return prev == 'ん' || prev == 'い';
            }
            if matched.starts_with('て') && !has_te_stem_before(prev) {
                return false;
            }
            true
        }
        Rule::Tai => {
            // 〜たい attaches to a verb stem; reject lexical たい/たく words.
            const BLOCKED: &[&str] = &[
                "冷たい", "めでたい", "ありがたい", "ねむたい", "眠たい", "いたい", "痛い",
                "だいたい", "おめでたい", "しつこい", "やぼったい", "もったい",
            ];
            if matched.starts_with("たい") || matched.starts_with("たく") || matched.starts_with("だい") {
                if BLOCKED.iter().any(|w| ctx.ctx_long.ends_with(w)) {
                    return false;
                }
                if ctx.ctx_long.ends_with("もったい") && ctx.after.starts_with("ない") {
                    return false;
                }
                if matched.starts_with("たく") && ctx.after.starts_with("さん") {
                    return false;
                }
            }
            true
        }
        Rule::Gatai => {
            if ctx.ctx_long.ends_with("ありがたい") || ctx.ctx_long.ends_with("ありがたく") {
                return false;
            }
            true
        }
        Rule::Gachi => {
            // がち inside ちがう / ちくちく / がちゃがちゃ is not the suffix.
            if ctx.after.starts_with("がう") || ctx.after.starts_with("く") || ctx.after.starts_with("ゃ") {
                return false;
            }
            if ctx.ctx_long.ends_with("おなかがち") || ctx.ctx_long.ends_with("ちがち") {
                return false;
            }
            true
        }
        Rule::Buri => {
            const BLOCKED: &[&str] = &["かぶり", "しぶり", "あぶり", "さぶり"];
            if BLOCKED.iter().any(|w| ctx.ctx_long.ends_with(w)) {
                return false;
            }
            true
        }
        Rule::Hodo => {
            if ctx.after.starts_with('く') || ctx.after.starts_with('け') {
                return false;
            }
            true
        }
        Rule::Tara => {
            if prev == 'く' && matched.starts_with("だら") {
                return false;
            }
            if ctx.ctx_long.ends_with("くだら") || ctx.ctx_long.ends_with("くだらない") {
                return false;
            }
            if ctx.ctx_long.ends_with("もったら") {
                return false;
            }
            true
        }
            Rule::UeNi => {
            if matched == "上" {
                next == 'に' || next == 'で' || next == 'の'
            } else {
                true
            }
        }
        Rule::Demo => {
            if matched != "でも" {
                true
            } else {
                let before = &sentence[..start];
                const BLOCKED: &[&str] = &[
                    "何", "誰", "どこ", "いつ", "いくら", "なん", "なに", "どれ", "どちら", "ど",
                ];
                !BLOCKED.iter().any(|w| before.ends_with(w))
            }
        }
        Rule::OSuru => {
            if matched.starts_with('お') && matched.ends_with("する") {
                let inner = &matched['お'.len_utf8()..matched.len() - "する".len()];
                if inner.is_empty() || inner.chars().count() > 8 {
                    return false;
                }
                const NOISE: &str = "はがをにでともへやの、。！？!? 　";
                if inner.chars().any(|c| NOISE.contains(c)) {
                    return false;
                }
            }
            true
        }
        Rule::MonoDakara => {
            if matched.ends_with("もので") && next == 'あ' {
                false
            } else {
                true
            }
        }
        Rule::YoriPrevNi => !(matched.starts_with("より") && prev == 'に'),
        Rule::ShikaNai => {
            if matched.starts_with("しか") {
                if matched.chars().count() == 2 {
                    next != 'し' && next != 'も'
                } else {
                    let third = matched.chars().nth(2).unwrap_or('\0');
                    third != 'し' && third != 'も'
                }
            } else {
                true
            }
        }
        Rule::MasuMasu => !(matched == "ます" && next == 'ま'),
    }
}

// ── Java regex → Rust regex translation ──────────────────────────────────

fn is_meta_outside_class(c: char) -> bool {
    matches!(
        c,
        '\\' | '.' | '+' | '*' | '?' | '(' | ')' | '|' | '[' | ']' | '{' | '}' | '^' | '$'
    )
}

fn push_escaped_literal(out: &mut String, lit: &str, in_class: bool) {
    for ch in lit.chars() {
        if in_class {
            if matches!(ch, '\\' | ']' | '[' | '^' | '-' | '&' | '~') {
                out.push('\\');
            }
            out.push(ch);
        } else {
            if is_meta_outside_class(ch) {
                out.push('\\');
            }
            out.push(ch);
        }
    }
}

/// Translates the Java regex dialect produced by Kotlin's `GrammarDatabase`
/// pattern builder into `regex` crate syntax:
///
/// * `\Q...\E` literal quoting (from `kotlin.text.Regex.escape` → `Pattern.quote`)
///   becomes properly escaped literals;
/// * `\s` becomes Java's ASCII whitespace class `[ \t\n\x0B\f\r]` (Rust's `\s`
///   is Unicode-aware and would wrongly exclude/fold full-width spaces);
/// * `.` becomes Java's line-terminator set (`\n \r \u0085 \u2028 \u2029`);
/// * everything else (groups, alternation, lazy quantifiers, character
///   classes, bounded repeats) is already common syntax.
pub fn translate_java_pattern(pattern: &str) -> Result<String, String> {
    let chars: Vec<char> = pattern.chars().collect();
    let mut out = String::with_capacity(pattern.len() + 16);
    let mut i = 0;
    let mut in_class = false;
    while i < chars.len() {
        let c = chars[i];
        if c == '\\' {
            if i + 1 >= chars.len() {
                return Err(format!("dangling backslash in pattern {pattern:?}"));
            }
            let d = chars[i + 1];
            match d {
                'Q' => {
                    let mut j = i + 2;
                    let mut lit = String::new();
                    let mut closed = false;
                    while j < chars.len() {
                        if chars[j] == '\\' && j + 1 < chars.len() && chars[j + 1] == 'E' {
                            closed = true;
                            break;
                        }
                        lit.push(chars[j]);
                        j += 1;
                    }
                    if !closed {
                        return Err(format!("unterminated \\Q quote in pattern {pattern:?}"));
                    }
                    push_escaped_literal(&mut out, &lit, in_class);
                    i = j + 2;
                    continue;
                }
                'E' => {
                    // Stray \E outside a quote: Java treats it as a no-op.
                    i += 2;
                    continue;
                }
                's' => {
                    if in_class {
                        out.push_str(" \\t\\n\\x0B\\f\\r");
                    } else {
                        out.push_str("[ \\t\\n\\x0B\\f\\r]");
                    }
                    i += 2;
                    continue;
                }
                'd' => {
                    if in_class {
                        out.push_str("0-9");
                    } else {
                        out.push_str("[0-9]");
                    }
                    i += 2;
                    continue;
                }
                'S' | 'D' | 'w' | 'W' | 'b' | 'B' | 'A' | 'z' | 'Z' | 'G' | 'p' | 'P' | 'k' => {
                    return Err(format!(
                        "unsupported Java regex escape \\{d} in pattern {pattern:?}"
                    ));
                }
                _ => {
                    // Escaped literal / metacharacter common to both dialects.
                    out.push('\\');
                    out.push(d);
                    i += 2;
                    continue;
                }
            }
        }
        if in_class {
            if c == ']' {
                in_class = false;
            }
            out.push(c);
            i += 1;
            continue;
        }
        match c {
            '[' => {
                in_class = true;
                out.push('[');
            }
            '.' => out.push_str("[^\\n\\r\\x{85}\\u{2028}\\u{2029}]"),
            _ => out.push(c),
        }
        i += 1;
    }
    if in_class {
        return Err(format!("unterminated character class in pattern {pattern:?}"));
    }
    Ok(out)
}

// ── Compiled matcher set ─────────────────────────────────────────────────

/// Static, per-grammar-point metadata used for ranking (`GrammarDatabase`
/// passes `pattern.length` and `levelRank(level)` as Kotlin computes them).
#[derive(Debug, Clone)]
pub struct MatcherMeta {
    pub id: String,
    pub pattern_len: i32,
    pub level_rank: i32,
    /// True when every variant is a bare single particle (`〜は`, `〜が`, ...):
    /// those matchers are never scanned.
    pub skip: bool,
}

/// One surface regex alternative built from a pattern or polite/contextual
/// variant, with the matcher it belongs to and the original source text the
/// validators inspect.
#[derive(Debug, Clone)]
pub struct RawVariant {
    pub matcher: usize,
    pub literal: i32,
    pub source: String,
    pub pattern: String,
}

#[derive(Debug)]
struct CompiledVariant {
    regex: Regex,
    literal: i32,
    rule: Rule,
}

#[derive(Debug)]
struct CompiledMatcher {
    pattern_len: i32,
    level_rank: i32,
    skip: bool,
    variants: Vec<CompiledVariant>,
}

/// One accepted hit: the matcher index (into the matcher metadata given to
/// [`MatcherSet::compile`]) plus byte offsets into the scanned sentence.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Hit {
    pub matcher: usize,
    pub literal: i32,
    pub start: usize,
    pub end: usize,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct MatcherStats {
    pub matchers: usize,
    pub active_matchers: usize,
    pub variants: usize,
}

#[derive(Debug)]
pub struct MatcherSet {
    matchers: Vec<CompiledMatcher>,
    variant_count: usize,
}

impl MatcherSet {
    pub fn compile(metas: &[MatcherMeta], variants: &[RawVariant]) -> Result<MatcherSet, String> {
        let mut matchers: Vec<CompiledMatcher> = metas
            .iter()
            .map(|m| CompiledMatcher {
                pattern_len: m.pattern_len,
                level_rank: m.level_rank,
                skip: m.skip,
                variants: Vec::new(),
            })
            .collect();
        for (vi, v) in variants.iter().enumerate() {
            let Some(meta) = metas.get(v.matcher) else {
                return Err(format!(
                    "variant {vi} references unknown matcher index {}",
                    v.matcher
                ));
            };
            let translated = translate_java_pattern(&v.pattern).map_err(|e| {
                format!(
                    "variant {vi} (matcher {} / {}): {e}",
                    v.matcher, meta.id
                )
            })?;
            let regex = Regex::new(&translated).map_err(|e| {
                format!(
                    "variant {vi} (matcher {} / {}, pattern {:?} translated to {:?}): {e}",
                    v.matcher, meta.id, v.pattern, translated
                )
            })?;
            let rule = rule_for(&meta.id, &v.source);
            matchers[v.matcher].variants.push(CompiledVariant {
                regex,
                literal: v.literal,
                rule,
            });
        }
        Ok(MatcherSet {
            matchers,
            variant_count: variants.len(),
        })
    }

    pub fn stats(&self) -> MatcherStats {
        MatcherStats {
            matchers: self.matchers.len(),
            active_matchers: self.matchers.iter().filter(|m| !m.skip).count(),
            variants: self.variant_count,
        }
    }

    /// Final `matchSentence` result: matcher indices in accepted order.
    /// `max` follows the Kotlin loop (`out.add` happens before the `>= max`
    /// check, so `max <= 0` still accepts the first hit when there is one).
    pub fn match_sentence(&self, sentence: &str, max: i32) -> Vec<usize> {
        let ranked = self.ranked_hits(sentence);
        let mut out: Vec<usize> = Vec::new();
        let mut accepted: Vec<(usize, usize)> = Vec::new();
        for hit in ranked {
            if accepted.iter().any(|&(s, e)| hit.start < e && s < hit.end) {
                continue;
            }
            accepted.push((hit.start, hit.end));
            out.push(hit.matcher);
            if out.len() as i32 >= max {
                break;
            }
        }
        out
    }

    /// All matcher hits ranked by specificity (literal count desc, match
    /// length desc, pattern length desc, level rank asc), before overlap
    /// acceptance.
    pub fn ranked_hits(&self, sentence: &str) -> Vec<Hit> {
        let mut hits: Vec<Hit> = Vec::new();
        for (mi, m) in self.matchers.iter().enumerate() {
            if m.skip || m.variants.is_empty() {
                continue;
            }
            let mut best: Option<Hit> = None;
            for v in &m.variants {
                let mut chosen: Option<(usize, usize)> = None;
                for mat in v.regex.find_iter(sentence) {
                    // A hit sitting wholly inside a parenthetical reading gloss
                    // such as 天皇（てんのう） is a kana match on furigana, not
                    // grammar usage in the sentence.
                    if inside_parenthetical(sentence, mat.start(), mat.end()) {
                        continue;
                    }
                    if is_valid(v.rule, sentence, mat.start(), mat.end()) {
                        chosen = Some((mat.start(), mat.end()));
                        break;
                    }
                }
                let Some((s, e)) = chosen else { continue };
                let replace = match &best {
                    None => true,
                    Some(b) => s < b.start || (s == b.start && e > b.end),
                };
                if replace {
                    best = Some(Hit {
                        matcher: mi,
                        literal: v.literal,
                        start: s,
                        end: e,
                    });
                }
            }
            if let Some(hit) = best {
                hits.push(hit);
            }
        }
        hits.sort_by(|a, b| {
            let units_a = utf16_len(&sentence[a.start..a.end]);
            let units_b = utf16_len(&sentence[b.start..b.end]);
            b.literal
                .cmp(&a.literal)
                .then_with(|| units_b.cmp(&units_a))
                .then_with(|| {
                    self.matchers[b.matcher]
                        .pattern_len
                        .cmp(&self.matchers[a.matcher].pattern_len)
                })
                .then_with(|| {
                    self.matchers[a.matcher]
                        .level_rank
                        .cmp(&self.matchers[b.matcher].level_rank)
                })
        });
        hits
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn meta(id: &str, pattern_len: i32, level_rank: i32, skip: bool) -> MatcherMeta {
        MatcherMeta {
            id: id.to_string(),
            pattern_len,
            level_rank,
            skip,
        }
    }

    fn var(matcher: usize, literal: i32, source: &str, pattern: &str) -> RawVariant {
        RawVariant {
            matcher,
            literal,
            source: source.to_string(),
            pattern: pattern.to_string(),
        }
    }

    #[test]
    fn translates_quoted_literals() {
        assert_eq!(translate_java_pattern(r"\Qて\E").unwrap(), "て");
        assert_eq!(translate_java_pattern(r"\Q.\E").unwrap(), r"\.");
        assert_eq!(translate_java_pattern(r"\Q(\E").unwrap(), r"\(");
        assert_eq!(
            translate_java_pattern(r"\Qて\E(?:\Qて\E|\Qで\E)").unwrap(),
            "て(?:て|で)"
        );
        // Dangling/unterminated quotes are errors, never silent.
        assert!(translate_java_pattern(r"\Qて").is_err());
    }

    #[test]
    fn translates_java_dot_and_whitespace() {
        assert_eq!(
            translate_java_pattern("a.*?b").unwrap(),
            "a[^\\n\\r\\x{85}\\u{2028}\\u{2029}]*?b"
        );
        assert_eq!(
            translate_java_pattern(r"[^\s、。]{1,8}ください").unwrap(),
            "[^ \\t\\n\\x0B\\f\\r、。]{1,8}ください"
        );
    }

    #[test]
    fn dot_does_not_cross_java_line_terminators() {
        let set = MatcherSet::compile(
            &[meta("x", 2, 0, false)],
            &[var(0, 2, "〜あ", "あ.*?い")],
        )
        .unwrap();
        assert_eq!(set.match_sentence("あ\nい", 6), Vec::<usize>::new());
        assert_eq!(set.match_sentence("あ、い", 6), vec![0]);
    }

    #[test]
    fn kana_precision_validator() {
        // Pattern 〜かな -> かな, with optional polite variants absent here.
        let set = MatcherSet::compile(
            &[meta("kana-kashira", 3, 2, false)],
            &[var(0, 2, "〜かな", "かな")],
        )
        .unwrap();
        assert_eq!(set.match_sentence("静かな部屋で本を読む。", 6), Vec::<usize>::new());
        assert_eq!(set.match_sentence("行かなきゃ。", 6), Vec::<usize>::new());
        assert_eq!(set.match_sentence("行かなかった。", 6), Vec::<usize>::new());
        assert_eq!(set.match_sentence("かなり時間がかかる。", 6), Vec::<usize>::new());
        assert_eq!(set.match_sentence("行くかな。", 6), vec![0]);
        assert_eq!(set.match_sentence("行くかしら。", 6), Vec::<usize>::new());
    }

    #[test]
    fn passive_potential_and_causative_validators() {
        let metas = vec![
            meta("reru-rareru-passive", 4, 2, false),
            meta("eru-rareru-potential", 4, 2, false),
            meta("seru-saseru", 4, 2, false),
        ];
        let variants = vec![
            var(0, 2, "〜れる", "れる"),
            var(1, 2, "〜える", "える"),
            var(2, 2, "〜せる", "せる"),
        ];
        let set = MatcherSet::compile(&metas, &variants).unwrap();
        assert!(set.match_sentence("晴れる日は多い。", 8).is_empty());
        assert!(set.match_sentence("忘れる。", 8).is_empty());
        assert!(set.match_sentence("教えるのが上手だ。", 8).is_empty());
        assert!(set.match_sentence("考える時間が必要だ。", 8).is_empty());
        assert!(set.match_sentence("見せる必要はない。", 8).is_empty());
        assert!(set.match_sentence("合わせるのが難しい。", 8).is_empty());
        // Genuine passives still fire when followed by something else.
        assert!(set.match_sentence("人に笑われる。", 8).contains(&0));
        assert!(set.match_sentence("子供に泣かせる。", 8).contains(&2));
    }

    #[test]
    fn te_contraction_validators() {
        let metas = vec![
            meta("te-oku", 3, 2, false),
            meta("te-iru", 4, 2, false),
            meta("te-iku", 4, 2, false),
            meta("te-aru", 4, 2, false),
        ];
        let variants = vec![
            var(0, 2, "〜とく", "とく"),
            var(0, 2, "ておく", "ておく"),
            var(1, 2, "ておく", "てる"),
            var(2, 2, "ていく", "てく"),
            var(3, 2, "てある", "てある"),
        ];
        let set = MatcherSet::compile(&metas, &variants).unwrap();
        assert!(!set.match_sentence("とくべつな日", 8).contains(&0));
        assert!(set.match_sentence("行っとく。", 8).contains(&0));
        assert!(!set.match_sentence("てるてる坊主", 8).contains(&1));
        assert!(set.match_sentence("食べてる。", 8).contains(&1));
        assert!(!set.match_sentence("手首が痛い", 8).contains(&2));
        assert!(set.match_sentence("行ってく。", 8).contains(&2));
        assert!(!set.match_sentence("彼は医者である。", 8).contains(&3));
        assert!(set.match_sentence("窓が開けてある。", 8).contains(&3));
    }

    #[test]
    fn wa_wa_de_validator() {
        let set = MatcherSet::compile(
            &[meta("wa-wa-de", 5, 2, false)],
            &[var(0, 3, "〜わ〜わで", "わ.*?わで")],
        )
        .unwrap();
        assert!(!set.match_sentence("急に雨は降るわ、風は吹くわで、中止だ。", 8).is_empty());
        assert!(set.match_sentence("わで", 8).is_empty());
    }

    #[test]
    fn wake_ari_validator() {
        let set = MatcherSet::compile(
            &[meta("wake-ari", 4, 4, false)],
            &[
                var(0, 3, "訳あり", "訳あり"),
                var(0, 4, "訳あって", "訳あって"),
            ],
        )
        .unwrap();
        assert!(set.match_sentence("申し訳ありません。", 8).is_empty());
        assert_eq!(set.match_sentence("この中古車は訳ありで安い。", 8), vec![0]);
    }

    #[test]
    fn ranks_by_literal_then_length_then_pattern_then_level() {
        let metas = vec![
            meta("short", 2, 2, false),
            meta("long", 4, 0, false),
        ];
        let variants = vec![
            var(0, 2, "a", "てください"),
            var(1, 3, "b", "でもいい"),
        ];
        let set = MatcherSet::compile(&metas, &variants).unwrap();
        // Higher literal count wins.
        assert_eq!(set.match_sentence("読んでもいいですか。", 6), vec![1]);
    }

    #[test]
    fn rejects_out_of_range_matcher_and_bad_regex() {
        let metas = vec![meta("x", 2, 0, false)];
        assert!(MatcherSet::compile(&metas, &[var(3, 2, "a", "あ")]).is_err());
        assert!(MatcherSet::compile(&metas, &[var(0, 2, "a", "(unclosed")]).is_err());
    }
}
