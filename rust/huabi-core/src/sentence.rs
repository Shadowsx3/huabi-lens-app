//! Native sentence-boundary engine for Huabi Lens.
//!
//! This is the single implementation behind the Kotlin `SentenceBoundaries`
//! and `JapaneseSentenceSplitter` APIs (there is no Kotlin fallback). It
//! ports the quote/attribution/abbreviation/URL/Thai/Korean/Chinese rules of
//! the former Kotlin scanners and operates on UTF-16 code units so every
//! returned offset is a Kotlin `String` index (surrogate pairs included).
//!
//! Public entry points (all offsets are UTF-16 indices, end-exclusive):
//! * [`sentence_ends`] - terminal-offset list (trailing unterminated piece
//!   omitted), same contract as `SentenceBoundaries.ends`.
//! * [`sentence_ranges`] - flat `[start, end, ...]` trimmed ranges, same
//!   contract as `SentenceBoundaries.ranges` (`IntRange(start, end - 1)`).
//! * [`sentence_slices`] - flat `[start, end, ...]` trimmed slices, same
//!   contract as `JapaneseSentenceSplitter.split`.

// ── Character tables ─────────────────────────────────────────────────────

const TERMINALS: &str = "。！？!?．｡‼⁉๚๛";
const CLOSERS: &str = "」』）)】〕〉》］]｝}”’\"'\u{00BB}";
const OPENERS: &str = "「『（(【[〈《〔｛{“‘\"«";
const QUOTE_CONTINUATION: &str = "とってはがをにでものへもやからまでよりなど、，,;；:：…‥";

const ABBREVIATIONS: &[&str] = &[
    "mr", "mrs", "ms", "dr", "prof", "sr", "sra", "jr", "st", "rev", "gen", "capt", "lt", "col",
    "vs", "etc", "vol", "fig", "e.g", "i.e", "a.m", "p.m", "u.s", "u.k", "ph.d", "inc", "ltd",
    "jan", "feb", "mar", "apr", "jun", "jul", "aug", "sep", "sept", "oct", "nov", "dec",
];

const CJK_ATTRIBUTIONS: &[&str] = &[
    "说", "說", "问", "問", "道", "答", "告诉", "告訴", "回答", "喊", "叫", "表示", "强调",
    "強調", "解释", "解釋", "写", "寫", "言", "聞", "聞い",
];

const NON_ATTRIBUTION_WORDS: &[&str] = &[
    "知道", "道路", "味道", "道具", "道理", "街道", "频道", "轨道", "难道", "道歉", "道别",
    "道別", "报道", "铁道", "车道", "跑道", "下水道", "问题", "答案", "小说", "说明", "语言",
    "新闻", "新聞", "方言", "谎言", "名言", "留言", "写完", "写作", "写信", "叫做",
];

const KOREAN_DIRECT_QUOTE_MARKERS: &[&str] = &[
    "라고", "이라고", "라며", "이라며", "라면", "이라면", "라는", "이라는", "하고", "하며",
    "하자", "하곤", "다고", "냐고", "자고", "다며", "냐며", "자며", "라니", "이라니", "다니",
    "대요", "래요", "재요", "냬",
];

const KOREAN_SPEECH_VERBS: &[&str] = &[
    "말했", "말하", "말한", "말합", "말이다", "말이야", "물었", "묻자", "묻는", "묻길", "대답했",
    "대답하", "대답한", "답했", "답하", "외쳤", "외치", "소리쳤", "소리치", "중얼", "속삭",
    "생각했", "되뇌", "이야기했", "전했", "전하", "선언", "주장", "덧붙", "강조했", "물어",
    "여쭤", "인사했", "그랬",
];

const THAI_ABBREVIATIONS: &[&str] = &[
    "ดร", "นพ", "พญ", "รศ", "ผศ", "รพ", "ภก", "ทพ", "สพ", "กทม", "ตจว", "ปณ", "สธ", "ศธ",
    "สจล", "มศว", "จฬ", "มธ", "รพช", "รพศ", "กม", "ชม", "ซม", "มม", "มล",
];

const THAI_SUFFIX_ABBREVIATIONS: &[&str] = &[
    "ดร", "นพ", "พญ", "รศ", "ผศ", "รพ", "ภก", "ทพ", "สพ", "กทม", "ตจว", "ปณ", "สธ", "ศธ",
    "สจล", "มศว", "จฬ", "มธ", "รพช", "รพศ", "กม", "ซม", "มม", "มล",
];

const THAI_VOWEL_MONTH_STEMS: &[&str] = &["มี", "เม", "มิ"];

const THAI_SPEECH_VERBS: &[&str] = &[
    "พูด", "กล่าว", "ตอบ", "ถาม", "บอก", "ร้อง", "ตะโกน", "กระซิบ", "เสริม", "ทัก", "อุทาน",
];

fn is_thai_quote_opener(c: u16) -> bool {
    matches!(c, 0x201C | 0x2018 | 0x0022 | 0x00AB | 0x300C | 0x300E)
}

// ── UTF-16 helpers ───────────────────────────────────────────────────────

/// Kotlin `Char.isWhitespace()` (Java isWhitespace OR isSpaceChar): all
/// Unicode space separators plus \t\n\u000B\f\r and U+001C..U+001F, but not
/// U+0085 (which Rust's White_Space includes).
fn is_ws(c: u16) -> bool {
    if matches!(c, 0x1C..=0x1F) {
        return true;
    }
    if c == 0x85 {
        return false;
    }
    char::from_u32(c as u32).is_some_and(|ch| ch.is_whitespace())
}

/// Kotlin `Char.isDigit()` (Unicode Nd). BMP ranges cover every decimal
/// digit block, including ASCII, full-width, Arabic-Indic and Thai digits.
fn is_digit(c: u16) -> bool {
    matches!(
        c,
        0x0030..=0x0039
            | 0x0660..=0x0669
            | 0x06F0..=0x06F9
            | 0x07C0..=0x07C9
            | 0x0966..=0x096F
            | 0x09E6..=0x09EF
            | 0x0A66..=0x0A6F
            | 0x0AE6..=0x0AEF
            | 0x0B66..=0x0B6F
            | 0x0BE6..=0x0BEF
            | 0x0C66..=0x0C6F
            | 0x0CE6..=0x0CEF
            | 0x0D66..=0x0D6F
            | 0x0DE6..=0x0DEF
            | 0x0E50..=0x0E59
            | 0x0ED0..=0x0ED9
            | 0x0F20..=0x0F29
            | 0x1040..=0x1049
            | 0x1090..=0x1099
            | 0x17E0..=0x17E9
            | 0x1810..=0x1819
            | 0x1946..=0x194F
            | 0x19D0..=0x19D9
            | 0x1A80..=0x1A89
            | 0x1A90..=0x1A99
            | 0x1B50..=0x1B59
            | 0x1BB0..=0x1BB9
            | 0x1C40..=0x1C49
            | 0x1C50..=0x1C59
            | 0xA620..=0xA629
            | 0xA8D0..=0xA8D9
            | 0xA900..=0xA909
            | 0xA9D0..=0xA9D9
            | 0xA9F0..=0xA9F9
            | 0xAA50..=0xAA59
            | 0xABF0..=0xABF9
            | 0xFF10..=0xFF19
    )
}

/// Combining marks (Unicode Mn/Mc/Me, BMP subset). Rust's `is_alphabetic`
/// includes Other_Alphabetic marks such as Thai vowel/tone signs, whereas
/// Kotlin/Java `Char.isLetter()` only accepts L* letters; exclude marks so
/// `is_letter` matches `Character.isLetter` for our scripts.
fn is_combining_mark(c: u16) -> bool {
    matches!(
        c,
        0x0300..=0x036F
            | 0x0483..=0x0489
            | 0x0591..=0x05BD
            | 0x05BF
            | 0x05C1..=0x05C2
            | 0x05C4..=0x05C5
            | 0x05C7
            | 0x0610..=0x061A
            | 0x064B..=0x065F
            | 0x0670
            | 0x06D6..=0x06DC
            | 0x06DF..=0x06E4
            | 0x06E7..=0x06E8
            | 0x06EA..=0x06ED
            | 0x0711
            | 0x0730..=0x074A
            | 0x07A6..=0x07B0
            | 0x07EB..=0x07F3
            | 0x0816..=0x0819
            | 0x081B..=0x0823
            | 0x0825..=0x0827
            | 0x0829..=0x082D
            | 0x0859..=0x085B
            | 0x08D3..=0x08E1
            | 0x08E3..=0x0902
            | 0x093A
            | 0x093C
            | 0x0941..=0x0948
            | 0x094D
            | 0x0951..=0x0957
            | 0x0962..=0x0963
            | 0x0981
            | 0x09BC
            | 0x09C1..=0x09C4
            | 0x09CD
            | 0x09E2..=0x09E3
            | 0x0A01..=0x0A02
            | 0x0A3C
            | 0x0A41..=0x0A42
            | 0x0A47..=0x0A48
            | 0x0A4B..=0x0A4D
            | 0x0A51
            | 0x0A70..=0x0A71
            | 0x0A75
            | 0x0A81..=0x0A82
            | 0x0ABC
            | 0x0AC1..=0x0AC5
            | 0x0AC7..=0x0AC8
            | 0x0ACD
            | 0x0AE2..=0x0AE3
            | 0x0B01
            | 0x0B3C
            | 0x0B3F
            | 0x0B41..=0x0B44
            | 0x0B4D
            | 0x0B56
            | 0x0B62..=0x0B63
            | 0x0B82
            | 0x0BC0
            | 0x0BCD
            | 0x0C00
            | 0x0C04
            | 0x0C3E..=0x0C40
            | 0x0C46..=0x0C48
            | 0x0C4A..=0x0C4D
            | 0x0C55..=0x0C56
            | 0x0C62..=0x0C63
            | 0x0C81
            | 0x0CBC
            | 0x0CBF
            | 0x0CC6
            | 0x0CCC..=0x0CCD
            | 0x0CE2..=0x0CE3
            | 0x0D00..=0x0D01
            | 0x0D3B..=0x0D3C
            | 0x0D41..=0x0D44
            | 0x0D4D
            | 0x0D62..=0x0D63
            | 0x0DCA
            | 0x0DD2..=0x0DD4
            | 0x0DD6
            | 0x0E31
            | 0x0E34..=0x0E3A
            | 0x0E47..=0x0E4E
            | 0x0EB1
            | 0x0EB4..=0x0EBC
            | 0x0EC8..=0x0ECD
            | 0x0F18..=0x0F19
            | 0x0F35
            | 0x0F37
            | 0x0F39
            | 0x0F71..=0x0F7E
            | 0x0F80..=0x0F84
            | 0x0F86..=0x0F87
            | 0x0F8D..=0x0F97
            | 0x0F99..=0x0FBC
            | 0x0FC6
            | 0x102D..=0x1030
            | 0x1032..=0x1037
            | 0x1039..=0x103A
            | 0x103D..=0x103E
            | 0x1058..=0x1059
            | 0x105E..=0x1060
            | 0x1071..=0x1074
            | 0x1082
            | 0x1085..=0x1086
            | 0x108D
            | 0x109D
            | 0x135D..=0x135F
            | 0x1712..=0x1714
            | 0x1732..=0x1734
            | 0x1752..=0x1753
            | 0x1772..=0x1773
            | 0x17B4..=0x17B5
            | 0x17B7..=0x17BD
            | 0x17C6
            | 0x17C9..=0x17D3
            | 0x17DD
            | 0x180B..=0x180D
            | 0x1885..=0x1886
            | 0x18A9
            | 0x1920..=0x1922
            | 0x1927..=0x1928
            | 0x1932
            | 0x1939..=0x193B
            | 0x1A17..=0x1A18
            | 0x1A1B
            | 0x1A56
            | 0x1A58..=0x1A5E
            | 0x1A60
            | 0x1A62
            | 0x1A65..=0x1A6C
            | 0x1A73..=0x1A7C
            | 0x1A7F
            | 0x1AB0..=0x1ABE
            | 0x1B00..=0x1B03
            | 0x1B34
            | 0x1B36..=0x1B3A
            | 0x1B3C
            | 0x1B42
            | 0x1B6B..=0x1B73
            | 0x1B80..=0x1B81
            | 0x1BA2..=0x1BA5
            | 0x1BA8..=0x1BA9
            | 0x1BAB..=0x1BAD
            | 0x1BE6
            | 0x1BE8..=0x1BE9
            | 0x1BED
            | 0x1BEF..=0x1BF1
            | 0x1C2C..=0x1C33
            | 0x1C36..=0x1C37
            | 0x1CD0..=0x1CD2
            | 0x1CD4..=0x1CE0
            | 0x1CE2..=0x1CE8
            | 0x1CED
            | 0x1CF4
            | 0x1CF8..=0x1CF9
            | 0x1DC0..=0x1DF5
            | 0x1DFB..=0x1DFF
            | 0x20D0..=0x20F0
            | 0x2CEF..=0x2CF1
            | 0x2D7F
            | 0x2DE0..=0x2DFF
            | 0x302A..=0x302D
            | 0x3099..=0x309A
            | 0xA66F
            | 0xA674..=0xA67D
            | 0xA69E..=0xA69F
            | 0xA6F0..=0xA6F1
            | 0xA802
            | 0xA806
            | 0xA80B
            | 0xA825..=0xA826
            | 0xA8C4..=0xA8C5
            | 0xA8E0..=0xA8F1
            | 0xA926..=0xA92D
            | 0xA947..=0xA951
            | 0xA980..=0xA982
            | 0xA9B3
            | 0xA9B6..=0xA9B9
            | 0xA9BC
            | 0xA9E5
            | 0xAA29..=0xAA2E
            | 0xAA31..=0xAA32
            | 0xAA35..=0xAA36
            | 0xAA43
            | 0xAA4C
            | 0xAA7C
            | 0xAAB0
            | 0xAAB2..=0xAAB4
            | 0xAAB7..=0xAAB8
            | 0xAABE..=0xAABF
            | 0xAAC1
            | 0xAAEC..=0xAAED
            | 0xAAF6
            | 0xABE5
            | 0xABE8
            | 0xABED
            | 0xFB1E
            | 0xFE00..=0xFE0F
            | 0xFE20..=0xFE2F
    )
}

