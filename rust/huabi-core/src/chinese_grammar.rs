//! Chinese grammar matcher: rule engine and JNI bridge.
//!
//! This is a faithful port of `ChineseGrammarDatabase.matchSentence` from
//! Kotlin to Rust. Rust is the only implementation of the matching rules and
//! accept predicates: `com.huabi.lens.grammar.ChineseGrammarDatabase` keeps
//! the grammar catalog (`all()`, `search()`), normalizes Traditional input to
//! Simplified with OpenCC before the call, and maps the typed rows returned
//! here back to `GrammarPoint` with the exact surface anchor. There is no
//! Kotlin regex fallback.
//!
//! # Pipeline
//!
//! 1. Each of the 81 catalog entries owns one or more rules (104 rules total),
//!    compiled once in a [`LazyLock`] with `fancy-regex` (the Kotlin patterns
//!    use lookbehind, lookahead and one backreference). Entry order, rule
//!    order, priority, `anchorGroup` and every accept predicate match the
//!    former Kotlin implementation.
//! 2. For each entry the first rule whose leftmost match also passes its
//!    accept predicate wins and the remaining rules of that entry are skipped
//!    (a rejected first match does NOT retry later positions of the same
//!    rule, exactly like the Kotlin `find` + `accept` loop).
//! 3. Hits are ordered by priority descending, anchor start, anchor end, then
//!    catalog order (stable sort), and capped at `max`.
//! 4. `anchorGroup > 0` resolves the anchor span from that capture group
//!    (falling back to the whole match), matching Kotlin `MatchGroup.range`.
//!
//! All returned offsets are UTF-16 code-unit indices (Kotlin `String`
//! indices); the JNI entry point reads the Java String as raw UTF-16
//! (`GetStringRegion`), wraps every call in `catch_unwind`, and throws
//! `java.lang.IllegalStateException` on JNI errors, regex runtime errors or
//! panics.
//!
//! # JNI ABI (`com.huabi.lens.nativebridge.ChineseGrammarNative`)
//!
//! * `nativeMatchChineseGrammar(normalizedText: String, max: Int): Array<String>`
//!   One row per accepted match, already ordered and capped at `max`
//!   (`max <= 0` yields an empty array):
//!   `entryId \t priority \t charStart \t charEnd`, where `charStart`/`charEnd`
//!   are UTF-16 indices with `charEnd` exclusive, so
//!   `normalizedText.substring(charStart, charEnd)` is the exact anchor.

use fancy_regex::Regex as FancyRegex;
use jni::objects::{JObject, JString};
use jni::sys::{jchar, jint, jobjectArray, JNIEnv as RawJniEnv};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::LazyLock;

// ===========================================================================
// Accept predicates (verbatim port of the Kotlin lambdas)
// ===========================================================================

struct MatchCtx<'a> {
    /// Full normalized text searched by the rule.
    s: &'a str,
    /// Byte offset of the start of the whole match (group 0).
    start: usize,
    /// Byte offset of the end of the whole match (group 0, exclusive).
    end: usize,
    /// Matched text (`&s[start..end]`).
    value: &'a str,
}

impl<'a> MatchCtx<'a> {
    /// Kotlin `s.getOrNull(matchStart - 1)`.
    fn prev_char(&self) -> Option<char> {
        self.s[..self.start].chars().next_back()
    }

    /// Kotlin `s.getOrNull(matchEndExclusive)` (i.e. `range.last + 1`).
    fn next_char(&self) -> Option<char> {
        self.s[self.end..].chars().next()
    }

    /// The `n` characters directly before the match start (Kotlin
    /// `s.substring(maxOf(0, start - n), start)` for BMP text).
    fn prev_n(&self, n: usize) -> String {
        let mut chars: Vec<char> = self.s[..self.start].chars().rev().take(n).collect();
        chars.reverse();
        chars.into_iter().collect()
    }

    /// Kotlin `s.substring(matchStart)`.
    fn rest(&self) -> &'a str {
        &self.s[self.start..]
    }

    /// Kotlin `s.substring(matchEndExclusive)`.
    fn after(&self) -> &'a str {
        &self.s[self.end..]
    }
}

/// Kotlin `atAny(s, idx, words)` starting at a byte offset (`idx >= 0`).
fn at_any(s: &str, byte_pos: usize, words: &[&str]) -> bool {
    let suffix = &s[byte_pos..];
    words.iter().any(|w| suffix.starts_with(w))
}

fn acc_shi_haishi(c: &MatchCtx) -> bool {
    // val i = m.range.first + m.value.indexOf("还是")
    let pos = match c.value.find("还是") {
        Some(p) => p,
        None => return true,
    };
    let j = c.start + pos;
    let before = c.s[..j].chars().next_back();
    let before2: String = {
        let mut chars: Vec<char> = c.s[..j].chars().rev().take(2).collect();
        chars.reverse();
        chars.into_iter().collect()
    };
    match before {
        None => true,
        Some(b) => {
            !"我你他她它咱们們这這那可但于於总總只就倒老先算".contains(b)
                && before2 != "还是"
        }
    }
}

fn acc_shi_copula(c: &MatchCtx) -> bool {
    let prev = c.prev_char();
    if matches!(prev, Some('只') | Some('就') | Some('还') | Some('還')) {
        let next = c.next_char();
        let next_ok = match next {
            Some(n) => !"走跑来了去来做吃喝看听写读想要会能可不没在有着过说讲问答笑哭笑站坐睡等找玩买拿放开打用变成叫让给怕忙住倒死病忘飞进进出出"
                .contains(n),
            None => false,
        };
        if next_ok
            && matches!(prev, Some('只') | Some('就'))
            && next.is_some_and(|n| "我你他她它".contains(n))
        {
            // val afterNext = s.getOrNull(i + 2)
            match c.rest().chars().nth(2) {
                None => true,
                Some(after_next) => {
                    !"不没沒有在会會能要想走来來去做吃喝说說看笑哭站坐睡等找玩买買拿开放開打用变變成叫让讓给給怕忙住倒死病忘飞飛进進"
                        .contains(after_next)
                }
            }
        } else {
            next_ok
        }
    } else {
        true
    }
}

fn acc_le_aspect(c: &MatchCtx) -> bool {
    !matches!(c.prev_char(), Some('罢') | Some('罷'))
}

fn acc_bixu_dei(c: &MatchCtx) -> bool {
    const LEXICAL: &[&str] = &[
        "到", "知", "意", "分", "失", "了", "病", "奖", "獎", "益", "罪", "手", "力", "宠",
        "寵", "出", "以", "以", "着", "著",
    ];
    let after = c.after();
    !LEXICAL.iter().any(|w| after.starts_with(w))
}

fn acc_bie(c: &MatchCtx) -> bool {
    let prev = c.prev_char();
    let bad_prev = prev.is_some_and(|p| {
        "特分区區告类類识識个個辨性级級派道送离離辞辭鉴鑑判差另".contains(p)
    });
    let bad_next = at_any(
        c.s,
        c.end,
        &[
            "人", "的", "处", "處", "国", "國", "样", "樣", "个", "個", "事", "种", "種", "致",
            "具", "开", "開", "有", "名", "字", "称", "稱", "传", "傳", "号", "號", "墅", "院",
            "野", "情", "扭", "嘴", "针", "針", "类", "類", "处", "處", "一边", "一邊",
        ],
    );
    !bad_prev && !bad_next
}

fn acc_buyao(c: &MatchCtx) -> bool {
    !at_any(c.s, c.end, &["紧", "緊", "脸", "臉"])
}

fn acc_bu(c: &MatchCtx) -> bool {
    const LEXICAL: &[&str] = &[
        "不但", "不过", "不過", "不管", "不论", "不論", "不仅", "不僅", "不如", "不久", "不断",
        "不斷", "不住", "不禁", "不觉", "不覺", "不料", "不光", "不单", "不單", "不独", "不獨",
        "不免", "不妨", "不亦", "不菲", "不日", "不时", "不時", "不意", "不屑", "差不多",
        "不约而同", "不約而同", "不知不觉", "不知不覺", "不折不扣", "不慌不忙", "不紧不慢",
        "不緊不慢", "不声不响", "不聲不響", "不屈不挠", "不屈不撓", "不卑不亢", "不伦不类",
        "不倫不類", "不三不四", "不尴不尬", "不尷不尬", "不闻不问", "不聞不問", "不痛不痒",
        "不痛不癢", "不偏不倚", "不可思议", "不可思議",
    ];
    let rest = c.rest();
    !LEXICAL.iter().any(|w| rest.starts_with(w))
}

fn acc_mei(c: &MatchCtx) -> bool {
    let bad_prev = c
        .prev_char()
        .is_some_and(|p| "淹埋吞沉出覆隐隱湮泯".contains(p));
    let bad_next = at_any(c.s, c.end, &["收", "落", "世", "齿", "齒", "顶", "頂"]);
    !bad_prev && !bad_next
}

/// Context checks for 比 that is not the comparison preposition.
fn non_comparison_bi(s: &str, bi_byte: usize) -> bool {
    let prev = s[..bi_byte].chars().next_back();
    if let Some(p) = prev {
        if "如较較赛賽对對相无無伦倫评評好攀类類排性价價兑兌汇匯股电電水连連反".contains(p) {
            return true;
        }
    }
    // atAny(s, idx + 1, nextChars.map { it.toString() })
    match s[bi_byte..].chars().nth(1) {
        Some(next) => "如较較赛賽率例重喻拟擬此方武划劃分价價值照试試拼美起尖对對翼肩邻鄰目索萨薩尔爾基什了着著过過"
            .contains(next),
        None => false,
    }
}

fn acc_bi_1(c: &MatchCtx) -> bool {
    // val bi = m.range.first + m.value.indexOf('比')
    let pos = match c.value.find('比') {
        Some(p) => p,
        None => return true,
    };
    !non_comparison_bi(c.s, c.start + pos)
}

fn acc_bi_2(c: &MatchCtx) -> bool {
    !non_comparison_bi(c.s, c.start)
}

fn acc_qing(c: &MatchCtx) -> bool {
    if c.rest().starts_with("请问") {
        return true;
    }
    let prev = c.prev_char();
    let prev2 = c.prev_n(2);
    let bad_prev = prev.is_some_and(|p| "申邀聘提恳懇回宴延呈报報奏祈有另再特央".contains(p));
    let bad_next = at_any(
        c.s,
        c.end,
        &[
            "假", "求", "示", "客", "安", "柬", "帖", "缨", "纓", "罪", "愿", "願", "功", "赏",
            "賞", "降", "命", "托", "益", "战", "戰", "辞", "辭", "调", "調", "款", "训", "訓",
            "旨", "教", "便",
        ],
    );
    const PREV2_BAD: &[&str] = &[
        "申请", "邀請", "邀请", "聘请", "提请", "恳请", "回请", "宴请", "延请", "呈请", "报请",
        "奏请", "祈请",
    ];
    !PREV2_BAD.contains(&prev2.as_str()) && !bad_prev && !bad_next
}