fn is_letter(c: u16) -> bool {
    !is_combining_mark(c) && char::from_u32(c as u32).is_some_and(|ch| ch.is_alphabetic())
}

fn is_letter_or_digit(c: u16) -> bool {
    is_letter(c) || is_digit(c)
}

fn is_upper(c: u16) -> bool {
    char::from_u32(c as u32).is_some_and(|ch| ch.is_uppercase())
}

fn in_chars(c: u16, set: &str) -> bool {
    set.chars().any(|x| x as u32 == c as u32)
}

fn is_hangul_word_char(c: u16) -> bool {
    matches!(c, 0xAC00..=0xD7A3 | 0x1100..=0x11FF | 0x3130..=0x318F)
}

fn is_cjk_word_char(c: u16) -> bool {
    matches!(
        c,
        0x3040..=0x30FF
            | 0x3400..=0x4DBF
            | 0x4E00..=0x9FFF
            | 0xF900..=0xFAFF
            | 0xAC00..=0xD7A3
            | 0x1100..=0x11FF
            | 0x3130..=0x318F
    )
}

fn is_thai_char(c: u16) -> bool {
    (0x0E00..=0x0E7F).contains(&c)
}

fn is_thai_consonant(c: u16) -> bool {
    (0x0E01..=0x0E2E).contains(&c)
}

fn is_thai_combining_mark(c: u16) -> bool {
    matches!(c, 0x0E31 | 0x0E34..=0x0E3A | 0x0E47..=0x0E4E)
}

fn is_thai_word_char(c: u16) -> bool {
    is_thai_char(c) && (is_letter_or_digit(c) || is_thai_combining_mark(c))
}

fn is_url_char(c: u16) -> bool {
    matches!(c as u32, 0x61..=0x7A | 0x41..=0x5A | 0x30..=0x39)
        || in_chars(c, "._~:/?#[]@!$&'()*+,;=%-")
}

fn pair_closer(c: u16) -> Option<u16> {
    match c {
        0x300C => Some(0x300D), // 「」
        0x300E => Some(0x300F), // 『』
        0xFF08 => Some(0xFF09), // （）
        0x0028 => Some(0x0029), // ()
        0x3010 => Some(0x3011), // 【】
        0x005B => Some(0x005D), // []
        0x3008 => Some(0x3009), // 〈〉
        0x300A => Some(0x300B), // 《》
        0x3014 => Some(0x3015), // 〔〕
        0xFF3B => Some(0xFF3D), // ［］
        0xFF5B => Some(0xFF5D), // ｛｝
        0x007B => Some(0x007D), // {}
        0x201C => Some(0x201D), // “”
        0x2018 => Some(0x2019), // ‘’
        0x0022 => Some(0x0022), // ""
        0x00AB => Some(0x00BB), // «»
        _ => None,
    }
}

fn quote_opener_for_closer(c: u16) -> Option<u16> {
    match c {
        0x300D => Some(0x300C),
        0x300F => Some(0x300E),
        0xFF09 => Some(0xFF08),
        0x0029 => Some(0x0028),
        0x3011 => Some(0x3010),
        0x005D => Some(0x005B),
        0x3009 => Some(0x3008),
        0x300B => Some(0x300A),
        0x3015 => Some(0x3014),
        0xFF3D => Some(0xFF3B),
        0xFF5D => Some(0xFF5B),
        0x007D => Some(0x007B),
        0x201D => Some(0x201C),
        0x2019 => Some(0x2018),
        0x00BB => Some(0x00AB),
        0x0022 => Some(0x0022),
        _ => None,
    }
}

fn char_count_units(s: &str) -> usize {
    s.chars().map(|c| c.len_utf16()).sum()
}

fn starts_with_str(units: &[u16], pos: usize, s: &str) -> bool {
    let mut i = pos;
    for ch in s.chars() {
        let mut buf = [0u16; 2];
        let enc = ch.encode_utf16(&mut buf);
        if i + enc.len() > units.len() {
            return false;
        }
        for (k, u) in enc.iter().enumerate() {
            if units[i + k] != *u {
                return false;
            }
        }
        i += enc.len();
    }
    true
}

fn slice_eq_str(units: &[u16], s: &str) -> bool {
    if units.len() != char_count_units(s) {
        return false;
    }
    starts_with_str(units, 0, s)
}

fn ends_with_str(units: &[u16], s: &str) -> bool {
    let n = char_count_units(s);
    if n > units.len() {
        return false;
    }
    starts_with_str(units, units.len() - n, s)
}

fn contains_str(units: &[u16], s: &str) -> bool {
    let n = char_count_units(s);
    if n == 0 {
        return true;
    }
    if n > units.len() {
        return false;
    }
    for i in 0..=(units.len() - n) {
        if starts_with_str(units, i, s) {
            return true;
        }
    }
    false
}

fn ascii_lower(c: u16) -> u16 {
    if (b'A' as u16..=b'Z' as u16).contains(&c) {
        c + 32
    } else {
        c
    }
}

fn find_ascii_ci(hay: &[u16], needle: &str) -> Option<usize> {
    let nb: Vec<u8> = needle.bytes().collect();
    if nb.len() > hay.len() {
        return None;
    }
    for i in 0..=(hay.len() - nb.len()) {
        if nb
            .iter()
            .enumerate()
            .all(|(k, &b)| ascii_lower(hay[i + k]) == b as u16)
        {
            return Some(i);
        }
    }
    None
}

fn matches_abbrev(word: &[u16]) -> bool {
    if word.is_empty() {
        return false;
    }
    let mut lower = String::with_capacity(word.len());
    for &u in word {
        if u > 127 {
            return false;
        }
        lower.push((u as u8).to_ascii_lowercase() as char);
    }
    ABBREVIATIONS.contains(&lower.as_str())
}

// ── Inline small stack (no heap allocation until > N nesting) ────────────

struct InlineStack<T: Copy, const N: usize> {
    inline: [Option<T>; N],
    spill: Vec<T>,
    count: usize,
}

impl<T: Copy, const N: usize> InlineStack<T, N> {
    fn new() -> Self {
        Self {
            inline: [None; N],
            spill: Vec::new(),
            count: 0,
        }
    }
    fn is_empty(&self) -> bool {
        self.count == 0
    }
    fn len(&self) -> usize {
        self.count
    }
    fn push(&mut self, value: T) {
        if self.count < N {
            self.inline[self.count] = Some(value);
        } else {
            self.spill.push(value);
        }
        self.count += 1;
    }
    fn pop(&mut self) -> Option<T> {
        if self.count == 0 {
            return None;
        }
        self.count -= 1;
        if self.count < N {
            self.inline[self.count].take()
        } else {
            self.spill.pop()
        }
    }
    fn last(&self) -> Option<&T> {
        if self.count == 0 {
            None
        } else if self.count <= N {
            self.inline[self.count - 1].as_ref()
        } else {
            self.spill.last()
        }
    }
    fn first(&self) -> Option<&T> {
        if self.count == 0 {
            None
        } else {
            self.inline[0].as_ref()
        }
    }
    fn get(&self, index: usize) -> Option<&T> {
        if index >= self.count {
            None
        } else if index < N {
            self.inline[index].as_ref()
        } else {
            self.spill.get(index - N)
        }
    }
    fn clear(&mut self) {
        let inline_count = self.count.min(N);
        for i in 0..inline_count {
            self.inline[i] = None;
        }
        self.spill.clear();
        self.count = 0;
    }
}

// ── Shared predicates ────────────────────────────────────────────────────

/// Chinese/Japanese reporting clause detection. Equivalent to masking every
/// occurrence of NON_ATTRIBUTION_WORDS with `□` and then searching for an
/// attribution marker: an attribution occurrence counts only when it does
/// not overlap any masked word occurrence.
fn contains_cjk_attribution(units: &[u16]) -> bool {
    if units.is_empty() {
        return false;
    }
    for attr in CJK_ATTRIBUTIONS {
        let alen = char_count_units(attr);
        if alen == 0 || alen > units.len() {
            continue;
        }
        for pos in 0..=(units.len() - alen) {
            if !starts_with_str(units, pos, attr) {
                continue;
            }
            let a_end = pos + alen;
            let mut masked = false;
            'mask: for word in NON_ATTRIBUTION_WORDS {
                let wlen = char_count_units(word);
                if wlen == 0 || wlen > units.len() {
                    continue;
                }
                for q in 0..=(units.len() - wlen) {
                    if !starts_with_str(units, q, word) {
                        continue;
                    }
                    let w_end = q + wlen;
                    if pos < w_end && q < a_end {
                        masked = true;
                        break 'mask;
                    }
                }
            }
            if !masked {
                return true;
            }
        }
    }
    false
}

fn is_korean_attribution(units: &[u16]) -> bool {
    let mut start = 0;
    while start < units.len() && is_ws(units[start]) {
        start += 1;
    }
    let clause = &units[start..];
    if clause.is_empty() {
        return false;
    }
    for marker in KOREAN_DIRECT_QUOTE_MARKERS {
        if starts_with_str(clause, 0, marker) {
            return true;
        }
    }
    for verb in KOREAN_SPEECH_VERBS {
        if contains_str(clause, verb) {
            return true;
        }
    }
    false
}

// ── URL / email / domain token detection ─────────────────────────────────

fn find_email(token: &[u16]) -> Option<(usize, usize)> {
    let n = token.len();
    let is_local = |c: u16| {
        matches!(c as u32, 0x41..=0x5A | 0x61..=0x7A | 0x30..=0x39)
            || in_chars(c, "._%+-")
    };
    let is_domain = |c: u16| {
        matches!(c as u32, 0x41..=0x5A | 0x61..=0x7A | 0x30..=0x39)
            || c == b'.' as u16
            || c == b'-' as u16
    };
    let is_alpha = |c: u16| matches!(c as u32, 0x41..=0x5A | 0x61..=0x7A);
    let mut s = 0;
    while s < n {
        if !is_local(token[s]) {
            s += 1;
            continue;
        }
        let mut local_end = s;
        while local_end < n && is_local(token[local_end]) {
            local_end += 1;
        }
        if local_end > s && local_end < n && token[local_end] == b'@' as u16 {
            let ds = local_end + 1;
            let mut de = ds;
            while de < n && is_domain(token[de]) {
                de += 1;
            }
            // Greedy [A-Za-z0-9.-]+ then \. then [A-Za-z]{2,}: choose the
            // rightmost dot inside the domain run that has at least two
            // letters immediately after it.
            let mut chosen: Option<usize> = None;
            let mut dot = ds + 1;
            while dot < de {
                if token[dot] == b'.' as u16 {
                    let mut l = dot + 1;
                    while l < n && is_alpha(token[l]) {
                        l += 1;
                    }
                    if l - (dot + 1) >= 2 {
                        chosen = Some(l);
                    }
                }
                dot += 1;
            }
            if let Some(end) = chosen {
                return Some((s, end));
            }
        }
        s += 1;
    }
    None
}

fn find_domain(token: &[u16]) -> Option<(usize, usize)> {
    let n = token.len();
    let is_alnum = |c: u16| matches!(c as u32, 0x41..=0x5A | 0x61..=0x7A | 0x30..=0x39);
    let is_label_char = |c: u16| is_alnum(c) || c == b'-' as u16;
    let is_alpha = |c: u16| matches!(c as u32, 0x41..=0x5A | 0x61..=0x7A);
    for s in 0..n {
        if !is_alnum(token[s]) {
            continue;
        }
        // Parse greedy label+dot pairs; remember the position after each
        // completed pair so the TLD can backtrack over pairs.
        let mut pair_ends = [0usize; 16];
        let mut pairs = 0usize;
        let mut pos = s;
        while pos < n && is_alnum(token[pos]) {
            let mut p = pos;
            while p < n && is_label_char(token[p]) {
                p += 1;
            }
            if !is_alnum(token[p - 1]) {
                break;
            }
            if p < n && token[p] == b'.' as u16 {
                if pairs < pair_ends.len() {
                    pair_ends[pairs] = p + 1;
                }
                pairs += 1;
                pos = p + 1;
            } else {
                break;
            }
        }
        let max_pairs = pairs.min(pair_ends.len());
        for k in (1..=max_pairs).rev() {
            let pos = pair_ends[k - 1];
            if pos >= n || !is_alpha(token[pos]) {
                continue;
            }
            let mut q = pos;
            while q < n && is_alpha(token[q]) {
                q += 1;
            }
            if q - pos >= 2 {
                let mut end = q;
                if q < n && in_chars(token[q], "/?#:") {
                    end = n;
                }
                return Some((s, end));
            }
        }
    }
    None
}

fn is_inside_url_token(text: &[u16], index: usize, limit: usize) -> bool {
    if index >= text.len() || !is_url_char(text[index]) {
        return false;
    }
    let mut start = index;
    while start > 0 && is_url_char(text[start - 1]) {
        start -= 1;
    }
    let mut end = index + 1;
    while end < limit && is_url_char(text[end]) {
        end += 1;
    }
    let mut trimmed_end = end;
    while trimmed_end > start && in_chars(text[trimmed_end - 1], ".,;:!?") {
        trimmed_end -= 1;
    }
    if index >= trimmed_end {
        return false;
    }
    let token = &text[start..trimmed_end];
    let rel = index - start;
    // Token is ASCII-only (is_url_char), so contains/indexOf are ASCII.
    // Kotlin checks https:// before http:// case-insensitively.
    let scheme_start = if find_ascii_ci(token, "https://").is_some() {
        find_ascii_ci(token, "https://")
    } else if find_ascii_ci(token, "http://").is_some() {
        find_ascii_ci(token, "http://")
    } else {
        None
    };
    if let Some(scheme) = scheme_start {
        return rel > scheme;
    }
    if let Some(www) = find_ascii_ci(token, "www.") {
        return rel > www;
    }
    if token.contains(&(b'@' as u16)) {
        let Some((email_start, email_end)) = find_email(token) else {
            return false;
        };
        if rel >= email_start && rel < email_end {
            return true;
        }
        if email_end < token.len() && in_chars(token[email_end], "/?#:") {
            return rel >= email_end;
        }
        return false;
    }
    if let Some((ds, de)) = find_domain(token) {
        if rel >= ds && rel < de {
            return true;
        }
    }
    false
}

// ── SentenceBoundaries scanner ───────────────────────────────────────────

fn has_non_whitespace(text: &[u16], from: usize, to: usize) -> bool {
    let end = to.min(text.len());
    let mut i = from.min(end);
    while i < end {
        if !is_ws(text[i]) {
            return true;
        }
        i += 1;
    }
    false
}

fn next_non_space(text: &[u16], from: usize, limit: usize) -> Option<usize> {
    let mut i = from;
    while i < limit && is_ws(text[i]) {
        i += 1;
    }
    if i < limit {
        Some(i)
    } else {
        None
    }
}

fn has_closer_ahead(text: &[u16], from: usize, closer: u16, limit: usize) -> bool {
    let mut i = from + 1;
    while i < limit {
        if text[i] == closer {
            return true;
        }
        i += 1;
    }
    false
}

fn has_thai_before(text: &[u16], dot_index: usize) -> bool {
    if dot_index == 0 {
        return false;
    }
    let mut i = dot_index as isize - 1;
    while i >= 0 {
        let ch = text[i as usize];
        if is_ws(ch) || in_chars(ch, CLOSERS) || in_chars(ch, OPENERS) {
            i -= 1;
            continue;
        }
        return is_thai_word_char(ch);
    }
    false
}

fn is_thai_abbreviation(text: &[u16], dot_index: usize, limit: usize) -> bool {
    let mut start = dot_index;
    while start > 0 && is_thai_char(text[start - 1]) {
        start -= 1;
    }
    if start == dot_index {
        return false;
    }
    let token = &text[start..dot_index];
    if token.iter().all(|&c| is_thai_consonant(c)) {
        if token.len() == 1 {
            return true;
        }
        for abbr in THAI_ABBREVIATIONS {
            if slice_eq_str(token, abbr) {
                if abbr != &"ชม"
                    || dot_index + 1 >= limit
                    || !is_thai_word_char(text[dot_index + 1])
                {
                    return true;
                }
            }
        }
    }
    for abbr in THAI_SUFFIX_ABBREVIATIONS {
        if ends_with_str(token, abbr) {
            return true;
        }
    }
    if dot_index + 2 < limit
        && is_thai_consonant(text[dot_index + 1])
        && text[dot_index + 2] == '.' as u16
    {
        return true;
    }
    if dot_index + 1 < limit
        && is_digit(text[dot_index + 1])
        && is_thai_consonant(*token.last().unwrap())
    {
        return true;
    }
    if dot_index + 1 < limit
        && is_thai_consonant(text[dot_index + 1])
        && dot_index + 2 < limit
        && text[dot_index + 2] == '.' as u16
    {
        for stem in THAI_VOWEL_MONTH_STEMS {
            if ends_with_str(token, stem) {
                return true;
            }
        }
    }
    false
}

fn is_latin_period_boundary(text: &[u16], index: usize, limit: usize) -> bool {
    if is_inside_url_token(text, index, limit) {
        return false;
    }
    let next_index = index + 1;
    if next_index >= limit {
        return true;
    }
    let next = text[next_index];
    if next == '.' as u16 {
        return false;
    }
    let prev = if index > 0 { text[index - 1] } else { b' ' as u16 };
    if is_digit(prev) && is_digit(next) {
        return false;
    }
    if prev == '.' as u16 {
        return is_ws(next)
            || in_chars(next, CLOSERS)
            || in_chars(next, TERMINALS);
    }
    let prev_thai = is_thai_word_char(prev);
    let next_thai = is_thai_word_char(next);
    let korean_context = is_hangul_word_char(prev) || is_hangul_word_char(next);
    let thai_context = prev_thai || next_thai || has_thai_before(text, index);
    if is_thai_combining_mark(next) {
        return false;
    }
    if is_letter_or_digit(prev)
        && is_letter_or_digit(next)
        && !prev_thai
        && !next_thai
        && !korean_context
    {
        return false;
    }
    if !(is_ws(next)
        || in_chars(next, CLOSERS)
        || in_chars(next, TERMINALS)
        || thai_context
        || korean_context)
    {
        return false;
    }
    if thai_context && is_thai_abbreviation(text, index, limit) {
        return false;
    }
    let mut word_start = index as isize - 1;
    while word_start >= 0 {
        let ch = text[word_start as usize];
        if is_letter(ch) || ch == '.' as u16 {
            word_start -= 1;
        } else {
            break;
        }
    }
    let raw_start = (word_start + 1) as usize;
    let raw_word = &text[raw_start..index];
    if raw_word.len() == 1 && is_upper(raw_word[0]) {
        return false;
    }
    if matches_abbrev(raw_word) {
        return false;
    }
    true
}

fn is_terminal_at(text: &[u16], index: usize, limit: usize, ellipsis_as_boundary: bool) -> bool {
    let c = text[index];
    if in_chars(c, TERMINALS) {
        if c == 0xFF0E
            && index > 0
            && index + 1 < limit
            && is_digit(text[index - 1])
            && is_digit(text[index + 1])
        {
            return false;
        }
        return !is_inside_url_token(text, index, limit);
    }
    if ellipsis_as_boundary && c == 0x2026 {
        return true;
    }
    if c == '.' as u16 {
        return is_latin_period_boundary(text, index, limit);
    }
    false
}

fn contains_terminal(
    text: &[u16],
    from: usize,
    to: usize,
    limit: usize,
    ellipsis_as_boundary: bool,
) -> bool {
    let mut i = from;
    let end = to.min(limit);
    while i < end {
        if is_terminal_at(text, i, limit, ellipsis_as_boundary) {
            return true;
        }
        i += 1;
    }
    false
}

fn is_blank_between(text: &[u16], from: usize, to: usize) -> bool {
    let mut i = from;
    while i < to {
        if !is_ws(text[i]) {
            return false;
        }
        i += 1;
    }
    true
}

fn clause_after(text: &[u16], from: usize, limit: usize, stop_at_ascii_period: bool) -> &[u16] {
    let mut end = from;
    while end < limit {
        let ch = text[end];
        if ch == '\n' as u16 || ch == '\r' as u16 || in_chars(ch, TERMINALS) {
            break;
        }
        if stop_at_ascii_period && ch == '.' as u16 {
            break;
        }
        end += 1;
    }
    &text[from..end]
}

fn find_quote_start(text: &[u16], from: usize, before: usize) -> isize {
    if before == 0 || before > text.len() {
        return -1;
    }
    let close_index = before - 1;
    let close_char = text[close_index];
    let Some(open_char) = quote_opener_for_closer(close_char) else {
        return -1;
    };
    let mut depth = 1i32;
    let mut i = close_index as isize - 1;
    while i >= from as isize && i >= 0 {
        let ch = text[i as usize];
        if ch == close_char && open_char != close_char {
            depth += 1;
        } else if ch == open_char {
            depth -= 1;
            if depth == 0 {
                return i;
            }
        }
        i -= 1;
    }
    -1
}

fn continues_after_thai_quote(text: &[u16], next_index: usize, limit: usize) -> bool {
    let mut end = next_index;
    let cap = limit.min(next_index + 48);
    while end < cap {
        let ch = text[end];
        if ch == '\n' as u16
            || ch == '\r' as u16
            || in_chars(ch, TERMINALS)
            || ch == '.' as u16
            || ch == 0x2026
            || ch == 0x2025
        {
            break;
        }
        end += 1;
    }
    let mut after_start = next_index;
    while after_start < end && is_ws(text[after_start]) {
        after_start += 1;
    }
    let after = &text[after_start..end];
    if after.is_empty() {
        return false;
    }
    if starts_with_str(after, 0, "ว่า") {
        return true;
    }
    for verb in THAI_SPEECH_VERBS {
        if contains_str(after, verb) {
            return true;
        }
    }
    false
}