fn acc_yixia(c: &MatchCtx) -> bool {
    let bad_prev = c
        .prev_char()
        .is_some_and(|p| "我你他她它咱这這那天地的一".contains(p));
    let bad_next = c
        .after()
        .chars()
        .next()
        .is_some_and(|n| "子车車雨课課班楼房樓船机機来來去走山台臺水雪田地床马馬飞飛".contains(n));
    !bad_prev && !bad_next
}

fn acc_cai(c: &MatchCtx) -> bool {
    // i = m.range.first (才). s.getOrNull(i + 1) is the char after 才.
    let mut chars = c.rest().chars();
    let _cai = chars.next();
    let next = chars.next();
    if next != Some('能') {
        return true;
    }
    let after = chars.next(); // s.getOrNull(i + 2)
    let prev = c.prev_char();
    let prev2 = c.prev_n(2);
    let noun_before =
        prev.is_some_and(|p| "的有个人天显顯发發展挥揮示现現具兼奇多".contains(p));
    let noun_after = after
        .is_some_and(|a| "很出過过横橫非超极極惊驚高大强強敏捷华華艺藝".contains(a));
    let prev2_bad = prev2 == "才能" || prev2 == "有才";
    let after_ok = after.is_some_and(|a| ('\u{4e00}'..='\u{9fff}').contains(&a));
    !(noun_before || prev2_bad || noun_after || !after_ok)
}

fn acc_causative(c: &MatchCtx) -> bool {
    let prev = c.prev_char();
    let first = c.value.chars().next().unwrap_or('\0');
    let rest = c.rest();
    match first {
        '使' => prev.map_or(true, |p| {
            !"即假促纵縱倘若致驱驅迫大公特专專信差出行".contains(p)
        }),
        '令' => prev.map_or(true, |p| !"命司法时時节節口酒".contains(p)),
        '叫' => !rest.starts_with("叫做") && !rest.starts_with("叫作"),
        '让' => prev.map_or(true, |p| !"谦謙退礼禮出转轉割禅禪不当當".contains(p)),
        _ => true,
    }
}

fn acc_gei(c: &MatchCtx) -> bool {
    let next = c.next_char();
    match next {
        None => c.prev_n(12).contains('把'),
        Some(n) if "，,。！？!?；;：:、\n ".contains(n) => c.prev_n(12).contains('把'),
        Some(n) => {
            !"了着著过過吧呢啊呀嘛哦吗嗎".contains(n)
                && !"一二三四五六七八九十几幾两兩这這那每半本个個位张張只条條件杯瓶双雙对對份种種些点點块塊元钱錢书書"
                    .contains(n)
        }
    }
}

/// Context checks for 和/跟/同/与 used as a lexical part of a word.
fn lexical_conjunction(s: &str, idx: usize) -> bool {
    let ch = match s[idx..].chars().next() {
        Some(c) => c,
        None => return false,
    };
    let prev = s[..idx].chars().next_back();
    let after_pos = idx + ch.len_utf8();
    match ch {
        '和' => {
            prev.is_some_and(|p| {
                "暖温溫柔随隨附唱应應总總共讲講求妥中平谦謙亲親仁慈祥冲沖缓緩".contains(p)
            }) || at_any(
                s,
                after_pos,
                &[
                    "解", "气", "氣", "平", "好", "睦", "谈", "談", "约", "約", "缓", "緩", "谐",
                    "諧", "煦", "暖", "乐", "樂", "声", "聲", "尚", "蔼", "藹", "婉", "悦", "悅",
                    "顺", "順", "亲", "親", "善", "美", "风", "風", "雨", "丽", "麗",
                ],
            )
        }
        '跟' => {
            prev.is_some_and(|p| "脚腳高".contains(p))
                || at_any(
                    s,
                    after_pos,
                    &[
                        "着", "著", "随", "隨", "踪", "蹤", "从", "從", "前", "后", "後", "上",
                        "下", "进", "進", "鞋",
                    ],
                )
        }
        '同' => {
            prev.is_some_and(|p| "共一會会陪赞贊合相协協".contains(p))
                || at_any(
                    s,
                    after_pos,
                    &[
                        "意", "时", "時", "学", "學", "事", "伴", "情", "样", "樣", "志", "行",
                        "居", "乡", "鄉", "胞", "盟", "期", "步", "等", "级", "級", "类", "類",
                        "性", "化",
                    ],
                )
        }
        '与' => {
            prev.is_some_and(|p| "参參给給赠贈赋賦施".contains(p))
                || at_any(
                    s,
                    after_pos,
                    &["其", "会", "會", "否", "此", "日俱", "时", "時"],
                )
        }
        _ => true,
    }
}

fn acc_he(c: &MatchCtx) -> bool {
    // val i = m.range.first + m.value.indexOf('和')
    let pos = match c.value.find('和') {
        Some(p) => p,
        None => return true,
    };
    !lexical_conjunction(c.s, c.start + pos)
}

fn acc_danshi(c: &MatchCtx) -> bool {
    if c.value != "不过" {
        return true;
    }
    let prev = c.prev_char();
    let merely = prev.is_some_and(|p| "只僅仅也又无無".contains(p))
        || at_any(
            c.s,
            c.end,
            &[
                "是", "如此", "这样", "這樣", "那样", "那樣", "此", "而已", "一", "二", "三",
                "四", "五", "六", "七", "八", "九", "十", "几", "幾", "两", "兩", "百", "千", "万",
                "萬",
            ],
        );
    !merely
}

fn acc_direction(c: &MatchCtx) -> bool {
    let first = c.value.chars().next().unwrap_or('\0');
    !"在于於向往自从從的之其该該此那这這".contains(first)
}

fn acc_potential(c: &MatchCtx) -> bool {
    const BAD: &[&str] = &["不得了", "了不起", "对不起", "对不住", "对得起"];
    if BAD.contains(&c.value) {
        return false;
    }
    let first = c.value.chars().next().unwrap_or('\0');
    !"我你他她它咱们們这這那谁誰".contains(first)
}

// ===========================================================================
// Rule specs (verbatim from ChineseGrammarDatabase.ENTRIES)
// ===========================================================================

struct RuleSpec {
    pattern: &'static str,
    /// Any-of literal prefilter: every possible match of `pattern` contains at
    /// least one of these substrings, so a rule whose triggers are all absent
    /// cannot match. Checked before the regex; verified by differential tests.
    triggers: &'static [&'static str],
    priority: i32,
    anchor_group: usize,
    accept: Option<fn(&MatchCtx<'_>) -> bool>,
}

struct EntrySpec {
    id: &'static str,
    rules: &'static [RuleSpec],
}