fn continues_after_embedded_quote(
    text: &[u16],
    next_index: usize,
    segment_start: usize,
    close_end: usize,
    limit: usize,
) -> bool {
    let c = text[next_index];
    if in_chars(c, TERMINALS) || c == '.' as u16 || in_chars(c, CLOSERS) {
        return true;
    }
    if in_chars(c, QUOTE_CONTINUATION) {
        return true;
    }
    if (b'a' as u16..=b'z' as u16).contains(&c) {
        return true;
    }
    let quote_start = find_quote_start(text, segment_start, close_end);
    let quote_opener = if quote_start >= 0 {
        Some(text[quote_start as usize])
    } else {
        None
    };
    if is_thai_word_char(c) {
        if let Some(opener) = quote_opener {
            if is_thai_quote_opener(opener) {
                return continues_after_thai_quote(text, next_index, limit);
            }
        }
        return false;
    }
    if is_hangul_word_char(c) {
        if quote_start < 0 {
            return false;
        }
        if !is_blank_between(text, segment_start, quote_start as usize) {
            return true;
        }
        let after = clause_after(text, next_index, limit, true);
        return is_korean_attribution(after);
    }
    if quote_start >= 0 {
        let opened_at_start = is_blank_between(text, segment_start, quote_start as usize);
        let opener = quote_opener.unwrap();
        let cjk_quote = matches!(opener, 0x201C | 0x2018 | 0x300C | 0x300E | 0x0022);
        if cjk_quote {
            let mid_keep = opener == 0x201C
                || opener == 0x2018
                || (opener == 0x0022 && is_cjk_word_char(c));
            if !opened_at_start && mid_keep {
                return true;
            }
            let after = clause_after(text, next_index, limit, true);
            if contains_cjk_attribution(after) {
                return true;
            }
        }
    }
    false
}

fn compute_ends_units(
    text: &[u16],
    start: i32,
    end: i32,
    break_on_newline: bool,
    ellipsis_as_boundary: bool,
) -> Vec<i32> {
    let len = text.len();
    let s = start.clamp(0, len as i32) as usize;
    let limit = end.clamp(s as i32, len as i32) as usize;
    let mut out: Vec<i32> = Vec::new();
    if s >= limit {
        return out;
    }
    let mut stack: InlineStack<u16, 32> = InlineStack::new();
    let mut segment_start = s;
    let mut i = s;
    let add_end = |out: &mut Vec<i32>, at: usize| {
        if at > s && (out.is_empty() || *out.last().unwrap() != at as i32) {
            out.push(at as i32);
        }
    };
    while i < limit {
        let c = text[i];
        if break_on_newline && (c == '\n' as u16 || c == '\r' as u16) {
            if has_non_whitespace(text, segment_start, i) {
                add_end(&mut out, i);
            }
            if c == '\r' as u16 && i + 1 < limit && text[i + 1] == '\n' as u16 {
                i += 1;
            }
            i += 1;
            segment_start = i;
            stack.clear();
            continue;
        }
        if !stack.is_empty() && c == *stack.last().unwrap() {
            stack.pop();
            i += 1;
            if stack.is_empty()
                && contains_terminal(text, segment_start, i, limit, ellipsis_as_boundary)
            {
                let next = next_non_space(text, i, limit);
                let split_here = match next {
                    None => true,
                    Some(n) => {
                        in_chars(text[n], OPENERS)
                            || !continues_after_embedded_quote(text, n, segment_start, i, limit)
                    }
                };
                if split_here {
                    add_end(&mut out, i);
                    segment_start = i;
                }
            }
            continue;
        }
        if let Some(closer) = pair_closer(c) {
            if has_closer_ahead(text, i, closer, limit) {
                stack.push(closer);
                i += 1;
                continue;
            }
        }
        if !is_terminal_at(text, i, limit, ellipsis_as_boundary) {
            i += 1;
            continue;
        }
        if !stack.is_empty() {
            i += 1;
            continue;
        }
        let mut e = i + 1;
        while e < limit
            && (in_chars(text[e], TERMINALS)
                || text[e] == '.' as u16
                || text[e] == 0x2025
                || (ellipsis_as_boundary && text[e] == 0x2026))
        {
            e += 1;
        }
        while e < limit && in_chars(text[e], CLOSERS) {
            e += 1;
        }
        add_end(&mut out, e);
        segment_start = e;
        i = e;
    }
    out
}

/// `SentenceBoundaries.ends` on UTF-16 offsets.
pub fn sentence_ends(
    text: &str,
    start: i32,
    end: i32,
    break_on_newline: bool,
    ellipsis_as_boundary: bool,
) -> Vec<i32> {
    let units: Vec<u16> = text.encode_utf16().collect();
    compute_ends_units(&units, start, end, break_on_newline, ellipsis_as_boundary)
}

/// `SentenceBoundaries.ends` for an already UTF-16-encoded buffer (used by
/// the JNI layer, which reads the Java String's UTF-16 code units directly).
pub fn sentence_ends_units(
    units: &[u16],
    start: i32,
    end: i32,
    break_on_newline: bool,
    ellipsis_as_boundary: bool,
) -> Vec<i32> {
    compute_ends_units(units, start, end, break_on_newline, ellipsis_as_boundary)
}

fn compute_ranges_units(
    text: &[u16],
    start: i32,
    end: i32,
    break_on_newline: bool,
    ellipsis_as_boundary: bool,
) -> Vec<i32> {
    if text.iter().all(|&c| is_ws(c)) {
        return Vec::new();
    }
    let len = text.len();
    let s = start.clamp(0, len as i32) as usize;
    let limit = end.clamp(s as i32, len as i32) as usize;
    if s >= limit {
        return Vec::new();
    }
    let boundaries = compute_ends_units(text, s as i32, limit as i32, break_on_newline, ellipsis_as_boundary);
    let mut out: Vec<i32> = Vec::with_capacity(boundaries.len() * 2 + 2);
    let emit = |out: &mut Vec<i32>, from: usize, to: usize| {
        let mut a = from.min(len);
        let mut b = to.min(len).max(a);
        while a < b && is_ws(text[a]) {
            a += 1;
        }
        while b > a && is_ws(text[b - 1]) {
            b -= 1;
        }
        if b > a {
            out.push(a as i32);
            out.push(b as i32);
        }
    };
    let mut cursor = s;
    for b in boundaries {
        let bu = b as usize;
        if bu <= cursor {
            continue;
        }
        emit(&mut out, cursor, bu);
        cursor = bu;
    }
    emit(&mut out, cursor, limit);
    out
}

/// `SentenceBoundaries.ranges` as flat `[start, end, ...]` (end-exclusive).
pub fn sentence_ranges(
    text: &str,
    start: i32,
    end: i32,
    break_on_newline: bool,
    ellipsis_as_boundary: bool,
) -> Vec<i32> {
    let units: Vec<u16> = text.encode_utf16().collect();
    compute_ranges_units(&units, start, end, break_on_newline, ellipsis_as_boundary)
}

/// `SentenceBoundaries.ranges` for an already UTF-16-encoded buffer.
pub fn sentence_ranges_units(
    units: &[u16],
    start: i32,
    end: i32,
    break_on_newline: bool,
    ellipsis_as_boundary: bool,
) -> Vec<i32> {
    compute_ranges_units(units, start, end, break_on_newline, ellipsis_as_boundary)
}

// ── JapaneseSentenceSplitter ─────────────────────────────────────────────

const JP_TERMINATORS: &str = "。．！？!?｡";
const JP_QUOTE_BINDERS: &str = "をはがにでもへのやとよりからまでってどの、，,;；:：…‥な";
const JP_ORPHAN_CLOSERS: &str = "」』）)】〕〉》］]｝}”’";

fn jp_bracket_closer(c: u16) -> Option<u16> {
    match c {
        0x300C => Some(0x300D), // 「」
        0x300E => Some(0x300F), // 『』
        0xFF08 => Some(0xFF09), // （）
        0x0028 => Some(0x0029), // ()
        0x3010 => Some(0x3011), // 【】
        0x3014 => Some(0x3015), // 〔〕
        0x3008 => Some(0x3009), // 〈〉
        0x300A => Some(0x300B), // 《》
        0xFF3B => Some(0xFF3D), // ［］
        0x005B => Some(0x005D), // []
        0xFF5B => Some(0xFF5D), // ｛｝
        0x007B => Some(0x007D), // {}
        0x201C => Some(0x201D), // “”
        0x2018 => Some(0x2019), // ‘’
        0x0022 => Some(0x0022), // ""
        _ => None,
    }
}

#[derive(Clone, Copy)]
struct Frame {
    opener: u16,
    closer: u16,
    opened_at_start: bool,
}

fn jp_has_terminator_in_segment(text: &[u16], from: usize, to: usize) -> bool {
    let n = text.len();
    let end = to.min(n);
    let mut i = from;
    while i < end {
        let c = text[i];
        if in_chars(c, JP_TERMINATORS) {
            let decimal = c == 0xFF0E
                && i > 0
                && i + 1 < n
                && is_digit(text[i - 1])
                && is_digit(text[i + 1]);
            let url = (c == '!' as u16 || c == '?' as u16) && is_inside_url_token(text, i, n);
            if !decimal && !url {
                return true;
            }
        }
        i += 1;
    }
    false
}

fn jp_next_non_whitespace(text: &[u16], from: usize) -> Option<u16> {
    let mut i = from;
    while i < text.len() && is_ws(text[i]) {
        i += 1;
    }
    if i < text.len() {
        Some(text[i])
    } else {
        None
    }
}

fn jp_clause_end_after(text: &[u16], from: usize) -> usize {
    let mut i = from;
    while i < text.len()
        && text[i] != '\n' as u16
        && text[i] != '\r' as u16
        && !in_chars(text[i], JP_TERMINATORS)
    {
        i += 1;
    }
    i
}

fn jp_has_char_ahead(text: &[u16], from: usize, target: u16) -> bool {
    let mut i = from;
    while i < text.len() {
        if text[i] == target {
            return true;
        }
        i += 1;
    }
    false
}

/// `JapaneseSentenceSplitter.split` as flat `[start, end, ...]` slices.
pub fn sentence_slices(text: &str) -> Vec<i32> {
    let units: Vec<u16> = text.encode_utf16().collect();
    sentence_slices_units(&units)
}

/// `JapaneseSentenceSplitter.split` for an already UTF-16-encoded buffer.
pub fn sentence_slices_units(units: &[u16]) -> Vec<i32> {
    if units.is_empty() {
        return Vec::new();
    }
    let n = units.len();
    let mut out: Vec<i32> = Vec::new();
    let mut stack: InlineStack<Frame, 32> = InlineStack::new();

    let emit = |out: &mut Vec<i32>, segment_start: usize, segment_end: usize| {
        let mut s = segment_start;
        let mut e = segment_end.min(n);
        while s < e && is_ws(units[s]) {
            s += 1;
        }
        while e > s && is_ws(units[e - 1]) {
            e -= 1;
        }
        if e > s {
            out.push(s as i32);
            out.push(e as i32);
        }
    };

    let mut i = 0usize;
    let mut segment_start = 0usize;
    let mut saw_non_whitespace = false;

    while i < n {
        let c = units[i];
        if c == '\n' as u16 || c == '\r' as u16 {
            emit(&mut out, segment_start, i);
            if c == '\r' as u16 && i + 1 < n && units[i + 1] == '\n' as u16 {
                i += 1;
            }
            i += 1;
            segment_start = i;
            stack.clear();
            saw_non_whitespace = false;
            continue;
        }
        if let Some(opener_closer) = jp_bracket_closer(c) {
            if opener_closer == c
                && !stack.is_empty()
                && stack.last().unwrap().closer == c
            {
                stack.pop();
                saw_non_whitespace = true;
                i += 1;
                continue;
            }
            if !jp_has_char_ahead(&units, i + 1, opener_closer) {
                if !is_ws(c) {
                    saw_non_whitespace = true;
                }
                i += 1;
                continue;
            }
            stack.push(Frame {
                opener: c,
                closer: opener_closer,
                opened_at_start: !saw_non_whitespace,
            });
            saw_non_whitespace = true;
            i += 1;
            continue;
        }
        if !stack.is_empty() && c == stack.last().unwrap().closer {
            let frame = stack.pop().unwrap();
            if stack.is_empty() && jp_has_terminator_in_segment(&units, segment_start, i + 1) {
                let next = jp_next_non_whitespace(&units, i + 1);
                let binder = next.is_some_and(|ch| in_chars(ch, JP_QUOTE_BINDERS));
                let next_is_boundary = match next {
                    None => true,
                    Some(ch) => {
                        in_chars(ch, JP_TERMINATORS) || jp_bracket_closer(ch).is_some()
                    }
                };
                let curly = frame.opener == 0x201C || frame.opener == 0x2018;
                let keep_curly_mid = curly && !frame.opened_at_start;
                let keep_straight_mid = frame.opener == 0x0022
                    && !frame.opened_at_start
                    && next.is_some_and(is_cjk_word_char);
                let attribution = if let Some(_ch) = next {
                    if !next_is_boundary && !binder {
                        let clause_end = jp_clause_end_after(&units, i + 1);
                        contains_cjk_attribution(&units[i + 1..clause_end])
                    } else {
                        false
                    }
                } else {
                    false
                };
                let next_is_terminator = next.is_some_and(|ch| in_chars(ch, JP_TERMINATORS));
                if !next_is_terminator
                    && !keep_curly_mid
                    && !keep_straight_mid
                    && (next_is_boundary || (!binder && !attribution))
                {
                    emit(&mut out, segment_start, i + 1);
                    i += 1;
                    segment_start = i;
                    stack.clear();
                    saw_non_whitespace = false;
                    continue;
                }
            }
            saw_non_whitespace = true;
            i += 1;
            continue;
        }
        if (c == '!' as u16 || c == '?' as u16) && is_inside_url_token(&units, i, n) {
            saw_non_whitespace = true;
            i += 1;
            continue;
        }
        if c == 0xFF0E
            && i > 0
            && i + 1 < n
            && is_digit(units[i - 1])
            && is_digit(units[i + 1])
        {
            saw_non_whitespace = true;
            i += 1;
            continue;
        }
        if !in_chars(c, JP_TERMINATORS) {
            if !is_ws(c) {
                saw_non_whitespace = true;
            }
            i += 1;
            continue;
        }

        // Terminator: scan the run of terminators/closers that follows.
        let mut closers: InlineStack<u16, 32> = InlineStack::new();
        for idx in 0..stack.len() {
            closers.push(stack.get(idx).unwrap().closer);
        }
        let mut j = i + 1;
        let mut outer_terminator = stack.is_empty();
        let mut hit_newline = false;
        while j < n {
            let d = units[j];
            if d == '\n' as u16 || d == '\r' as u16 {
                hit_newline = true;
                break;
            }
            if in_chars(d, JP_TERMINATORS) {
                if closers.is_empty() {
                    outer_terminator = true;
                }
                j += 1;
                continue;
            }
            if !closers.is_empty() && d == *closers.last().unwrap() {
                closers.pop();
                j += 1;
                continue;
            }
            break;
        }

        let mut end: isize = -1;
        if stack.is_empty() {
            let mut e = j;
            while e < n && in_chars(units[e], JP_ORPHAN_CLOSERS) {
                e += 1;
            }
            end = e as isize;
        } else if closers.is_empty() {
            let first_frame = *stack.first().unwrap();
            let curly = first_frame.opener == 0x201C || first_frame.opener == 0x2018;
            if outer_terminator || hit_newline {
                end = j as isize;
            } else {
                let mut k = j;
                while k < n
                    && is_ws(units[k])
                    && units[k] != '\n' as u16
                    && units[k] != '\r' as u16
                {
                    k += 1;
                }
                let next = if k < n { Some(units[k]) } else { None };
                let binder = next.is_some_and(|ch| in_chars(ch, JP_QUOTE_BINDERS));
                let next_is_boundary = match next {
                    None => true,
                    Some(ch) => {
                        ch == '\n' as u16
                            || ch == '\r' as u16
                            || in_chars(ch, JP_TERMINATORS)
                            || jp_bracket_closer(ch).is_some()
                    }
                };
                let mut clause_end = k;
                while clause_end < n
                    && units[clause_end] != '\n' as u16
                    && units[clause_end] != '\r' as u16
                    && !in_chars(units[clause_end], JP_TERMINATORS)
                {
                    clause_end += 1;
                }
                let after = &units[k..clause_end];
                let attribution = contains_cjk_attribution(after);
                let keep_curly_mid = curly && !first_frame.opened_at_start;
                let keep_straight_mid = first_frame.opener == 0x0022
                    && !first_frame.opened_at_start
                    && next.is_some_and(is_cjk_word_char);
                if !keep_curly_mid
                    && !keep_straight_mid
                    && (next_is_boundary || (!binder && !attribution))
                {
                    end = j as isize;
                }
            }
        }

        if end >= 0 {
            emit(&mut out, segment_start, end as usize);
            i = end as usize;
            segment_start = i;
            stack.clear();
            saw_non_whitespace = false;
        } else {
            let popped = stack.len().saturating_sub(closers.len());
            for _ in 0..popped {
                stack.pop();
            }
            i = j;
            saw_non_whitespace = true;
        }
    }
    emit(&mut out, segment_start, n);
    out
}