static ENTRY_SPECS: &[EntrySpec] = &[
    EntrySpec { id: "zh-shi-de-focus", rules: &[
        RuleSpec { pattern: r#"(?<![但可于於总總还還只就倒要若凡或老先算硬])是(?!否|故|以|时|時|日|月|岁|歲)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,24}的(?=[\p{P} \t\n\x0B\f\r]|$)"#, triggers: &["是"], priority: 120, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"(?<![但可于於总總还還只就倒要若凡或老先算硬])是(?!否|我|你|他|她|它|咱|这|這|那)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{0,14}(?:去|来|來|走|到|坐|乘|开|開|骑|騎|拿|买|買|做|吃|看|学|學|写|寫|说|說)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{0,10}的[\x{4e00}-\x{9fff}]"#, triggers: &["是"], priority: 115, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-ba-construction", rules: &[
        RuleSpec { pattern: r#"把[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,10}(?:放|拿|送|给|开|关|写|做|吃|喝|看|听|说|交|还|带|洗|打|卖|买|借|搬|修|改|翻译|用完|做好|吃完|看完|写完|送|忘|记|擦|扫|关掉|打开|放在|放到|送给|交给|借给|翻开|收好|准备好)"#, triggers: &["把"], priority: 130, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"把[我你他她它咱这那]"#, triggers: &["把"], priority: 126, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-bei-passive", rules: &[
        RuleSpec { pattern: r#"被(?:[^。！？!?，,\n]{1,6})?(?:打|抓|吃|喝|拿|偷|骗|批评|表扬|邀请|告诉|发现|看见|听见|选|派|叫|让|给|关|开|修|弄|杀|咬|踢|骂|罚|拦|困|感动|吓|急|难住|问|找到|偷走|打破|关上|打开|弄坏)"#, triggers: &["被"], priority: 125, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-shi-haishi", rules: &[
        RuleSpec { pattern: r#"(?<![但可于於总總还還只就倒要若凡或老先算硬])是(?!否|故|以|时|時|日|月|岁|歲)[^。！？!?\n．﹖﹗]{1,18}还是"#, triggers: &["还是"], priority: 118, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"[^。！？!?\n．﹖﹗]{1,14}还是[^。！？!?\n．﹖﹗]{1,14}[？?]"#, triggers: &["还是"], priority: 116, anchor_group: 0, accept: Some(acc_shi_haishi) },
    ] },
    EntrySpec { id: "zh-yinwei-suoyi", rules: &[
        RuleSpec { pattern: r#"因为[^。！？!?\n．﹖﹗]{1,40}所以"#, triggers: &["因为"], priority: 112, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"因为[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,24}"#, triggers: &["因为"], priority: 94, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-suiran-danshi", rules: &[
        RuleSpec { pattern: r#"(?:虽然|虽说|尽管)[^。！？!?\n．﹖﹗]{1,36}(?:但是|可是|不过|还是|然而)"#, triggers: &["虽然", "虽说", "尽管"], priority: 112, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"(?:虽然|虽说|尽管)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,24}"#, triggers: &["虽然", "虽说", "尽管"], priority: 92, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-ruguo-jiu", rules: &[
        RuleSpec { pattern: r#"(?:如果|要是|假如|若是)[^。！？!?\n．﹖﹗]{1,36}(?:就|那么)"#, triggers: &["如果", "要是", "假如", "若是"], priority: 110, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"(?:如果|要是|假如|若是)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,24}"#, triggers: &["如果", "要是", "假如", "若是"], priority: 92, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-zhiyao-jiu", rules: &[
        RuleSpec { pattern: r#"只要[^。！？!?\n．﹖﹗]{1,34}就"#, triggers: &["只要"], priority: 112, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-zhiyou-cai", rules: &[
        RuleSpec { pattern: r#"只有[^。！？!?\n．﹖﹗]{1,34}才"#, triggers: &["只有"], priority: 112, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"只有[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,20}"#, triggers: &["只有"], priority: 90, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-budan-erqie", rules: &[
        RuleSpec { pattern: r#"(?:不但|不仅|不只)[^。！？!?\n．﹖﹗]{1,30}(?:而且|并且|还|也)"#, triggers: &["不但", "不仅", "不只"], priority: 108, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-jiran-jiu", rules: &[
        RuleSpec { pattern: r#"既然[^。！？!?\n．﹖﹗]{1,30}就"#, triggers: &["既然"], priority: 108, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-wulun-dou", rules: &[
        RuleSpec { pattern: r#"(?:无论|不管|不论)[^。！？!?\n．﹖﹗]{1,32}(?:都|也)"#, triggers: &["无论", "不管", "不论"], priority: 106, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-jishi-ye", rules: &[
        RuleSpec { pattern: r#"(?:即使|哪怕|纵然)[^。！？!?\n．﹖﹗]{1,30}(?:也|都)"#, triggers: &["即使", "哪怕", "纵然"], priority: 106, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-chule-yiwai", rules: &[
        RuleSpec { pattern: r#"除了[^。！？!?\n．﹖﹗]{1,28}(?:以外|之外)[^。！？!?\n．﹖﹗]{1,18}(?:还|也|都)"#, triggers: &["除了"], priority: 104, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"除了[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,24}(?:以外|之外)"#, triggers: &["除了"], priority: 88, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"除了[^。！？!?\n．﹖﹗]{1,24}(?:还|也|都)"#, triggers: &["除了"], priority: 102, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-yibian-yibian", rules: &[
        RuleSpec { pattern: r#"一边[^。！？!?\n．﹖﹗]{1,26}一边"#, triggers: &["一边"], priority: 104, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"一面[^。！？!?\n．﹖﹗]{1,26}一面"#, triggers: &["一面"], priority: 104, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-yi-jiu", rules: &[
        RuleSpec { pattern: r#"一(?![个個些样樣定直起边邊面切般且向路共再连連])[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,10}(?:[，,][^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{0,4})?就[\x{4e00}-\x{9fff}]"#, triggers: &["一"], priority: 102, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-xian-zai", rules: &[
        RuleSpec { pattern: r#"(?<![优優事领領争爭抢搶率祖从從预預])先(?!生|前|父|祖|人|王|帝|辈|輩|例|河|行|导|導|知|觉|覺|锋|鋒|烈|贤|賢|哲|师|師|秦|汉|漢|天|世|手|发|發|驱|驅|声|聲|头|頭|决|決|机|機)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,14}(?:[，,][^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{0,4})?(?:再|然后|然後)"#, triggers: &["先"], priority: 100, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-lian-dou", rules: &[
        RuleSpec { pattern: r#"(?<![接一牵牽相勾株串流留黄黃])连(?!忙|同|接|续|續|夜|日|年|月|带|帶|长|長|任|载|載|环|環|锁|鎖|累|连)[^。！？!?\n．﹖﹗]{1,14}(?:都|也)"#, triggers: &["连"], priority: 96, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-chufei", rules: &[
        RuleSpec { pattern: r#"除非[^。！？!?\n．﹖﹗]{1,24}(?:否则|不然|才)"#, triggers: &["除非"], priority: 96, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-yiwei-zhe", rules: &[
        RuleSpec { pattern: r#"(?<![所可予加足难難何借据據])以(?!为|為|及|上|下|外|内|內|前|后|後|来|來|往|至|致|便|免)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,10}为[\x{4e00}-\x{9fff}]"#, triggers: &["以"], priority: 90, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"(?<![所可予加足难難何借据據])以(?!为|為|及|上|下|外|内|內|前|后|後|来|來|往|至|致|便|免)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,10}的(?:身份|身分|名义|名義)"#, triggers: &["以"], priority: 88, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-de-possessive", rules: &[
        RuleSpec { pattern: r#"(?<![目似])的(?!确|確|士)"#, triggers: &["的"], priority: 48, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-de-complement", rules: &[
        RuleSpec { pattern: r#"[\x{4e00}-\x{9fff}](?<![觉覺显顯记記懂免得舍使值晓曉懒懶认認省获獲取心不亏虧难難怪恨巴了赢贏博所我你他她它咱们們这這那谁誰])得(?![到了起完懂见見住开開出进進上下及动動着著])(?=[\x{4e00}-\x{9fff}])"#, triggers: &["得"], priority: 84, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-di-adverbial", rules: &[
        RuleSpec { pattern: r#"(?:认真|高兴|努力|轻轻|慢慢|快快|静静|清楚|热情|突然|渐渐|仔细|小声|大声|开心|飞快|反复|悄悄)地[\x{4e00}-\x{9fff}]"#, triggers: &["地"], priority: 82, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"([\x{4e00}-\x{9fff}])\1地[\x{4e00}-\x{9fff}]"#, triggers: &["地"], priority: 80, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-shi-copula", rules: &[
        RuleSpec { pattern: r#"(?<![但可于於总總倒要若凡或老先算硬])是(?!否|故|以|时|時|日|月|岁|歲)"#, triggers: &["是"], priority: 62, anchor_group: 0, accept: Some(acc_shi_copula) },
    ] },
    EntrySpec { id: "zh-you-existence", rules: &[
        RuleSpec { pattern: r#"没有"#, triggers: &["没有"], priority: 78, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"(?<!所)有"#, triggers: &["有"], priority: 58, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-zai-location", rules: &[
        RuleSpec { pattern: r#"在(?:桌子|椅子|家|家里|学校|公司|房间|公园|银行|医院|超市|图书馆|教室|这里|那里|哪儿|楼上|楼下|外面|里面|上面|下面|旁边|前面|后面|左边|右边|中间|北京|上海|中国|日本|家)"#, triggers: &["在"], priority: 64, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-zai-progressive", rules: &[
        RuleSpec { pattern: r#"正在(?!我|你|他|她|它|咱|这|這|那|谁|誰|此|其|前|后|後|旁|里|裡|中|内|內|外|大家|人们|人們)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,10}(?:呢)?"#, triggers: &["正在"], priority: 86, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"(?<![现正存实内潜在])在(?:看|吃|说|写|读|听|学|做|想|等|找|玩|睡|工作|开会|打电话|上网|做饭|洗|打扫|休息)"#, triggers: &["在"], priority: 76, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-le-aspect", rules: &[
        RuleSpec { pattern: r#"(?:吃|看|买|買|去|来|來|做|写|寫|说|說|听|聽|学|學|用|喝|开|開|关|關|拿|放|洗|打|问|問|答|找|见|見|给|給|送|卖|賣|借|还|還|死|病|忘|走|跑|飞|飛|变|變|成|长|長|醒|住|到|回|进|進|出|住)了"#, triggers: &["了"], priority: 74, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"了(?=[。！？!?，, \t\n\x0B\f\r]|$)"#, triggers: &["了"], priority: 70, anchor_group: 0, accept: Some(acc_le_aspect) },
    ] },
    EntrySpec { id: "zh-guo-experience", rules: &[
        RuleSpec { pattern: r#"(?:去|吃|看|听|学|做|见|用|读|写|买|喝|玩|住|试|问|说|想|开|坐|参加|到)过(?!来|去|程|于|年)"#, triggers: &["过"], priority: 80, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-zhe-state", rules: &[
        RuleSpec { pattern: r#"(?:看|坐|穿|拿|开|笑|站|躺|写|放|带|挂|睡|等|听|说|聊|忙|玩|戴|关|留|跟)着"#, triggers: &["着"], priority: 80, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-hui-ability", rules: &[
        RuleSpec { pattern: r#"(?<![开開社机機误誤领領聚展覽览运運宴晚舞音乐樂委学學协協工教庙廟董峰例大酒茶答谢謝交易聘布讨討论論书書年园園游遊艺藝欢歡话話告谈談])会(?!议|員|员|计|計|儿|兒|馆|館|堂|所|场|場|展|考|面|客|诊|診|师|師|合|聚|谈|談|晤|审|審|签|簽|战|戰|长|長|首|旗|徽|标|標|章|见|見|话|話|籍|友|费|費|款|期|务|務|商|演|操|阵|陣|盟|评|評|申|办|辦)"#, triggers: &["会"], priority: 72, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-neng-ability", rules: &[
        RuleSpec { pattern: r#"(?<![可功技性智本才只无無潜潛效职職产產热熱动動电電水风風核潮汐阳陽低高全万萬官机機])能(?!见度|見度|力|量|源|耗|效|耐|手|人|事|度|级|級)"#, triggers: &["能"], priority: 68, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-keyi-permission", rules: &[
        RuleSpec { pattern: r#"可以"#, triggers: &["可以"], priority: 74, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-yao-want", rules: &[
        RuleSpec { pattern: r#"(?<!重|不|只|需|主|必|次|首|概|摘|扼|纪|紀|纲|綱|紧|緊|须|須)要(?!求|是|点|點|素|道|塞|强|強|害|领|領|命|件|闻|聞|员|員|职|職|地|犯|案|价|價|饭|飯|账|賬)"#, triggers: &["要"], priority: 66, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-xiang-want", rules: &[
        RuleSpec { pattern: r#"(?<![思理梦幻夢猜联聯设設感回构構心空妄意着著痴遐悬懸预預假玄浮苦冥畅暢推遥遙料])想(?![法象像])"#, triggers: &["想"], priority: 64, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-yinggai", rules: &[
        RuleSpec { pattern: r#"应该"#, triggers: &["应该"], priority: 72, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-bixu-dei", rules: &[
        RuleSpec { pattern: r#"必须"#, triggers: &["必须"], priority: 74, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"(?<=[我你他她它咱]们?)得(?=[\x{4e00}-\x{9fff}])"#, triggers: &["得"], priority: 70, anchor_group: 0, accept: Some(acc_bixu_dei) },
    ] },
    EntrySpec { id: "zh-bie-prohibition", rules: &[
        RuleSpec { pattern: r#"别(?=[\x{4e00}-\x{9fff}])"#, triggers: &["别"], priority: 78, anchor_group: 0, accept: Some(acc_bie) },
        RuleSpec { pattern: r#"不要(?=[\x{4e00}-\x{9fff}])"#, triggers: &["不要"], priority: 78, anchor_group: 0, accept: Some(acc_buyao) },
    ] },
    EntrySpec { id: "zh-bu-negation", rules: &[
        RuleSpec { pattern: r#"不(?=[\x{4e00}-\x{9fff}])"#, triggers: &["不"], priority: 52, anchor_group: 0, accept: Some(acc_bu) },
    ] },
    EntrySpec { id: "zh-mei-negation", rules: &[
        RuleSpec { pattern: r#"没有"#, triggers: &["没有"], priority: 76, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"没(?=[\x{4e00}-\x{9fff}])"#, triggers: &["没"], priority: 64, anchor_group: 0, accept: Some(acc_mei) },
    ] },
    EntrySpec { id: "zh-hen-adjective", rules: &[
        RuleSpec { pattern: r#"很[\x{4e00}-\x{9fff}]"#, triggers: &["很"], priority: 66, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-tai-exclamation", rules: &[
        RuleSpec { pattern: r#"(?<!太)太(?!太|阳|陽|空|平|后|後|子|医|醫|师|師|公|上|学|學|行|原|仓|倉|湖|白|常|仆|僕|史|守|尉|监|監|虚|虛|极|極|祖|宗|和|康|清|乙|初|傅|甲|保|古|爷|爺)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{0,8}了"#, triggers: &["太"], priority: 74, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-zui-superlative", rules: &[
        RuleSpec { pattern: r#"最[\x{4e00}-\x{9fff}]"#, triggers: &["最"], priority: 66, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-bi-comparison", rules: &[
        RuleSpec { pattern: r#"[\x{4e00}-\x{9fff}]{1,6}比[\x{4e00}-\x{9fff}]{1,6}(?:更|还|還|多|少|大|小|高|低|快|慢|好|早|晚|漂亮|聪明|聰明|贵|貴|便宜|远|遠|近|冷|热|熱|忙|累|喜欢|喜歡|爱|愛|想|能|快乐|快樂|高兴|高興)"#, triggers: &["比"], priority: 84, anchor_group: 0, accept: Some(acc_bi_1) },
        RuleSpec { pattern: r#"比(?=[\x{4e00}-\x{9fff}])"#, triggers: &["比"], priority: 70, anchor_group: 0, accept: Some(acc_bi_2) },
    ] },
    EntrySpec { id: "zh-compare-yiyang", rules: &[
        RuleSpec { pattern: r#"(?:跟|和|同)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,12}一样"#, triggers: &["一样"], priority: 88, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-yue-yue", rules: &[
        RuleSpec { pattern: r#"越来越[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{0,8}"#, triggers: &["越来越"], priority: 84, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"越[^。！？!?\n．﹖﹗]{1,12}越[^。！？!?\n．﹖﹗]{1,8}"#, triggers: &["越"], priority: 82, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-measure-word", rules: &[
        RuleSpec { pattern: r#"(?:这|那|哪|一|二|两|三|四|五|六|七|八|九|十|几|多少|半|每)(?:个|位|本|张|只|条|件|杯|瓶|次|天|年|点|块|元|口|双|台|辆|间|层|岁|分钟|小时|周|个月)"#, triggers: &["个", "位", "本", "张", "只", "条", "件", "杯", "瓶", "次", "天", "年", "点", "块", "元", "口", "双", "台", "辆", "间", "层", "岁", "分钟", "小时", "周", "个月"], priority: 80, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-liang-two", rules: &[
        RuleSpec { pattern: r#"两(?:个|位|本|张|只|条|件|杯|瓶|次|天|年|点|块|元|口|双|台|辆|间|层|岁|分钟|小时|周|百|千|万)"#, triggers: &["两"], priority: 86, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-question-ma", rules: &[
        RuleSpec { pattern: r#"吗(?!啡)[？?]?"#, triggers: &["吗"], priority: 82, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-question-word", rules: &[
        RuleSpec { pattern: r#"(?:什么时候|什麼時候|为什么|為什麼|怎么样|怎麼樣|怎么|怎麼|什么|什麼|哪儿|哪兒|哪里|哪裡|哪个|哪個|哪些|哪位|谁|誰|多少|(?<!无)几(?!乎|何|率)|哪(?!怕|吒))"#, triggers: &["什么", "什麼", "怎么", "怎麼", "哪", "谁", "誰", "多少", "几"], priority: 84, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-ne-particle", rules: &[
        RuleSpec { pattern: r#"呢[？?]?"#, triggers: &["呢"], priority: 78, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-ba-particle", rules: &[
        RuleSpec { pattern: r#"(?<![酒网網书書咖茶氧])吧(?!台|臺|女|托|嗒|唧|儿|兒)[！!。.？?]?"#, triggers: &["吧"], priority: 74, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-qing-request", rules: &[
        RuleSpec { pattern: r#"请问|请(?=[\x{4e00}-\x{9fff}])"#, triggers: &["请"], priority: 72, anchor_group: 0, accept: Some(acc_qing) },
    ] },
    EntrySpec { id: "zh-yixia-soften", rules: &[
        RuleSpec { pattern: r#"(?<=[\x{4e00}-\x{9fff}])一下"#, triggers: &["一下"], priority: 76, anchor_group: 0, accept: Some(acc_yixia) },
    ] },
    EntrySpec { id: "zh-verb-reduplication", rules: &[
        RuleSpec { pattern: r#"(?:看看|试试|想想|说说|问问|走走|坐坐|听听|写写|读读|玩玩|等等|聊聊|休息休息|学习学习|讨论讨论|介绍介绍|看一看|试一试|想一想|问一问)"#, triggers: &["看看", "试试", "想想", "说说", "问问", "走走", "坐坐", "听听", "写写", "读读", "玩玩", "等等", "聊聊", "休息休息", "学习学习", "讨论讨论", "介绍介绍", "看一看", "试一试", "想一想", "问一问"], priority: 76, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-dou-all", rules: &[
        RuleSpec { pattern: r#"(?<![首成京古故国國建定迁遷])都(?![市城尉督察统統护護卫衛])"#, triggers: &["都"], priority: 64, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-ye-also", rules: &[
        RuleSpec { pattern: r#"也(?![许許，,。！？!?；;：:、\n])"#, triggers: &["也"], priority: 62, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-hai-continuation", rules: &[
        RuleSpec { pattern: r#"还是|还有|还没|还在|还能|还想|还要|还好|还可以|还差|还早|还小"#, triggers: &["还"], priority: 68, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-zai-again", rules: &[
        RuleSpec { pattern: r#"再(?!见)"#, triggers: &["再"], priority: 62, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-you-again", rules: &[
        RuleSpec { pattern: r#"又"#, triggers: &["又"], priority: 60, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-jiu-then", rules: &[
        RuleSpec { pattern: r#"(?<![成造迁遷将將高屈俯终終])就(?!业|業|职|職|餐|寝|寢|绪|緒|近|范|範|任|学|學|诊|診|医|醫|世|义|義|擒|缚|縛|木|难|難|典|刑|教|坐|位|道|手|伴)"#, triggers: &["就"], priority: 58, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-cai-only-then", rules: &[
        RuleSpec { pattern: r#"(?<![刚剛方适適人天口文英才奇俊贤賢秀多有大高全专專通博栋棟奴蠢庸歪鬼茂怪小])才(?!华華干幹子学學气氣女艺藝智情思略识識德行)"#, triggers: &["才"], priority: 60, anchor_group: 0, accept: Some(acc_cai) },
    ] },
    EntrySpec { id: "zh-zhi-only", rules: &[
        RuleSpec { pattern: r#"(?<![一两兩三四五六七八九十几幾这這那每船舰艦舟形单單影])只(?!好|要|怕|得|消|身|字)"#, triggers: &["只"], priority: 60, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-cong-dao", rules: &[
        RuleSpec { pattern: r#"从[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,12}到[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,10}"#, triggers: &["从"], priority: 82, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-li-distance", rules: &[
        RuleSpec { pattern: r#"[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,10}离(?!开|開)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,10}(?:远|遠|近|有)"#, triggers: &["离"], priority: 82, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-dui-preposition", rules: &[
        RuleSpec { pattern: r#"(?<![反相针針面应應核比校配绝絕无無成作敌敵])对(?:我们|你们|他们|她们|它们|这个|那个|我|你|他|她|它|学习|工作|生活|身体|别人|朋友|老师|中国|中文|汉语|日本|日语|英语|历史|艺术|音乐|运动|游戏|未来)"#, triggers: &["对"], priority: 72, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-causative-rang", rules: &[
        RuleSpec { pattern: r#"(让|叫|使|令)[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,6}(?:去|来|來|做|看|听|聽|说|說|写|寫|吃|喝|买|買|拿|给|給|帮|幫|等|走|进|進|出|笑|哭|高兴|高興|生气|生氣|担心|擔心|放心|明白|知道|感动|感動|吃惊|吃驚|回家|休息|学习|學習|一起)"#, triggers: &["让", "叫", "使", "令"], priority: 82, anchor_group: 1, accept: Some(acc_causative) },
    ] },
    EntrySpec { id: "zh-gei-benefactive", rules: &[
        RuleSpec { pattern: r#"给(?:我们|你们|他们|她们|它们|大家|妈妈|爸爸|老师|朋友|我|你|他|她|它)"#, triggers: &["给"], priority: 62, anchor_group: 0, accept: Some(acc_gei) },
        RuleSpec { pattern: r#"(?:送|交|借|还|還|写|寫|买|買|做|拿|递|遞|分|卖|賣|带|帶)给"#, triggers: &["给"], priority: 70, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-he-conjunction", rules: &[
        RuleSpec { pattern: r#"(?:我们|你们|他们|她们|它们|我|你|他|她|它|老师|同学|朋友|家人|爸爸|妈妈|哥哥|姐姐|弟弟|妹妹)(?:和|跟|同|与)(?!解|气|氣|平|好|睦|谈|談|约|約|缓|緩|谐|諧|煦|暖|乐|樂|声|聲|尚|着|著|随|隨|意|时|時|学|學|事|情|样|樣|志|居|胞|盟|期|步|等|级|級|类|類|性|化|其|会|會|否|此)[[\x{4e00}-\x{9fff}]]{1,4}"#, triggers: &["和", "跟", "同", "与"], priority: 50, anchor_group: 0, accept: None },
        RuleSpec { pattern: r#"[\x{4e00}-\x{9fff}]{1,4}和(?![解气氣平好睦谈談约約缓緩谐諧煦暖乐樂声聲尚蔼藹婉悦悅顺順亲親善美风風雨丽麗])[\x{4e00}-\x{9fff}]{1,4}"#, triggers: &["和"], priority: 48, anchor_group: 0, accept: Some(acc_he) },
    ] },
    EntrySpec { id: "zh-danshi-contrast", rules: &[
        RuleSpec { pattern: r#"(?:但是|可是|不过|然而)"#, triggers: &["但是", "可是", "不过", "然而"], priority: 72, anchor_group: 0, accept: Some(acc_danshi) },
    ] },
    EntrySpec { id: "zh-erqie-addition", rules: &[
        RuleSpec { pattern: r#"(?:而且|并且|况且|何况)"#, triggers: &["而且", "并且", "况且", "何况"], priority: 70, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-huozhe-or", rules: &[
        RuleSpec { pattern: r#"或者"#, triggers: &["或者"], priority: 70, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-weile-purpose", rules: &[
        RuleSpec { pattern: r#"为了"#, triggers: &["为了"], priority: 74, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-direction-complement", rules: &[
        RuleSpec { pattern: r#"[\x{4e00}-\x{9fff}](?:起来|下去|下来|出来|出去|进来|进去|上来|上去|过来|过去|回来|回去)"#, triggers: &["来", "去"], priority: 78, anchor_group: 0, accept: Some(acc_direction) },
    ] },
    EntrySpec { id: "zh-resultative-complement", rules: &[
        RuleSpec { pattern: r#"(?:吃|看|听|说|写|做|学|买|拿|放|洗|打|找|想|记|开|关|穿|走|跑|站|坐|睡|醒|改|修|准备|打扫|用|读|翻译|看|听|写|做|买|吃|喝)(?:完|好|到|见|懂|清楚|干净|开|上|下|成|坏|错|会|掉|光|遍|住)"#, triggers: &["完", "好", "到", "见", "懂", "清楚", "干净", "开", "上", "下", "成", "坏", "错", "会", "掉", "光", "遍", "住"], priority: 80, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-potential-complement", rules: &[
        RuleSpec { pattern: r#"[\x{4e00}-\x{9fff}][得不](?:懂|见|完|好|到|着|了|起|下|上|出|进|开|住|动|清楚|住)"#, triggers: &["得", "不"], priority: 82, anchor_group: 0, accept: Some(acc_potential) },
        RuleSpec { pattern: r#"[\x{4e00}-\x{9fff}]不了|[\x{4e00}-\x{9fff}]不起|[\x{4e00}-\x{9fff}]得及"#, triggers: &["不了", "不起", "得及"], priority: 80, anchor_group: 0, accept: Some(acc_potential) },
    ] },
    EntrySpec { id: "zh-zhuyu-predicate", rules: &[
        RuleSpec { pattern: r#"(?:这本书|那本书|这个|那个|今天|明天|昨天|我|你|他|她|我们|他们)"#, triggers: &["这本书", "那本书", "这个", "那个", "今天", "明天", "昨天", "我", "你", "他", "她", "我们", "他们"], priority: 15, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-ordinary-verb-category", rules: &[
        RuleSpec { pattern: r#"(?:我|你|他|她|它|我们|你们|他们|老师|学生|妈妈|爸爸|朋友)[\x{4e00}-\x{9fff}]{1,6}(?:喝|吃|看|听|说|写|读|学|去|来|做|买|卖|给|拿|放|开|关|坐|走|跑|玩|睡|工作|学习|喜欢|爱|想|知道|明白)"#, triggers: &["我", "你", "他", "她", "它", "我们", "你们", "他们", "老师", "学生", "妈妈", "爸爸", "朋友"], priority: 20, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-zhi-suoyi-shi-yinwei", rules: &[
        RuleSpec { pattern: r#"之所以[^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{1,16}(?:[，,][^。！？!?，,；;：:、\n．﹐﹑﹒﹔﹕︰]{0,12})?(?:是因为|是因為|是由于|是由於|就是因为|就是因為)"#, triggers: &["之所以"], priority: 116, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-yuqi-buru", rules: &[
        RuleSpec { pattern: r#"与其[^。！？!?\n．﹖﹗]{1,26}(?:不如|还不如|倒不如)"#, triggers: &["与其"], priority: 114, anchor_group: 0, accept: None },
    ] },
    EntrySpec { id: "zh-fei-bu-ke", rules: &[
        RuleSpec { pattern: r#"非[^。！？!?\n．﹖﹗]{1,10}(?:不可|不行)"#, triggers: &["非"], priority: 112, anchor_group: 0, accept: None },
    ] },
];

struct CompiledRule {
    regex: FancyRegex,
    triggers: &'static [&'static str],
    priority: i32,
    anchor_group: usize,
    accept: Option<fn(&MatchCtx<'_>) -> bool>,
}

struct CompiledEntry {
    id: &'static str,
    rules: Vec<CompiledRule>,
}

/// Every rule is compiled exactly once on first use.
static ENTRIES: LazyLock<Vec<CompiledEntry>> = LazyLock::new(|| {
    ENTRY_SPECS
        .iter()
        .map(|entry| CompiledEntry {
            id: entry.id,
            rules: entry
                .rules
                .iter()
                .map(|rule| CompiledRule {
                    regex: FancyRegex::new(rule.pattern).unwrap_or_else(|err| {
                        panic!(
                            "invalid Chinese grammar regex for {}: {} ({})",
                            entry.id, rule.pattern, err
                        )
                    }),
                    triggers: rule.triggers,
                    priority: rule.priority,
                    anchor_group: rule.anchor_group,
                    accept: rule.accept,
                })
                .collect(),
        })
        .collect()
});

/// One accepted grammar match. Offsets are UTF-16 code-unit indices into the
/// searched (Simplified-normalized) text, end exclusive.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ZhMatch {
    pub entry_id: &'static str,
    pub priority: i32,
    pub char_start: usize,
    pub char_end: usize,
}

fn is_blank(s: &str) -> bool {
    s.chars().all(|c| c.is_whitespace())
}

fn byte_to_utf16(s: &str, byte_idx: usize) -> usize {
    s[..byte_idx].chars().map(|c| c.len_utf16()).sum()
}

/// Runs the full Chinese grammar matcher on Simplified-normalized text.
///
/// Mirrors the former Kotlin loop: each entry contributes its first rule whose
/// leftmost match passes the rule's accept predicate; entries are ranked by
/// priority descending, anchor start, anchor end, and catalog order (stable),
/// then capped at `max`.
pub fn match_sentence(text: &str, max: usize) -> Vec<ZhMatch> {
    match_sentence_impl(text, max, true)
}

fn match_sentence_impl(text: &str, max: usize, prefilter: bool) -> Vec<ZhMatch> {
    if max == 0 || text.is_empty() || is_blank(text) {
        return Vec::new();
    }
    let mut hits: Vec<ZhMatch> = Vec::new();
    for entry in ENTRIES.iter() {
        for rule in entry.rules.iter() {
            if prefilter && !rule.triggers.iter().any(|t| text.contains(t)) {
                continue;
            }
            let (anchor_start, anchor_end) = if rule.anchor_group > 0 {
                let caps = match rule.regex.captures(text) {
                    Ok(Some(caps)) => caps,
                    Ok(None) => continue,
                    Err(err) => {
                        panic!("Chinese grammar regex runtime error in {}: {}", entry.id, err)
                    }
                };
                let Some(full) = caps.get(0) else { continue };
                let (full_start, full_end) = (full.start(), full.end());
                let ctx = MatchCtx {
                    s: text,
                    start: full_start,
                    end: full_end,
                    value: &text[full_start..full_end],
                };
                if let Some(accept) = rule.accept {
                    if !accept(&ctx) {
                        continue;
                    }
                }
                match caps.get(rule.anchor_group) {
                    Some(group) => (group.start(), group.end()),
                    None => (full_start, full_end),
                }
            } else {
                let m = match rule.regex.find(text) {
                    Ok(Some(m)) => m,
                    Ok(None) => continue,
                    Err(err) => {
                        panic!("Chinese grammar regex runtime error in {}: {}", entry.id, err)
                    }
                };
                let (start, end) = (m.start(), m.end());
                let ctx = MatchCtx {
                    s: text,
                    start,
                    end,
                    value: &text[start..end],
                };
                if let Some(accept) = rule.accept {
                    if !accept(&ctx) {
                        continue;
                    }
                }
                (start, end)
            };
            let hit = ZhMatch {
                entry_id: entry.id,
                priority: rule.priority,
                char_start: byte_to_utf16(text, anchor_start),
                char_end: byte_to_utf16(text, anchor_end),
            };
            match hits.iter().position(|h| h.entry_id == entry.id) {
                Some(i) if rule.priority > hits[i].priority => {
                    hits.remove(i);
                    hits.push(hit);
                }
                Some(_) => {}
                None => hits.push(hit),
            }
            break;
        }
    }
    hits.sort_by(|a, b| {
        b.priority
            .cmp(&a.priority)
            .then(a.char_start.cmp(&b.char_start))
            .then(a.char_end.cmp(&b.char_end))
    });
    hits.truncate(max);
    hits
}

/// Recovers the anchor surface from the searched text (UTF-16 offsets).
pub fn anchor_of<'a>(text: &'a str, m: &ZhMatch) -> &'a str {
    let mut start_byte = None;
    let mut end_byte = None;
    let mut utf16 = 0usize;
    for (byte_idx, ch) in text.char_indices() {
        if utf16 == m.char_start {
            start_byte = Some(byte_idx);
        }
        if utf16 == m.char_end {
            end_byte = Some(byte_idx);
            break;
        }
        utf16 += ch.len_utf16();
    }
    if end_byte.is_none() && utf16 == m.char_end {
        end_byte = Some(text.len());
    }
    match (start_byte, end_byte) {
        (Some(s), Some(e)) => &text[s..e],
        _ => "",
    }
}

// ===========================================================================
// JNI exports for com.huabi.lens.nativebridge.ChineseGrammarNative
// ===========================================================================

fn jni_panic_message(payload: Box<dyn std::any::Any + Send>) -> String {
    if let Some(s) = payload.downcast_ref::<&str>() {
        (*s).to_string()
    } else if let Some(s) = payload.downcast_ref::<String>() {
        s.clone()
    } else {
        "unknown panic payload".to_string()
    }
}

fn jni_throw(env: &mut JNIEnv, msg: String) {
    let _ = env.throw_new("java/lang/IllegalStateException", msg.as_str());
}

/// Read a Java String as raw UTF-16 code units so offsets are exact Kotlin
/// `String` indices (surrogate pairs and lone surrogates included).
fn read_jstring_utf16(env: &mut JNIEnv, text: &JString) -> Result<Vec<u16>, String> {
    let raw_ptr = env.get_raw();
    if raw_ptr.is_null() {
        return Err("null JNIEnv".to_string());
    }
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

fn decode_utf16_lossless_len(units: &[u16]) -> String {
    char::decode_utf16(units.iter().copied())
        .map(|r| r.unwrap_or(char::REPLACEMENT_CHARACTER))
        .collect()
}

fn new_string_array_or_throw(env: &mut JNIEnv, values: &[String], what: &str) -> jobjectArray {
    let build = (|| -> Result<jobjectArray, String> {
        let arr = env
            .new_object_array(values.len() as jint, "java/lang/String", JObject::null())
            .map_err(|e| format!("new_object_array: {e}"))?;
        for (i, value) in values.iter().enumerate() {
            let jstr = env
                .new_string(value)
                .map_err(|e| format!("new_string({i}): {e}"))?;
            env.set_object_array_element(&arr, i as jint, jstr)
                .map_err(|e| format!("set_object_array_element({i}): {e}"))?;
        }
        Ok(arr.into_raw())
    })();
    match build {
        Ok(raw) => raw,
        Err(msg) => {
            jni_throw(env, format!("huabi_core {what} failed: {msg}"));
            std::ptr::null_mut()
        }
    }
}

/// `ChineseGrammarNative.nativeMatchChineseGrammar(text, max): Array<String>`
///
/// Each row is `entryId \t priority \t charStart \t charEnd` with UTF-16
/// offsets (`charEnd` exclusive), already ordered and capped at `max`.
#[no_mangle]
pub extern "system" fn Java_com_huabi_lens_nativebridge_ChineseGrammarNative_nativeMatchChineseGrammar<
    'local,
>(
    mut env: JNIEnv<'local>,
    _this: JObject<'local>,
    text: JString<'local>,
    max: jint,
) -> jobjectArray {
    let what = "matchChineseGrammar";
    let outcome = catch_unwind(AssertUnwindSafe(
        || -> Result<Vec<String>, String> {
            if max <= 0 {
                return Ok(Vec::new());
            }
            let units = read_jstring_utf16(&mut env, &text)?;
            let decoded = decode_utf16_lossless_len(&units);
            let matches = match_sentence(&decoded, max as usize);
            Ok(matches
                .into_iter()
                .map(|m| {
                    format!(
                        "{}\t{}\t{}\t{}",
                        m.entry_id, m.priority, m.char_start, m.char_end
                    )
                })
                .collect())
        },
    ));
    match outcome {
        Ok(Ok(rows)) => new_string_array_or_throw(&mut env, &rows, what),
        Ok(Err(msg)) => {
            jni_throw(&mut env, format!("huabi_core {what} failed: {msg}"));
            std::ptr::null_mut()
        }
        Err(payload) => {
            jni_throw(
                &mut env,
                format!("huabi_core {what} panicked: {}", jni_panic_message(payload)),
            );
            std::ptr::null_mut()
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const OWN_EXAMPLES: &[(&str, &str)] = &[
        ("zh-shi-de-focus", r#"我是昨天来的。"#),
        ("zh-shi-de-focus", r#"他是坐飞机去的北京。"#),
        ("zh-ba-construction", r#"我把书放在桌子上了。"#),
        ("zh-ba-construction", r#"请把窗户打开。"#),
        ("zh-bei-passive", r#"我的手机被偷了。"#),
        ("zh-bei-passive", r#"门被风关上了。"#),
        ("zh-shi-haishi", r#"你是学生还是老师？"#),
        ("zh-shi-haishi", r#"我们坐地铁还是坐公交车？"#),
        ("zh-yinwei-suoyi", r#"因为下雨了，所以我没去公园。"#),
        ("zh-yinwei-suoyi", r#"因为太贵，所以我没有买。"#),
        ("zh-suiran-danshi", r#"虽然天气很冷，但是我还是去跑步了。"#),
        ("zh-suiran-danshi", r#"虽然很累，可是他很开心。"#),
        ("zh-ruguo-jiu", r#"如果明天有时间，我就去看你。"#),
        ("zh-ruguo-jiu", r#"要是你不喜欢，就告诉我。"#),
        ("zh-zhiyao-jiu", r#"只要努力，就一定能学会。"#),
        ("zh-zhiyao-jiu", r#"只要不下雨，我们就去爬山。"#),
        ("zh-zhiyou-cai", r#"只有多练习，才能说好中文。"#),
        ("zh-zhiyou-cai", r#"只有他有钥匙。"#),
        ("zh-budan-erqie", r#"他不但会说英语，而且会说日语。"#),
        ("zh-budan-erqie", r#"这件事不仅重要，而且很紧急。"#),
        ("zh-jiran-jiu", r#"既然你来了，就一起吃饭吧。"#),
        ("zh-jiran-jiu", r#"既然决定了，就不要放弃。"#),
        ("zh-wulun-dou", r#"无论多忙，他都会坚持读书。"#),
        ("zh-wulun-dou", r#"不管天气怎么样，我们都要出发。"#),
        ("zh-jishi-ye", r#"即使下雨，我也会去。"#),
        ("zh-jishi-ye", r#"哪怕再难，我们也要试试。"#),
        ("zh-chule-yiwai", r#"除了汉语以外，他还会说法语。"#),
        ("zh-chule-yiwai", r#"除了周末，我每天都很忙。"#),
        ("zh-yibian-yibian", r#"他一边听音乐，一边写作业。"#),
        ("zh-yibian-yibian", r#"我们一边走，一边聊天吧。"#),
        ("zh-yi-jiu", r#"我一回家就睡觉。"#),
        ("zh-yi-jiu", r#"他一紧张就说不出话。"#),
        ("zh-xian-zai", r#"我先洗手，再吃饭。"#),
        ("zh-xian-zai", r#"先做完作业，然后去玩。"#),
        ("zh-lian-dou", r#"他连自己的名字都不会写。"#),
        ("zh-lian-dou", r#"连小孩子也知道这个道理。"#),
        ("zh-chufei", r#"除非你替我值班，否则我不能去。"#),
        ("zh-chufei", r#"除非下雨，否则比赛照常进行。"#),
        ("zh-yiwei-zhe", r#"我们以质量为中心。"#),
        ("zh-yiwei-zhe", r#"他以朋友的身份参加了会议。"#),
        ("zh-de-possessive", r#"这是我的书。"#),
        ("zh-de-possessive", r#"漂亮的花开了。"#),
        ("zh-de-complement", r#"他说得很快。"#),
        ("zh-de-complement", r#"她高兴得跳了起来。"#),
        ("zh-di-adverbial", r#"他认真地学习。"#),
        ("zh-di-adverbial", r#"请慢慢地走。"#),
        ("zh-shi-copula", r#"他是我的朋友。"#),
        ("zh-shi-copula", r#"我是学生。"#),
        ("zh-you-existence", r#"我有一本书。"#),
        ("zh-you-existence", r#"教室里有很多学生。"#),
        ("zh-zai-location", r#"他现在在家里。"#),
        ("zh-zai-location", r#"我们在图书馆学习。"#),
        ("zh-zai-progressive", r#"他正在打电话呢。"#),
        ("zh-zai-progressive", r#"我在看书。"#),
        ("zh-le-aspect", r#"我昨天买了一本书。"#),
        ("zh-le-aspect", r#"下雨了。"#),
        ("zh-guo-experience", r#"我去过北京。"#),
        ("zh-guo-experience", r#"我没吃过这个菜。"#),
        ("zh-zhe-state", r#"门开着。"#),
        ("zh-zhe-state", r#"他拿着一本书。"#),
        ("zh-hui-ability", r#"我会说中文。"#),
        ("zh-hui-ability", r#"明天会下雨。"#),
        ("zh-neng-ability", r#"他今天不能来上课。"#),
        ("zh-neng-ability", r#"我能帮你。"#),
        ("zh-keyi-permission", r#"我可以进来吗？"#),
        ("zh-keyi-permission", r#"你可以坐地铁去。"#),
        ("zh-yao-want", r#"我要一杯茶。"#),
        ("zh-yao-want", r#"明天我们要考试。"#),
        ("zh-xiang-want", r#"我想去中国旅行。"#),
        ("zh-xiang-want", r#"我想你了。"#),
        ("zh-yinggai", r#"你应该多休息。"#),
        ("zh-yinggai", r#"我们明天应该早点出发。"#),
        ("zh-bixu-dei", r#"我们必须遵守规则。"#),
        ("zh-bixu-dei", r#"我得走了。"#),
        ("zh-bie-prohibition", r#"别忘了带伞。"#),
        ("zh-bie-prohibition", r#"请不要在教室里吃东西。"#),
        ("zh-bu-negation", r#"我不喝咖啡。"#),
        ("zh-bu-negation", r#"今天不冷。"#),
        ("zh-mei-negation", r#"我昨天没有去学校。"#),
        ("zh-mei-negation", r#"他没有告诉我。"#),
        ("zh-hen-adjective", r#"今天很热。"#),
        ("zh-hen-adjective", r#"她很高兴。"#),
        ("zh-tai-exclamation", r#"这个太贵了。"#),
        ("zh-tai-exclamation", r#"太好了！"#),
        ("zh-zui-superlative", r#"这是我最喜欢的电影。"#),
        ("zh-zui-superlative", r#"他跑得最快。"#),
        ("zh-bi-comparison", r#"他比我高。"#),
        ("zh-bi-comparison", r#"今天比昨天冷一点儿。"#),
        ("zh-compare-yiyang", r#"我的书跟你的书一样。"#),
        ("zh-compare-yiyang", r#"他和我一样高。"#),
        ("zh-yue-yue", r#"天气越来越冷了。"#),
        ("zh-yue-yue", r#"他越说越快。"#),
        ("zh-measure-word", r#"我想买两本书。"#),
        ("zh-measure-word", r#"这张桌子很大。"#),
        ("zh-liang-two", r#"我们班有两个学生。"#),
        ("zh-liang-two", r#"他买了两个苹果。"#),
        ("zh-question-ma", r#"你是老师吗？"#),
        ("zh-question-ma", r#"他明天会来吗？"#),
        ("zh-question-word", r#"你叫什么名字？"#),
        ("zh-question-word", r#"你去哪儿？"#),
        ("zh-ne-particle", r#"我很好，你呢？"#),
        ("zh-ne-particle", r#"他在做什么呢？"#),
        ("zh-ba-particle", r#"我们一起吃饭吧。"#),
        ("zh-ba-particle", r#"你是新来的同学吧？"#),
        ("zh-qing-request", r#"请坐。"#),
        ("zh-qing-request", r#"请问，洗手间在哪里？"#),
        ("zh-yixia-soften", r#"请等一下。"#),
        ("zh-yixia-soften", r#"我可以问一下吗？"#),
        ("zh-verb-reduplication", r#"让我看看。"#),
        ("zh-verb-reduplication", r#"你再想想吧。"#),
        ("zh-dou-all", r#"我们都是学生。"#),
        ("zh-dou-all", r#"他们都很高兴。"#),
        ("zh-ye-also", r#"我也喜欢音乐。"#),
        ("zh-ye-also", r#"今天也很热。"#),
        ("zh-hai-continuation", r#"他还在睡觉。"#),
        ("zh-hai-continuation", r#"我还想去一次。"#),
        ("zh-zai-again", r#"请再说一遍。"#),
        ("zh-zai-again", r#"我明天再来。"#),
        ("zh-you-again", r#"他又迟到了。"#),
        ("zh-you-again", r#"她又聪明又努力。"#),
        ("zh-jiu-then", r#"他六点就起床了。"#),
        ("zh-jiu-then", r#"没问题，我马上就来。"#),
        ("zh-cai-only-then", r#"他十点才来。"#),
        ("zh-cai-only-then", r#"只有努力才能成功。"#),
        ("zh-zhi-only", r#"我只有一个哥哥。"#),
        ("zh-zhi-only", r#"他只喝咖啡。"#),
        ("zh-cong-dao", r#"从我家到学校很近。"#),
        ("zh-cong-dao", r#"我们上课从八点到十点。"#),
        ("zh-li-distance", r#"我家离学校很近。"#),
        ("zh-li-distance", r#"这里离车站远吗？"#),
        ("zh-dui-preposition", r#"他对我很好。"#),
        ("zh-dui-preposition", r#"我对中国文化很感兴趣。"#),
        ("zh-causative-rang", r#"妈妈让我早点回家。"#),
        ("zh-causative-rang", r#"这个消息使大家很吃惊。"#),
        ("zh-gei-benefactive", r#"他给我买了一本书。"#),
        ("zh-gei-benefactive", r#"请把这本书给他。"#),
        ("zh-he-conjunction", r#"我和他是朋友。"#),
        ("zh-he-conjunction", r#"桌上有书和笔。"#),
        ("zh-danshi-contrast", r#"我想去，但是我没有时间。"#),
        ("zh-danshi-contrast", r#"这个很好，不过有点贵。"#),
        ("zh-erqie-addition", r#"我喜欢运动，而且每天跑步。"#),
        ("zh-erqie-addition", r#"他会说英语，并且会说日语。"#),
        ("zh-huozhe-or", r#"明天或者后天都可以。"#),
        ("zh-huozhe-or", r#"我们可以坐地铁或者坐公交。"#),
        ("zh-weile-purpose", r#"为了学好中文，他每天练习。"#),
        ("zh-weile-purpose", r#"这是为了你好。"#),
        ("zh-direction-complement", r#"他站起来回答问题。"#),
        ("zh-direction-complement", r#"请把书拿出来。"#),
        ("zh-resultative-complement", r#"我吃完饭了。"#),
        ("zh-resultative-complement", r#"你听懂了吗？"#),
        ("zh-potential-complement", r#"这本书我看得懂。"#),
        ("zh-potential-complement", r#"老师说的话我听不懂。"#),
        ("zh-zhuyu-predicate", r#"这本书我看过。"#),
        ("zh-zhuyu-predicate", r#"他身体很好。"#),
        ("zh-ordinary-verb-category", r#"我每天喝茶。"#),
        ("zh-ordinary-verb-category", r#"他们昨天去了公园。"#),
        ("zh-zhi-suoyi-shi-yinwei", r#"他之所以成功，是因为他一直很努力。"#),
        ("zh-zhi-suoyi-shi-yinwei", r#"我之所以没来，是因为生病了。"#),
        ("zh-yuqi-buru", r#"与其在家等着，不如出去走走。"#),
        ("zh-yuqi-buru", r#"与其买新的，还不如先修一修。"#),
        ("zh-fei-bu-ke", r#"这件事非做不可。"#),
        ("zh-fei-bu-ke", r#"今天非把它修好不行。"#),
    ];

    fn ids(sentence: &str, max: usize) -> Vec<&'static str> {
        match_sentence(sentence, max)
            .into_iter()
            .map(|m| m.entry_id)
            .collect()
    }

    fn assert_finds(sentence: &str, id: &str) {
        assert!(
            ids(sentence, 50).contains(&id),
            "expected {id} in: {sentence} (got {:?})",
            detail(sentence, 50)
        );
    }

    fn assert_avoids(sentence: &str, id: &str) {
        assert!(
            !ids(sentence, 50).contains(&id),
            "did not expect {id} in: {sentence} (got {:?})",
            detail(sentence, 50)
        );
    }

    fn detail(sentence: &str, max: usize) -> Vec<String> {
        match_sentence(sentence, max)
            .into_iter()
            .map(|m| format!("{}@{}:{}", m.entry_id, anchor_of(sentence, &m), m.priority))
            .collect()
    }

    fn anchor_for(sentence: &str, id: &str) -> String {
        let m = match_sentence(sentence, 50)
            .into_iter()
            .find(|m| m.entry_id == id)
            .unwrap_or_else(|| panic!("missing {id} in {sentence}"));
        anchor_of(sentence, &m).to_string()
    }

    #[test]
    fn catalog_has_all_eighty_one_entries_and_104_rules() {
        let entries = &*ENTRIES;
        assert_eq!(81, entries.len());
        let total_rules: usize = entries.iter().map(|e| e.rules.len()).sum();
        assert_eq!(104, total_rules);
        assert_eq!("zh-shi-de-focus", entries[0].id);
        assert_eq!("zh-fei-bu-ke", entries[80].id);
        let mut seen = std::collections::HashSet::new();
        for e in entries {
            assert!(seen.insert(e.id), "duplicate entry id {}", e.id);
            assert!(!e.rules.is_empty());
        }
        let causative = entries.iter().find(|e| e.id == "zh-causative-rang").unwrap();
        assert_eq!(1, causative.rules[0].anchor_group);
        let first = &entries[0];
        assert_eq!((120, 115), (first.rules[0].priority, first.rules[1].priority));
    }

    #[test]
    fn trigger_prefilter_is_semantically_transparent() {
        let mut sentences: Vec<&str> = OWN_EXAMPLES.iter().map(|(_, s)| *s).collect();
        sentences.extend([
            "难道白白地看他们死吗？",
            "」章伯一想，理路卻也不錯，便道：「依你該怎麼樣，難道白白地看他們死嗎？",
            "他似乎以為不足貴的﹐因為他諱說癩以及一切近於賴的音。",
            "白刃在前，斧鑕在後，而卻走不能死也。",
            "他根本不把這件事放在心上，但是我們還是要努力的。",
            "我昨天沒有去學校，因為我生病了，所以在家休息。",
            "😀我觉得这本书我看得懂😀。",
            "桌子上的书和笔都是我的。",
            "这里的风景越来越漂亮了。",
            "他一边听音乐，一边写作业，觉得非常开心。",
        ]);
        for sentence in sentences {
            for max in [1usize, 6, 50] {
                assert_eq!(
                    match_sentence_impl(sentence, max, true),
                    match_sentence_impl(sentence, max, false),
                    "trigger prefilter changed result for {sentence}"
                );
            }
        }
        for entry in ENTRIES.iter() {
            for rule in entry.rules.iter() {
                assert!(!rule.triggers.is_empty(), "missing triggers for {}", entry.id);
            }
        }
    }

    #[test]
    fn every_grammar_point_matches_its_own_bundled_examples() {
        let mut misses = Vec::new();
        for (id, sentence) in OWN_EXAMPLES {
            if !ids(sentence, 50).contains(id) {
                misses.push(format!("{id}: {sentence}"));
            }
        }
        assert!(misses.is_empty(), "own examples not matched: {misses:?}");
    }

    #[test]
    fn core_structures_and_anchors() {
        let text = "因为下雨了，所以我没有去公园。";
        let found = match_sentence(text, 8);
        let found_ids: Vec<&str> = found.iter().map(|m| m.entry_id).collect();
        assert!(found_ids.contains(&"zh-yinwei-suoyi"));
        for m in &found {
            let anchor = anchor_of(text, m);
            assert!(!anchor.is_empty());
            assert!(text.contains(anchor));
        }
        assert_finds("我把书放在桌子上了。", "zh-ba-construction");
        assert_finds("我的手机被偷了。", "zh-bei-passive");
        assert_finds("我是昨天来的。", "zh-shi-de-focus");
        assert_finds("我去过北京。", "zh-guo-experience");
        assert_finds("门开着。", "zh-zhe-state");
        assert_finds("我昨天买了一本书。", "zh-le-aspect");
        assert_finds("这是我最喜欢的电影。", "zh-de-possessive");

        let conjunction = match_sentence("他不但会说英语，而且会说日语。", 4);
        assert_eq!("zh-budan-erqie", conjunction[0].entry_id);
        assert!(anchor_of("他不但会说英语，而且会说日语。", &conjunction[0]).contains("不但"));
        assert_finds("只有多练习，才能说好中文。", "zh-zhiyou-cai");
        assert_finds("无论多忙，他都会坚持读书。", "zh-wulun-dou");
        assert_finds("他比我高。", "zh-bi-comparison");
        assert_finds("我吃完饭了。", "zh-resultative-complement");
        assert_finds("这本书我看得懂。", "zh-potential-complement");
        assert_finds("我们班有两个学生。", "zh-liang-two");
        assert_finds("你去哪儿？", "zh-question-word");
    }

    #[test]
    fn blank_and_max_caps() {
        assert!(match_sentence("", 6).is_empty());
        assert!(match_sentence("   ", 6).is_empty());
        assert!(match_sentence("我吃饭。", 0).is_empty());
        let text = "因为太贵，所以我没有买，而且没有吃。";
        let full = match_sentence(text, 50);
        assert!(full.len() >= 4, "{:?}", detail(text, 50));
        let two = match_sentence(text, 2);
        assert_eq!(2, two.len());
        assert_eq!(full[..2], two[..]);
        assert_eq!(full[..1], match_sentence(text, 1)[..]);
    }

    #[test]
    fn causal_anchor_group_is_the_trigger() {
        assert_eq!(
            "让",
            anchor_for("妈妈让我早点回家。", "zh-causative-rang")
        );
        assert_avoids("即使我去，他也不去。", "zh-causative-rang");
        assert_finds("妈妈让我早点回家。", "zh-causative-rang");
    }

    #[test]
    fn utf16_offsets_stay_exact_with_non_bmp_text() {
        let text = "😀我觉得这本书我看得懂😀。";
        let m = match_sentence(text, 50)
            .into_iter()
            .find(|m| m.entry_id == "zh-potential-complement")
            .unwrap();
        let units: Vec<u16> = text.encode_utf16().collect();
        let anchor = String::from_utf16(&units[m.char_start..m.char_end]).unwrap();
        assert_eq!("看得懂", anchor);
        assert_eq!(anchor, anchor_of(text, &m));
        // Emoji before the match contribute two UTF-16 code units each.
        assert!(m.char_start >= 4);
        let conv = match_sentence("😀我们以质量为中心。", 50);
        let yiwei = conv.iter().find(|m| m.entry_id == "zh-yiwei-zhe").unwrap();
        let units2: Vec<u16> = "😀我们以质量为中心。".encode_utf16().collect();
        let a2 = String::from_utf16(&units2[yiwei.char_start..yiwei.char_end]).unwrap();
        assert_eq!("以质量为中", a2);
    }

    #[test]
    fn copula_modals_and_negation_skip_lexical_compounds() {
        for s in [
            "但是我不知道。",
            "可是我不知道。",
            "于是我不知道。",
            "他总是迟到。",
            "只是我不知道。",
            "他只是走了。",
        ] {
            assert_avoids(s, "zh-shi-copula");
        }
        for s in ["他是我的老师。", "这就是我的书。", "他还是学生。"] {
            assert_finds(s, "zh-shi-copula");
        }
        assert_avoids("这个目的很好。", "zh-de-possessive");
        assert_avoids("他的确是老师。", "zh-de-possessive");
        assert_avoids("他仿佛睡着了似的。", "zh-de-possessive");
        assert_finds("这是我的书。", "zh-de-possessive");
        assert_avoids("我觉得很好。", "zh-de-complement");
        assert_avoids("显得很高兴。", "zh-de-complement");
        assert_avoids("我得到一本书。", "zh-de-complement");
        assert_finds("他跑得很快。", "zh-de-complement");
        assert_finds("她高兴得跳了起来。", "zh-de-complement");
        assert_avoids("我得到一本书。", "zh-potential-complement");
        assert_avoids("对不起，我迟到了。", "zh-potential-complement");
        assert_avoids("他了不起。", "zh-potential-complement");
        assert_avoids("对得起父母。", "zh-potential-complement");
        assert_avoids("我得到一本书。", "zh-bixu-dei");
        assert_finds("我得走了。", "zh-bixu-dei");
    }

    #[test]
    fn modal_volition_and_prohibition_guards() {
        assert_avoids("今天的会议很重要。", "zh-hui-ability");
        assert_avoids("这个音乐会很好听。", "zh-hui-ability");
        assert_finds("我会说中文。", "zh-hui-ability");
        assert_avoids("这项功能很好用。", "zh-neng-ability");
        assert_avoids("他的能力很强。", "zh-neng-ability");
        assert_finds("我能帮你。", "zh-neng-ability");
        assert_finds("我能见到他。", "zh-neng-ability");
        assert_avoids("这是必要的措施。", "zh-yao-want");
        assert_avoids("这是次要的问题。", "zh-yao-want");
        assert_finds("我要喝茶。", "zh-yao-want");
        assert_avoids("他的思想很深刻。", "zh-xiang-want");
        assert_avoids("这个理想很难实现。", "zh-xiang-want");
        assert_avoids("请想象一下。", "zh-xiang-want");
        assert_finds("我想去中国。", "zh-xiang-want");
        assert_avoids("我特别喜欢吃别人做的菜。", "zh-bie-prohibition");
        assert_avoids("你不用来。", "zh-bie-prohibition");
        assert_avoids("这件事不要紧。", "zh-bie-prohibition");
        assert_finds("别忘了带伞。", "zh-bie-prohibition");
        assert_finds("请不要在教室里吃东西。", "zh-bie-prohibition");
        assert_avoids("这件事不但重要，而且很紧急。", "zh-bu-negation");
        assert_avoids("他不过是个孩子。", "zh-bu-negation");
        assert_finds("我不喝咖啡。", "zh-bu-negation");
        assert_avoids("洪水淹没了村庄。", "zh-mei-negation");
        assert_avoids("这本书没收了。", "zh-mei-negation");
        assert_finds("我没去学校。", "zh-mei-negation");
        assert_avoids("太太来了。", "zh-tai-exclamation");
        assert_avoids("太阳出来了。", "zh-tai-exclamation");
        assert_avoids("他去了太原。", "zh-tai-exclamation");
        assert_finds("这个太贵了。", "zh-tai-exclamation");
    }

    #[test]
    fn comparison_particles_requests_and_adverbs() {
        assert_avoids("他比较高。", "zh-bi-comparison");
        assert_avoids("我们比赛跑步。", "zh-bi-comparison");
        assert_avoids("比如苹果。", "zh-bi-comparison");
        assert_avoids("他比划了一下。", "zh-bi-comparison");
        assert_finds("他比我高。", "zh-bi-comparison");
        assert_finds("今天比昨天冷一点儿。", "zh-bi-comparison");
        assert_avoids("吗啡是一种药物。", "zh-question-ma");
        assert_finds("你是老师吗？", "zh-question-ma");
        assert_avoids("他几乎哭了。", "zh-question-word");
        assert_avoids("哪怕下雨我也去。", "zh-question-word");
        assert_avoids("所剩无几。", "zh-question-word");
        assert_finds("你去哪儿？", "zh-question-word");
        assert_avoids("我们去酒吧。", "zh-ba-particle");
        assert_finds("我们走吧。", "zh-ba-particle");
        assert_avoids("我提交了申请材料。", "zh-qing-request");
        assert_avoids("他向大家请教。", "zh-qing-request");
        assert_finds("请坐。", "zh-qing-request");
        assert_avoids("他一下车就跑了。", "zh-yixia-soften");
        assert_avoids("天一下雨我就担心。", "zh-yixia-soften");
        assert_finds("请等一下。", "zh-yixia-soften");
        assert_avoids("我住在成都。", "zh-dou-all");
        assert_finds("我们都是学生。", "zh-dou-all");
        assert_avoids("他取得了很大的成就。", "zh-jiu-then");
        assert_avoids("这件事将就一下吧。", "zh-jiu-then");
        assert_finds("他六点就起床了。", "zh-jiu-then");
        assert_avoids("他是个人才。", "zh-cai-only-then");
        assert_avoids("他考中了秀才。", "zh-cai-only-then");
        assert_finds("只有努力才能成功。", "zh-cai-only-then");
        assert_avoids("只要努力就会成功。", "zh-zhi-only");
        assert_finds("我只喝咖啡。", "zh-zhi-only");
    }

    #[test]
    fn prepositions_conjunctions_and_clause_crossing() {
        assert_avoids("他离开家有十年了。", "zh-li-distance");
        assert_finds("我家离学校很近。", "zh-li-distance");
        assert_avoids("大家都反对我。", "zh-dui-preposition");
        assert_finds("他对我很好。", "zh-dui-preposition");
        assert_avoids("他给我一本书。", "zh-gei-benefactive");
        assert_finds("他给我买了一本书。", "zh-gei-benefactive");
        assert_finds("请把这本书给他。", "zh-gei-benefactive");
        assert_avoids("他给我吧。", "zh-gei-benefactive");
        assert_avoids("他和解了。", "zh-he-conjunction");
        assert_avoids("今天很暖和。", "zh-he-conjunction");
        assert_finds("我和他是朋友。", "zh-he-conjunction");
        assert_finds("桌上有书和笔。", "zh-he-conjunction");
        assert_avoids("他不过十岁。", "zh-danshi-contrast");
        assert_avoids("不过如此。", "zh-danshi-contrast");
        assert_finds("这个很好，但是有点贵。", "zh-danshi-contrast");
        assert_avoids("在过去，人们很穷。", "zh-direction-complement");
        assert_finds("他跑过去了。", "zh-direction-complement");
        assert_avoids("他只是走了。", "zh-shi-de-focus");
        assert_finds("我是昨天来的。", "zh-shi-de-focus");
        assert_finds("他是坐飞机去的北京。", "zh-shi-de-focus");
        assert_avoids("先生不准他革命，他再没有别的路。", "zh-xian-zai");
        assert_finds("我先洗手，再吃饭。", "zh-xian-zai");
        assert_avoids("一个人就应该努力。", "zh-yi-jiu");
        assert_finds("我一回家就睡觉。", "zh-yi-jiu");
        assert_finds("他一回家，就睡觉。", "zh-yi-jiu");
        assert_avoids("他以为不足为奇。", "zh-yiwei-zhe");
        assert_finds("我们以质量为中心。", "zh-yiwei-zhe");
        assert_finds("他以朋友的身份参加了会议。", "zh-yiwei-zhe");
        assert_avoids("他连忙说，大家也都笑了。", "zh-lian-dou");
        assert_finds("他连自己的名字都不会写。", "zh-lian-dou");
        // Backreference rule: (CJK)\1地CJK.
        assert_finds("他慢慢地走。", "zh-di-adverbial");
        assert_eq!("白白地看", anchor_for("难道白白地看他们死吗？", "zh-di-adverbial"));
        assert_finds("高高兴兴地跑。", "zh-di-adverbial");
        assert_avoids("他快乐地跑。", "zh-di-adverbial");
        assert_finds("你是学生，还是老师？", "zh-shi-haishi");
        assert_finds("我们坐地铁还是坐公交车？", "zh-shi-haishi");
        assert_avoids("可是他还是走了。", "zh-shi-haishi");
        assert_finds("除了周末，我每天都很忙。", "zh-chule-yiwai");
        assert_finds("除了汉语以外，他还会说法语。", "zh-chule-yiwai");
    }

    #[test]
    fn simplified_text_rules_for_traditional_forms() {
        // After OpenCC (Kotlin side) Traditional input arrives Simplified; these
        // strings mirror the Simplified forms used by the Kotlin traditional tests.
        assert_finds("因为下雨了，所以我没有去公园。", "zh-yinwei-suoyi");
        assert_avoids("他以为不足为奇。", "zh-yiwei-zhe");
        assert_avoids("他连忙说，大家也都笑了。", "zh-lian-dou");
        assert_avoids("他不过十岁。", "zh-danshi-contrast");
        assert_avoids("我得到一本书。", "zh-potential-complement");
        assert_avoids("即使我去，他也不去。", "zh-causative-rang");
        assert_avoids("他特别喜欢吃别人做的菜。", "zh-bie-prohibition");
    }

    #[test]
    fn text_containing_comma_does_not_cross_sentence_boundaries() {
        // NOT_SENT allows commas but stops at sentence terminators: with a
        // comma the priority-112 pair rule spans 所以; across a full stop only
        // the short priority-94 因为 clause matches.
        let paired = "因为下雨了，所以我没去。";
        let paired_hit = match_sentence(paired, 50)
            .into_iter()
            .find(|m| m.entry_id == "zh-yinwei-suoyi")
            .unwrap();
        assert_eq!(112, paired_hit.priority);
        assert!(anchor_of(paired, &paired_hit).contains("所以"));

        let split = "因为下雨了。所以我没去。";
        let split_hit = match_sentence(split, 50)
            .into_iter()
            .find(|m| m.entry_id == "zh-yinwei-suoyi")
            .unwrap();
        assert_eq!(94, split_hit.priority);
        assert!(!anchor_of(split, &split_hit).contains("所以"));
    }
}