/// True when `text` contains at least one character in the Thai block.
pub fn contains_thai(text: &str) -> bool {
    text.chars().any(|c| (0x0E00..=0x0E7F).contains(&(c as u32)))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn units(s: &str) -> Vec<u16> {
        s.encode_utf16().collect()
    }

    fn slice_units(s: &str, start: usize, end: usize) -> String {
        let u = units(s);
        String::from_utf16_lossy(&u[start..end])
    }

    fn range_strs(text: &str, break_nl: bool, ell: bool) -> Vec<String> {
        let u = units(text);
        let flat = sentence_ranges(text, 0, u.len() as i32, break_nl, ell);
        flat.chunks(2)
            .map(|c| String::from_utf16_lossy(&u[c[0] as usize..c[1] as usize]))
            .collect()
    }

    fn br(text: &str) -> Vec<String> {
        range_strs(text, false, false)
    }

    fn ja(text: &str) -> Vec<String> {
        let u = units(text);
        let flat = sentence_slices(text);
        flat.chunks(2)
            .map(|c| String::from_utf16_lossy(&u[c[0] as usize..c[1] as usize]))
            .collect()
    }

    fn ends_prefixes(text: &str, break_nl: bool, ell: bool) -> Vec<String> {
        let u = units(text);
        let e = sentence_ends(text, 0, u.len() as i32, break_nl, ell);
        e.iter()
            .map(|&x| String::from_utf16_lossy(&u[..x as usize]))
            .collect()
    }

    #[test]
    fn japanese_straight_quotes_balanced_with_attribution_and_continuation() {
        for text in [
            "\"真的吗？\"他问。",
            "彼は\"本当？\"と聞いた。",
            "他说：\"你好！\"然后走了。",
        ] {
            assert_eq!(ja(text), vec![text.to_string()], "{text}");
            assert_eq!(br(text), vec![text.to_string()], "{text}");
        }
        assert_eq!(ja("\"你好！\"然后走了。"), vec!["\"你好！\"", "然后走了。"]);
        assert_eq!(br("\"你好！\"然后走了。"), vec!["\"你好！\"", "然后走了。"]);
        assert_eq!(ja("彼は\"と言った。次。"), vec!["彼は\"と言った。", "次。"]);
        assert_eq!(br("彼は\"と言った。次。"), vec!["彼は\"と言った。", "次。"]);
        assert_eq!(ja("\"おはよう！\"\"元気？\""), vec!["\"おはよう！\"", "\"元気？\""]);
        assert_eq!(br("\"おはよう！\"\"元気？\""), vec!["\"おはよう！\"", "\"元気？\""]);
    }

    #[test]
    fn japanese_nested_quotes_attributions_and_parenthetical_terminals() {
        assert_eq!(
            ja("「彼は『行く。』と言った。」次。"),
            vec!["「彼は『行く。』と言った。」", "次。"]
        );
        assert_eq!(
            ja("『彼は「行く。」と言った。』次。"),
            vec!["『彼は「行く。」と言った。』", "次。"]
        );
        for (text, first) in [
            ("「A（B。）C」次。", "「A（B。）C」"),
            ("「本当？そうなの」次。", "「本当？そうなの」"),
            ("「行く。」次。", "「行く。」"),
        ] {
            assert_eq!(ja(text), vec![first, "次。"], "{text}");
            assert_eq!(br(text), vec![first, "次。"], "{text}");
        }
        for (text, expected) in [
            (
                "彼は「行く。」と言った。次。",
                vec!["彼は「行く。」と言った。", "次。"],
            ),
            ("「行く。」、次。", vec!["「行く。」、次。"]),
            ("「え？」…「そう。」", vec!["「え？」…「そう。」"]),
            ("「行く。」…次。", vec!["「行く。」…次。"]),
        ] {
            assert_eq!(ja(text), expected, "{text}");
            assert_eq!(br(text), expected, "{text}");
        }
        assert_eq!(ja("「おはよう！」「元気？」"), vec!["「おはよう！」", "「元気？」"]);
        assert_eq!(ja("「え？」！「そう。」"), vec!["「え？」！", "「そう。」"]);
        assert_eq!(ja("彼は「行く。」けど？"), vec!["彼は「行く。」", "けど？"]);
        assert_eq!(br("彼は「行く。」けど？"), vec!["彼は「行く。」", "けど？"]);
        assert_eq!(
            ja("「どうして……」と彼は言った。次の文。"),
            vec!["「どうして……」と彼は言った。", "次の文。"]
        );
    }

    #[test]
    fn japanese_urls_decimals_versions_and_fullwidth_decimals_survive() {
        for (text, expected) in [
            (
                "詳しくはhttps://example.com/?q=1&x=2をご覧ください。次。",
                vec!["詳しくはhttps://example.com/?q=1&x=2をご覧ください。", "次。"],
            ),
            (
                "user@example.com?subject=hi を見て。次。",
                vec!["user@example.com?subject=hi を見て。", "次。"],
            ),
            ("価格は3.14ドルです。次の文。", vec!["価格は3.14ドルです。", "次の文。"]),
            ("３．１４円です。次。", vec!["３．１４円です。", "次。"]),
            ("Ver.1.2は公開された。次。", vec!["Ver.1.2は公開された。", "次。"]),
        ] {
            assert_eq!(ja(text), expected, "{text}");
            assert_eq!(br(text), expected, "{text}");
        }
    }

    #[test]
    fn japanese_emoji_surrogate_pairs_crlf_and_whitespace_offsets_exact() {
        let emoji = "😊「あ！」😊次。";
        assert_eq!(ja(emoji), vec!["😊「あ！」", "😊次。"]);
        let flat = sentence_slices(emoji);
        assert_eq!(flat, vec![0, 6, 6, 10]);
        assert_eq!(slice_units(emoji, 0, 6), "😊「あ！」");
        assert_eq!(slice_units(emoji, 6, 10), "😊次。");
        let rare = "𠮷野家に行く。次。";
        assert_eq!(ja(rare), vec!["𠮷野家に行く。", "次。"]);
        assert_eq!(ja("「行く。」\r\n次。"), vec!["「行く。」", "次。"]);
        assert_eq!(ja("「行く。」\r次。"), vec!["「行く。」", "次。"]);
        assert_eq!(
            ja("第一段落。\r\n\r\n第二段落！\r\n"),
            vec!["第一段落。", "第二段落！"]
        );
        let spaced = "\u{3000}今日はいい天気だ。\u{3000}明日は雨だ。 \n\n";
        assert_eq!(ja(spaced), vec!["今日はいい天気だ。", "明日は雨だ。"]);
        let flat = sentence_slices(spaced);
        assert_eq!(flat, vec![1, 10, 11, 17]);
        assert_eq!(slice_units(spaced, 1, 10), "今日はいい天気だ。");
        assert_eq!(slice_units(spaced, 11, 17), "明日は雨だ。");
    }

    #[test]
    fn chinese_curly_quotes_attributions_and_book_titles() {
        assert_eq!(ja("他说：“你好！”然后走了。"), vec!["他说：“你好！”然后走了。"]);
        assert_eq!(br("他说：“你好！”然后走了。"), vec!["他说：“你好！”然后走了。"]);
        assert_eq!(
            br("他说：“《西游记》很有意思。”然后笑了。"),
            vec!["他说：“《西游记》很有意思。”然后笑了。"]
        );
        assert_eq!(
            ja("“你好！”然后走了。“再见！”"),
            vec!["“你好！”", "然后走了。", "“再见！”"]
        );
        assert_eq!(
            br("“你好！”然后走了。“再见！”"),
            vec!["“你好！”", "然后走了。", "“再见！”"]
        );
        assert_eq!(
            ja("“你好！”他说。“再见！”"),
            vec!["“你好！”他说。", "“再见！”"]
        );
        assert_eq!(
            br("“你好！”他说。“再见！”"),
            vec!["“你好！”他说。", "“再见！”"]
        );
        assert_eq!(
            ja("“为什么？”他问。“不知道。”我说。"),
            vec!["“为什么？”他问。", "“不知道。”我说。"]
        );
        assert_eq!(
            ja("他问：“为什么？”我说：“不知道。”"),
            vec!["他问：“为什么？”我说：“不知道。”"]
        );
        assert_eq!(
            br("“为什么？”他问。“不知道。”我说。"),
            vec!["“为什么？”他问。", "“不知道。”我说。"]
        );
    }

    #[test]
    fn chinese_attribution_suppresses_non_reporting_words() {
        for text in [
            "“真的吗？”他问。",
            "“你好！”他笑着说。",
            "“你好！”他笑道。",
            "“你好！”他问道。",
            "“你好！”他答道。",
        ] {
            assert_eq!(ja(text), vec![text.to_string()], "{text}");
            assert_eq!(br(text), vec![text.to_string()], "{text}");
        }
        for (text, expected) in [
            ("“真的吗？”知道了吗？", vec!["“真的吗？”", "知道了吗？"]),
            ("“你好！”问题很严重。", vec!["“你好！”", "问题很严重。"]),
            ("“你好！”答案很简单。", vec!["“你好！”", "答案很简单。"]),
            ("“你好！”小说很有意思。", vec!["“你好！”", "小说很有意思。"]),
            ("“你好！”说明了一切。", vec!["“你好！”", "说明了一切。"]),
            ("\"你好！\"知道了吗？", vec!["\"你好！\"", "知道了吗？"]),
        ] {
            assert_eq!(ja(text), expected, "{text}");
            assert_eq!(br(text), expected, "{text}");
        }
        assert!(contains_cjk_attribution(&units("他笑着说。")));
        assert!(!contains_cjk_attribution(&units("知道了吗？")));
        assert!(!contains_cjk_attribution(&units("")));
    }

    #[test]
    fn chinese_book_titles_letters_decimals_and_urls() {
        for (text, expected) in [
            (
                "《西游记》是我最喜欢的书。下一句。",
                vec!["《西游记》是我最喜欢的书。", "下一句。"],
            ),
            (
                "价格是3．14元。下一句。",
                vec!["价格是3．14元。", "下一句。"],
            ),
            ("价格是3.14元。下一句。", vec!["价格是3.14元。", "下一句。"]),
            (
                "见 http://example.com/?a=1。下一句。",
                vec!["见 http://example.com/?a=1。", "下一句。"],
            ),
            ("你好……。下一句！", vec!["你好……。", "下一句！"]),
            ("真的吗？！是的。", vec!["真的吗？！", "是的。"]),
        ] {
            assert_eq!(ja(text), expected, "{text}");
            assert_eq!(br(text), expected, "{text}");
        }
    }

    #[test]
    fn korean_unspaced_periods_decimals_versions_and_chat_forms() {
        for (text, expected) in [
            (
                "안녕하세요.오늘 날씨가 좋아요.",
                vec!["안녕하세요.", "오늘 날씨가 좋아요."],
            ),
            ("가.나.다.", vec!["가.", "나.", "다."]),
            ("1.첫째.둘째.", vec!["1.", "첫째.", "둘째."]),
            ("한국어.영어.", vec!["한국어.", "영어."]),
            ("가격은 3.14달러입니다. 다음.", vec!["가격은 3.14달러입니다.", "다음."]),
            ("가격은 3.14달러입니다", vec!["가격은 3.14달러입니다"]),
            ("버전 1.2.3입니다. 다음.", vec!["버전 1.2.3입니다.", "다음."]),
            ("192.168.0.1", vec!["192.168.0.1"]),
            ("ㅋㅋㅋㅋ. 진짜?", vec!["ㅋㅋㅋㅋ.", "진짜?"]),
            ("ㅋㅋㅋ 진짜? 웃겨!!", vec!["ㅋㅋㅋ 진짜?", "웃겨!!"]),
            (
                "안녕하세요... 오늘 날씨가 좋아요.",
                vec!["안녕하세요...", "오늘 날씨가 좋아요."],
            ),
            ("안녕하세요...오늘 날씨가 좋아요.", vec!["안녕하세요...오늘 날씨가 좋아요."]),
            ("안녕하세요…오늘", vec!["안녕하세요…오늘"]),
        ] {
            assert_eq!(br(text), expected, "{text}");
        }
    }

    #[test]
    fn korean_urls_abbreviations_and_quote_attributions() {
        for (text, expected) in [
            (
                "https://example.com/a?b=1 입니다. 다음.",
                vec!["https://example.com/a?b=1 입니다.", "다음."],
            ),
            ("example.com입니다. 다음.", vec!["example.com입니다.", "다음."]),
            ("user@example.com에게 보냈다. 다음.", vec!["user@example.com에게 보냈다.", "다음."]),
            ("Dr. Smith 씨가 왔습니다. 다음.", vec!["Dr. Smith 씨가 왔습니다.", "다음."]),
            ("J. K. Rowling 씨입니다.", vec!["J. K. Rowling 씨입니다."]),
            ("\"안녕하세요!\" 그가 말했다.", vec!["\"안녕하세요!\" 그가 말했다."]),
            ("\"안녕하세요!\"라고 그가 말했다.", vec!["\"안녕하세요!\"라고 그가 말했다."]),
            ("\"안녕하세요!\" 라고 그가 말했다.", vec!["\"안녕하세요!\" 라고 그가 말했다."]),
            ("\"가지 마!\"하고 소리쳤다.", vec!["\"가지 마!\"하고 소리쳤다."]),
            ("\"정말?\" 하고 물었다.", vec!["\"정말?\" 하고 물었다."]),
            ("\"좋아!\"라며 웃었다.", vec!["\"좋아!\"라며 웃었다."]),
            ("\"좋아!\"이라고 말했다.", vec!["\"좋아!\"이라고 말했다."]),
            (
                "그는 \"좋아.\"라고 말했다. 그리고 갔다.",
                vec!["그는 \"좋아.\"라고 말했다.", "그리고 갔다."],
            ),
            (
                "그녀는 \"정말?\" 하고 놀랐다. 다음.",
                vec!["그녀는 \"정말?\" 하고 놀랐다.", "다음."],
            ),
            (
                "그가 말했다: \"안녕!\" 그리고 갔다.",
                vec!["그가 말했다: \"안녕!\" 그리고 갔다."],
            ),
            ("그는 (정말?) 물었다.", vec!["그는 (정말?) 물었다."]),
            ("(정말?) 물었다.", vec!["(정말?) 물었다."]),
            ("“안녕!” 그가 말했다.", vec!["“안녕!” 그가 말했다."]),
            ("「안녕!」 그가 말했다.", vec!["「안녕!」 그가 말했다."]),
            ("\"안녕!\" 그리고 갔다.", vec!["\"안녕!\"", "그리고 갔다."]),
            ("\"안녕!\" 하지만 갔다.", vec!["\"안녕!\"", "하지만 갔다."]),
            ("\"안녕!\" 하늘을 봤다.", vec!["\"안녕!\"", "하늘을 봤다."]),
            ("\"안녕!\" 대학에 갔다.", vec!["\"안녕!\"", "대학에 갔다."]),
            ("\"안녕!\" \"잘 가!\"", vec!["\"안녕!\"", "\"잘 가!\""]),
            ("(정말?) 좋아.", vec!["(정말?)", "좋아."]),
            ("안녕하세요（테스트）. 다음 문장.", vec!["안녕하세요（테스트）.", "다음 문장."]),
            ("韓國은 民主主義國家다. 다음 문장.", vec!["韓國은 民主主義國家다.", "다음 문장."]),
            ("첫 줄.\n둘째 줄.", vec!["첫 줄.", "둘째 줄."]),
        ] {
            assert_eq!(br(text), expected, "{text}");
        }
        let source = "\"안녕하세요!\"라고 그가 말했다. 오늘 날씨가 좋아요. 가격은 3.14달러입니다.";
        assert_eq!(
            range_strs(source, false, false),
            vec![
                "\"안녕하세요!\"라고 그가 말했다.",
                "오늘 날씨가 좋아요.",
                "가격은 3.14달러입니다."
            ]
        );
    }

    #[test]
    fn thai_shared_boundaries_quotes_abbreviations_emails_and_marks() {
        for (text, expected) in [
            ("บทหนึ่ง๚บทสอง๛บทสาม", vec!["บทหนึ่ง๚", "บทสอง๛", "บทสาม"]),
            ("สวัสดีครับ.ผมชื่อสมชาย.", vec!["สวัสดีครับ.", "ผมชื่อสมชาย."]),
            ("จริงหรือ?!ไม่จริง!!", vec!["จริงหรือ?!", "ไม่จริง!!"]),
            (
                "ความเร็ว 120.5 กม./ชม.ไม่เร็วมาก",
                vec!["ความเร็ว 120.5 กม./ชม.", "ไม่เร็วมาก"],
            ),
            ("เวลา 2 ชม. ผ่านไป", vec!["เวลา 2 ชม. ผ่านไป"]),
            ("ฉันชอบชม.เขาก็ชอบ", vec!["ฉันชอบชม.", "เขาก็ชอบ"]),
            (
                "ดร.สมชายมาถึงแล้ว.เราไปกันเถอะ",
                vec!["ดร.สมชายมาถึงแล้ว.", "เราไปกันเถอะ"],
            ),
            (
                "ติดต่อ user@example.com?subject=hi.ขอบคุณ",
                vec!["ติดต่อ user@example.com?subject=hi.", "ขอบคุณ"],
            ),
            (
                "ติดต่อ user@example.com?subject=hi",
                vec!["ติดต่อ user@example.com?subject=hi"],
            ),
            (
                "“สวัสดี!” เขากล่าว. แล้วก็ไป.",
                vec!["“สวัสดี!” เขากล่าว.", "แล้วก็ไป."],
            ),
            ("“สวัสดี!”แล้วก็ไป.", vec!["“สวัสดี!”", "แล้วก็ไป."]),
            ("แล้วไป.บทสอง", vec!["แล้วไป.", "บทสอง"]),
            ("น้ำ.ใจ", vec!["น้ำ.", "ใจ"]),
            ("ดี.่", vec!["ดี.่"]),
            ("สวัสดีครับ!สบายดีไหม?ผมสบายดี.", vec!["สวัสดีครับ!", "สบายดีไหม?", "ผมสบายดี."]),
            ("เขาถามว่า “ไปไหน?”แล้วก็ยิ้ม.", vec!["เขาถามว่า “ไปไหน?”", "แล้วก็ยิ้ม."]),
            ("ผมคิดว่า...ไม่รู้สิ.จริงๆ", vec!["ผมคิดว่า...ไม่รู้สิ.", "จริงๆ"]),
            ("ผมคิดว่า…ไม่รู้สิ.จริงๆ", vec!["ผมคิดว่า…ไม่รู้สิ.", "จริงๆ"]),
            ("รอเดี๋ยว... แล้วไป.", vec!["รอเดี๋ยว...", "แล้วไป."]),
            ("เขาพูดว่า “รอ...นะ” แล้วก็ไป.", vec!["เขาพูดว่า “รอ...นะ” แล้วก็ไป."]),
            (
                "กรุงเทพฯ เป็นเมืองหลวงของไทย.ผมชอบที่นี่",
                vec!["กรุงเทพฯ เป็นเมืองหลวงของไทย.", "ผมชอบที่นี่"],
            ),
            ("กรุงเทพฯ.เมืองหลวงของไทย", vec!["กรุงเทพฯ.", "เมืองหลวงของไทย"]),
            ("น้ำดื่มสะอาด.ทุกคนควรดื่ม", vec!["น้ำดื่มสะอาด.", "ทุกคนควรดื่ม"]),
            (
                "เขาพูดว่า “สวัสดีครับ.”แล้วก็ไป.",
                vec!["เขาพูดว่า “สวัสดีครับ.”", "แล้วก็ไป."],
            ),
            (
                "เขาพูดว่า “สวัสดีครับ.”ผมไปโรงเรียน.",
                vec!["เขาพูดว่า “สวัสดีครับ.”", "ผมไปโรงเรียน."],
            ),
            (
                "เขาบอกว่า “ฉันรักคุณ” และยิ้ม.",
                vec!["เขาบอกว่า “ฉันรักคุณ” และยิ้ม."],
            ),
            ("“สวัสดี!” “ลาก่อน!”", vec!["“สวัสดี!”", "“ลาก่อน!”"]),
            (
                "“สวัสดี!” เขาพูด. “ลาก่อน!” เธอตอบ.",
                vec!["“สวัสดี!” เขาพูด.", "“ลาก่อน!” เธอตอบ."],
            ),
            ("“ไปไหน?” เขาถาม.", vec!["“ไปไหน?” เขาถาม."]),
            (
                "“สวัสดีครับ”.“ลาก่อน”.แล้วไป.",
                vec!["“สวัสดีครับ”.", "“ลาก่อน”.", "แล้วไป."],
            ),
            ("«สวัสดี!» เขากล่าว.", vec!["«สวัสดี!» เขากล่าว."]),
            ("«สวัสดี!» แล้วไป.", vec!["«สวัสดี!»", "แล้วไป."]),
            ("\"สวัสดีครับ!\"แล้วก็ไป.", vec!["\"สวัสดีครับ!\"", "แล้วก็ไป."]),
            ("ราคา 3.14 บาท.ถูกมาก", vec!["ราคา 3.14 บาท.", "ถูกมาก"]),
            ("สัดส่วน ๑.๕ ต่อ ๒.๒๕.", vec!["สัดส่วน ๑.๕ ต่อ ๒.๒๕."]),
            ("ปี ๑.๕.๒ ผ่านไป.ตอนนี้ปี ๒๕๖๗.", vec!["ปี ๑.๕.๒ ผ่านไป.", "ตอนนี้ปี ๒๕๖๗."]),
            (
                "พ.ศ. 2567 เป็นปีที่ดี.เราจะไปเที่ยว",
                vec!["พ.ศ. 2567 เป็นปีที่ดี.", "เราจะไปเที่ยว"],
            ),
            (
                "น.ส.สมหญิง และ ด.ช.สมชาย มาแล้ว.ทุกคนดีใจ",
                vec!["น.ส.สมหญิง และ ด.ช.สมชาย มาแล้ว.", "ทุกคนดีใจ"],
            ),
            (
                "เปิดเทอมวันที่ 1 ม.ค. 2568.นักเรียนดีใจมาก",
                vec!["เปิดเทอมวันที่ 1 ม.ค. 2568.", "นักเรียนดีใจมาก"],
            ),
            (
                "สอบวันที่ 5 มี.ค. 2568.ผมสอบผ่าน",
                vec!["สอบวันที่ 5 มี.ค. 2568.", "ผมสอบผ่าน"],
            ),
            (
                "Mr. Smith มาถึงแล้ว.เราไปกันเถอะ",
                vec!["Mr. Smith มาถึงแล้ว.", "เราไปกันเถอะ"],
            ),
            (
                "Dr.สมชายมาถึงแล้ว.เราไปกันเถอะ",
                vec!["Dr.สมชายมาถึงแล้ว.", "เราไปกันเถอะ"],
            ),
            (
                "ผมอยู่กทม.ครับ.แล้วเจอกัน",
                vec!["ผมอยู่กทม.ครับ.", "แล้วเจอกัน"],
            ),
            ("ไป จ.เชียงใหม่.แล้วกลับมา", vec!["ไป จ.เชียงใหม่.", "แล้วกลับมา"]),
            (
                "ผมไปหาดร.สมชาย.แล้วกลับบ้าน",
                vec!["ผมไปหาดร.สมชาย.", "แล้วกลับบ้าน"],
            ),
            ("เรียนอยู่ชั้นม.3.แล้วจะสอบ", vec!["เรียนอยู่ชั้นม.3.", "แล้วจะสอบ"]),
            ("ต้นสน.สูงมาก.ผมชอบ", vec!["ต้นสน.", "สูงมาก.", "ผมชอบ"]),
            (
                "สวัสดีครับ.Hello world.ผมกลับมาแล้ว.",
                vec!["สวัสดีครับ.", "Hello world.", "ผมกลับมาแล้ว."],
            ),
            (
                "ดูที่ https://example.com/lesson?id=2. แล้วกลับมา.",
                vec!["ดูที่ https://example.com/lesson?id=2.", "แล้วกลับมา."],
            ),
            (
                "เว็บ www.example.com น่าสนใจ.ลองเปิดดู",
                vec!["เว็บ www.example.com น่าสนใจ.", "ลองเปิดดู"],
            ),
            (
                "ติดต่อ user@example.com.ขอบคุณ",
                vec!["ติดต่อ user@example.com.", "ขอบคุณ"],
            ),
            ("ดู https://example.com.ดีมาก", vec!["ดู https://example.com.", "ดีมาก"]),
            ("ไปที่example.com.ดีมาก", vec!["ไปที่example.com.", "ดีมาก"]),
            ("ดู https://example.com/a?b=1 นะ", vec!["ดู https://example.com/a?b=1 นะ"]),
        ] {
            assert_eq!(br(text), expected, "{text}");
        }
    }

    #[test]
    fn thai_newlines_and_ocr_ellipsis_ends() {
        let source = "สวัสดีครับ.\r\nผมชื่อสมชาย!\nยินดีที่ได้รู้จัก";
        assert_eq!(
            range_strs(source, true, false),
            vec!["สวัสดีครับ.", "ผมชื่อสมชาย!", "ยินดีที่ได้รู้จัก"]
        );
        assert_eq!(
            range_strs("บรรทัดหนึ่ง\nบรรทัดสอง", true, false),
            vec!["บรรทัดหนึ่ง", "บรรทัดสอง"]
        );
        assert_eq!(
            range_strs("บรรทัดหนึ่ง\nบรรทัดสอง", false, false),
            vec!["บรรทัดหนึ่ง\nบรรทัดสอง"]
        );
        for (text, expected) in [
            ("Dr.สมชายมาถึงแล้ว.เราไปกันเถอะ", vec!["Dr.สมชายมาถึงแล้ว."]),
            ("Mr.สมชายมาถึงแล้ว.เราไปกันเถอะ", vec!["Mr.สมชายมาถึงแล้ว."]),
            ("U.S.สมชายมาถึงแล้ว.เราไปกันเถอะ", vec!["U.S.สมชายมาถึงแล้ว."]),
            ("ผมคิดว่า...ไม่รู้สิ.จริงๆ", vec!["ผมคิดว่า...ไม่รู้สิ."]),
            ("ผมคิดว่า…ไม่รู้สิ.จริงๆ", vec!["ผมคิดว่า…", "ผมคิดว่า…ไม่รู้สิ."]),
            ("ฉันชอบชม.เขาก็ชอบ", vec!["ฉันชอบชม."]),
            ("เวลา 2 ชม. ผ่านไป", vec![]),
            (
                "ราคา 3.14 บาท.ดูที่ https://example.com/a?b=1 แล้วไป.",
                vec![
                    "ราคา 3.14 บาท.",
                    "ราคา 3.14 บาท.ดูที่ https://example.com/a?b=1 แล้วไป.",
                ],
            ),
            (
                "“สวัสดี!” เขากล่าว. แล้วไป.",
                vec!["“สวัสดี!” เขากล่าว.", "“สวัสดี!” เขากล่าว. แล้วไป."],
            ),
            ("ดี.่", vec![]),
            ("วันที่ ๑ ม.ค. ๒๕๖๗ เขาไปตลาด", vec![]),
            // OcrSentenceCutter drops a trailing Thai dotted abbreviation;
            // SentenceBoundaries.ends itself still reports the final dot.
            ("มี.ค. เม.ย. พ.ค.", vec!["มี.ค. เม.ย. พ.ค."]),
        ] {
            assert_eq!(ends_prefixes(text, false, true), expected, "{text}");
        }
    }

    #[test]
    fn english_abbreviations_decimals_quotes_and_urls() {
        for (text, expected) in [
            (
                "Mr. Smith paid 3.14 dollars. \"Wait!\" she said. Next.",
                vec!["Mr. Smith paid 3.14 dollars.", "\"Wait!\" she said.", "Next."],
            ),
            ("J. K. Rowling wrote it.", vec!["J. K. Rowling wrote it."]),
            (
                "We met on Jan. 5 at Acme Inc. headquarters.",
                vec!["We met on Jan. 5 at Acme Inc. headquarters."],
            ),
            ("The answer is no. Next question.", vec!["The answer is no.", "Next question."]),
            (
                "Visit example.com! Ready? Yes.",
                vec!["Visit example.com!", "Ready?", "Yes."],
            ),
            (
                "See https://example.com/a?b=1 now. Then.",
                vec!["See https://example.com/a?b=1 now.", "Then."],
            ),
            ("Wait... Next.", vec!["Wait...", "Next."]),
            ("\"Hi!\" \"Bye!\"", vec!["\"Hi!\"", "\"Bye!\""]),
            ("Hello world. Next sentence!", vec!["Hello world.", "Next sentence!"]),
            ("Today is 3.14. Next.", vec!["Today is 3.14.", "Next."]),
            ("Привет! Как дела?", vec!["Привет!", "Как дела?"]),
        ] {
            assert_eq!(br(text), expected, "{text}");
        }
    }

    #[test]
    fn japanese_splitter_extra_regressions() {
        for (text, expected) in [
            (
                "今日は晴れです。明日は雨でしょう！",
                vec!["今日は晴れです。", "明日は雨でしょう！"],
            ),
            ("本当ですか！？そうですか。", vec!["本当ですか！？", "そうですか。"]),
            ("「本当？そうなの？」", vec!["「本当？そうなの？」"]),
            ("「行く？」と聞いた。", vec!["「行く？」と聞いた。"]),
            ("「行く。」「え？」", vec!["「行く。」", "「え？」"]),
            ("「本当？」　「え？」", vec!["「本当？」", "「え？」"]),
            ("「終わらない", vec!["「終わらない"]),
            ("「彼は『行く。』と言った。」", vec!["「彼は『行く。』と言った。」"]),
            ("彼は「行く。」と言った。", vec!["彼は「行く。」と言った。"]),
            ("『吾輩は猫である。』を読んだ。", vec!["『吾輩は猫である。』を読んだ。"]),
            ("（注。）です。次。", vec!["（注。）です。", "次。"]),
            ("「行く」。次", vec!["「行く」。", "次"]),
            ("価格は3.14ドルです。次の文。", vec!["価格は3.14ドルです。", "次の文。"]),
            ("Ver.1.2は公開された。", vec!["Ver.1.2は公開された。"]),
            ("1.5倍！", vec!["1.5倍！"]),
            (
                "Hello! How are you? 元気？",
                vec!["Hello!", "How are you?", "元気？"],
            ),
            (
                "「どうして……」と彼は言った。次の文。",
                vec!["「どうして……」と彼は言った。", "次の文。"],
            ),
            ("「どうして……」\n「知らない。」", vec!["「どうして……」", "「知らない。」"]),
            ("えっ……。そうなんだ。", vec!["えっ……。", "そうなんだ。"]),
            (
                "第一段落。\n\n第二段落！\n第三",
                vec!["第一段落。", "第二段落！", "第三"],
            ),
            (
                "「どうかと思ったら、大丈夫だ」などといって帰るものがあった。次の文。",
                vec![
                    "「どうかと思ったら、大丈夫だ」などといって帰るものがあった。",
                    "次の文。",
                ],
            ),
            ("の泥を落してください。」", vec!["の泥を落してください。」"]),
            (
                "（もっともこれは空虚な言葉でもなかったのですから）。最後に発議しました。",
                vec![
                    "（もっともこれは空虚な言葉でもなかったのですから）。",
                    "最後に発議しました。",
                ],
            ),
            ("「一行目。二行目。", vec!["「一行目。", "二行目。"]),
            ("……", vec!["……"]),
            ("！？", vec!["！？"]),
        ] {
            assert_eq!(ja(text), expected, "{text}");
        }
        assert!(ja("").is_empty());
        assert!(ja("   \n\t").is_empty());
        let long = "それをみたまおうのおうじょは、「カーニバルのようせいがきた！」といってちいさなひかりがとまったいえにむかってはしりだしたのでした。";
        assert_eq!(ja(long), vec![long.to_string()]);
        let spaced = "\u{3000}今日はいい天気だ。\u{3000}明日は雨だ。 \n\n";
        assert_eq!(sentence_slices(spaced), vec![1, 10, 11, 17]);
    }

    fn assert_ends_and_ranges_consistent(text: &str, brk: bool, ell: bool) {
        let u = units(text);
        let len = u.len();
        let ends = sentence_ends(text, 0, len as i32, brk, ell);
        let flat = sentence_ranges(text, 0, len as i32, brk, ell);
        // Reconstruct expected trimmed ranges from ends + tail.
        let mut expected: Vec<(usize, usize)> = Vec::new();
        let emit = |expected: &mut Vec<(usize, usize)>, from: usize, to: usize| {
            let mut a = from.min(len);
            let mut b = to.min(len);
            while a < b && is_ws(u[a]) {
                a += 1;
            }
            while b > a && is_ws(u[b - 1]) {
                b -= 1;
            }
            if b > a {
                expected.push((a, b));
            }
        };
        let mut cursor = 0usize;
        for &e in &ends {
            let e = e as usize;
            assert!(e > 0 && e <= len);
            if e <= cursor {
                continue;
            }
            emit(&mut expected, cursor, e);
            cursor = e;
        }
        emit(&mut expected, cursor, len);
        let actual: Vec<(usize, usize)> = flat
            .chunks(2)
            .map(|c| (c[0] as usize, c[1] as usize))
            .collect();
        assert_eq!(actual, expected, "ranges vs ends for <{text}> brk={brk} ell={ell}");
        // Non-overlap, ordered, trimmed, full non-whitespace coverage.
        let mut covered = vec![false; len];
        let mut prev_end = 0usize;
        for &(a, b) in &actual {
            assert!(b > a && a >= prev_end && b <= len, "range bounds <{text}>");
            assert!(!is_ws(u[a]), "trim start <{text}>");
            assert!(!is_ws(u[b - 1]), "trim end <{text}>");
            for i in a..b {
                covered[i] = true;
            }
            prev_end = b;
        }
        for i in 0..len {
            if !is_ws(u[i]) {
                assert!(covered[i], "uncovered index {i} <{text}>");
            }
        }
    }

    fn assert_slices_exact(text: &str) {
        let u = units(text);
        let flat = sentence_slices(text);
        let mut prev_end = 0usize;
        let mut covered = vec![false; u.len()];
        for c in flat.chunks(2) {
            let (a, b) = (c[0] as usize, c[1] as usize);
            assert!(b > a && a >= prev_end && b <= u.len(), "slice bounds <{text}>");
            assert!(!is_ws(u[a]) && !is_ws(u[b - 1]), "slice trimmed <{text}>");
            for i in a..b {
                covered[i] = true;
            }
            prev_end = b;
        }
        for i in 0..u.len() {
            if !is_ws(u[i]) {
                assert!(covered[i], "slice uncovered {i} <{text}>");
            }
        }
    }

    #[test]
    fn ranges_and_slices_invariants_on_audit_corpus() {
        let corpus = [
            "彼は「そんな……無理だ！」と言った。でも、本当は……行きたいんだ。",
            "「行く？」と聞いた。次。",
            "「おはよう！」「元気？」",
            "彼は「行く。」次。",
            "彼は\"行く！\"と言った。次。",
            "https://example.com/?q=1 を見て。次。",
            "３．１４円です。次。",
            "他说：“你好！”然后走了。",
            "“真的吗？”他问。",
            "“你好！”问题很严重。",
            "他说：\"你好！\"然后走了。",
            "《西游记》是我最喜欢的书。下一句。",
            "见 http://example.com/?a=1。下一句。",
            "안녕하세요.오늘 날씨가 좋아요.",
            "\"안녕하세요!\"라고 그가 말했다. 그리고 갔다.",
            "그는 \"좋아.\"라고 말했다. 다음.",
            "가격은 3.14달러입니다. 정말요?",
            "ㅋㅋㅋ 진짜? 웃겨!!",
            "안녕하세요（테스트）. 다음 문장.",
            "韓國은 民主主義國家다. 다음 문장.",
            "Mr. Smith 씨가 왔습니다. 다음.",
            "https://example.com/a?b=1 입니다. 다음.",
            "สวัสดีครับ.ผมชื่อสมชาย.ยินดีที่ได้รู้จักครับ.",
            "Dr.สมชายมาถึงแล้ว.เราไปกันเถอะ",
            "ผมคิดว่า...ไม่รู้สิ.จริงๆ",
            "“สวัสดี!” เขากล่าว. แล้วไป.",
            "ราคา 3.14 บาท.ดูที่ https://example.com/a?b=1 แล้วไป.",
            "วันที่ ๑ ม.ค. ๒๕๖๗ เขาไปตลาด",
            "บทหนึ่ง๚บทสอง๛บทสาม",
            "Mr. Smith paid 3.14 dollars. \"Wait!\" she said. Next.",
            "Line one\nLine two.",
            "😊「あ！」😊次。𠮷野家に行く。",
        ];
        for text in corpus {
            for brk in [false, true] {
                for ell in [false, true] {
                    assert_ends_and_ranges_consistent(text, brk, ell);
                }
            }
            assert_slices_exact(text);
            let flat = sentence_slices(text);
            assert_eq!(flat.len() % 2, 0);
            for c in flat.chunks(2) {
                assert_eq!(
                    text_units_slice(text, c[0] as usize, c[1] as usize),
                    String::from_utf16_lossy(&units(text)[c[0] as usize..c[1] as usize])
                );
            }
        }
        // Sub-range windows never leak outside [start, end).
        let text = "彼は「行く。」と言った。次。";
        let len = units(text).len() as i32;
        for a in 0..len {
            for b in a..=len {
                let flat = sentence_ranges(text, a, b, false, false);
                for c in flat.chunks(2) {
                    assert!(c[0] >= a && c[1] <= b && c[0] < c[1]);
                }
                for e in sentence_ends(text, a, b, false, false) {
                    assert!(e > a && e <= b);
                }
            }
        }
        // Degenerate / clamped windows.
        assert!(sentence_ranges("", 0, 0, false, false).is_empty());
        assert!(sentence_ranges("   ", 0, 3, false, false).is_empty());
        assert!(sentence_ends("abc", 2, 1, false, false).is_empty());
        assert!(sentence_ranges("abc", 2, 1, false, false).is_empty());
        assert_eq!(sentence_ranges("abc def", -5, 99, false, false), vec![0, 7]);
        assert_eq!(sentence_ends("abc.", 2, 99, false, false), vec![4]);
    }

    fn text_units_slice(text: &str, start: usize, end: usize) -> String {
        let u = units(text);
        String::from_utf16_lossy(&u[start..end])
    }

    #[test]
    fn deterministic_fuzz_invariants_and_repeatability() {
        let ja: &[&str] = &[
            "今日", "は", "晴れ", "です", "。", "！", "？", "「", "」", "『", "』", "と", "言った",
            "、", "…", "……", "3.14", "３．１４", "\n", "\r\n", " ", "A", "!", "?", ".", "\"",
            "（", "）", "《", "》", "😊", "https://example.com/?q=1", "や", "しかし",
        ];
        let zh: &[&str] = &[
            "他", "说", "：", "“", "”", "‘", "’", "你好", "！", "？", "。", "，", "道", "问",
            "知道", "问题", "然后", "走了", "「", "」", "《", "》", "西游记", "\"", "\n", " ",
            "3.14", "...", "…", "https://example.com/?a=1", "（", "）",
        ];
        let ko: &[&str] = &[
            "안녕하세요", "오늘", "날씨", ".", "?", "!", " ", "\n", "\"", "라고", "하고", "그가",
            "말했다", "물었다", "그리고", "갔다", "3.14", "…", "...", "（", "）", "「", "」", "“",
            "”", "ㅋㅋ", "https://example.com/a?b=1", "대학에",
        ];
        let th: &[&str] = &[
            "สวัสดี", "ครับ", "ผม", "ชื่อ", ".", "!", "?", " ", "\n", "“", "”", "เขากล่าว",
            "แล้วไป", "ดร.", "พ.ศ.", "ม.ค.", "ชม.", "3.14", "...", "…", "ฯ", "ๆ", "๚", "๛",
            "https://example.com/a?b=1", "(", ")", "Mr.", "สมชาย",
        ];
        let sets: [&[&str]; 4] = [ja, zh, ko, th];
        let mut state: u64 = 0x20261228_12345678;
        let mut next = || {
            state = state
                .wrapping_mul(6364136223846793005)
                .wrapping_add(1442695040888963407);
            (state >> 33) as usize
        };
        let mut count = 0usize;
        for pieces in sets {
            for _ in 0..70 {
                let reps = 1 + next() % 10;
                let mut text = String::new();
                for _ in 0..reps {
                    text.push_str(pieces[next() % pieces.len()]);
                }
                if text.is_empty() {
                    continue;
                }
                count += 1;
                for brk in [false, true] {
                    for ell in [false, true] {
                        assert_ends_and_ranges_consistent(&text, brk, ell);
                        // Determinism: identical calls produce identical offsets.
                        let u = units(&text);
                        let len = u.len() as i32;
                        assert_eq!(
                            sentence_ranges(&text, 0, len, brk, ell),
                            sentence_ranges(&text, 0, len, brk, ell)
                        );
                        assert_eq!(
                            sentence_ends(&text, 0, len, brk, ell),
                            sentence_ends(&text, 0, len, brk, ell)
                        );
                    }
                }
                assert_slices_exact(&text);
                let flat_a = sentence_slices(&text);
                let flat_b = sentence_slices(&text);
                assert_eq!(flat_a, flat_b);
                // Random sub-range window.
                let u = units(&text);
                let len = u.len();
                if len > 0 {
                    let a = next() % (len + 1);
                    let b = a + next() % (len - a + 1);
                    let flat = sentence_ranges(&text, a as i32, b as i32, false, false);
                    for c in flat.chunks(2) {
                        assert!(c[0] as usize >= a && c[1] as usize <= b && c[0] < c[1]);
                    }
                    for e in sentence_ends(&text, a as i32, b as i32, false, false) {
                        assert!(e as usize > a && e as usize <= b);
                    }
                }
            }
        }
        assert!(count >= 280);
    }
}
