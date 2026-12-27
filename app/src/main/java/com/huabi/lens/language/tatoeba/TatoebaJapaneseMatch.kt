package com.huabi.lens.language.tatoeba

/**
 * Japanese target-word matching for Tatoeba examples.
 *
 * Tatoeba's search can return sentences that do not contain the looked-up
 * word (fuzzy matches, longer compounds, or a different inflection). This
 * object checks that the sentence really contains the target word, its
 * reading, or a conservative inflected form of it.
 *
 * Inflection matching is intentionally limited:
 *  - exact word / reading substring always counts;
 *  - a stem needs at least two characters, or one kanji, so one-kana words
 *    such as いる / ある / みる do not match unrelated text;
 *  - all-katakana loanwords are never inflected;
 *  - する and kana くる only match exactly, because their inflected forms
 *    (した, して, きます, きて) collide with other common words.
 */
internal object TatoebaJapaneseMatch {

    enum class Kind { EXACT, INFLECTED, READING, NONE }

    data class Result(val kind: Kind, val matchedTerms: List<String>)

    fun match(sentence: String, word: String?, reading: String?): Result {
        val w = word?.trim().orEmpty()
        val r = reading?.trim().orEmpty()
        if (w.isEmpty() && r.isEmpty()) return Result(Kind.NONE, emptyList())
        val foldedSentence = TatoebaText.fold(sentence)
        val terms = LinkedHashSet<String>()
        var exact = false
        var inflected = false
        var readingOnly = false

        if (w.isNotEmpty()) {
            val fw = TatoebaText.fold(w)
            if (fw.isNotEmpty() && containsWord(foldedSentence, fw, w)) {
                exact = true
                terms += w
            } else if (matchesInflection(foldedSentence, fw, w)) {
                inflected = true
                terms += w
            }
        }
        if (r.isNotEmpty()) {
            val fr = TatoebaText.fold(r)
            if (fr.isNotEmpty() && foldedSentence.contains(fr)) {
                if (w.isEmpty() || fr == TatoebaText.fold(w)) exact = true else readingOnly = true
                terms += r
            } else if (matchesInflection(foldedSentence, fr, r)) {
                if (w.isEmpty()) exact = true else inflected = true
                terms += r
            }
        }
        val kind = when {
            exact -> Kind.EXACT
            inflected -> Kind.INFLECTED
            readingOnly -> Kind.READING
            else -> Kind.NONE
        }
        return Result(kind, terms.toList())
    }

    /**
     * A one-kanji target (本, 手, 気, 愛, ...) must not be matched inside a
     * longer kanji compound: 日本 / 本当 / 手紙 / 元気 / 可愛い are different
     * words, while 本を読む / 手が冷たい / 気がする / 愛してる are the target.
     */
    private fun containsWord(sentence: String, foldedWord: String, originalWord: String): Boolean {
        if (originalWord.length == 1 && isKanjiChar(originalWord[0])) {
            return containsStandaloneKanji(sentence, originalWord[0])
        }
        return sentence.contains(foldedWord)
    }

    private fun containsStandaloneKanji(sentence: String, kanji: Char): Boolean {
        var from = 0
        while (true) {
            val idx = sentence.indexOf(kanji, from)
            if (idx < 0) return false
            val before = if (idx > 0) sentence[idx - 1] else null
            val after = if (idx + 1 < sentence.length) sentence[idx + 1] else null
            if ((before == null || !isKanjiChar(before)) && (after == null || !isKanjiChar(after))) {
                return true
            }
            from = idx + 1
        }
    }

    private fun isKanjiChar(ch: Char): Boolean =
        ch in '\u3400'..'\u9FFF' || ch in '\uF900'..'\uFAFF'

    private fun matchesInflection(
        sentenceFolded: String,
        foldedWord: String,
        originalWord: String,
    ): Boolean {
        if (foldedWord.length < 2) return false
        if (foldedWord == "する" || foldedWord == "為る") return false
        if (foldedWord == "くる") return false
        if (foldedWord == "来る") return containsAny(sentenceFolded, KURU_KANJI_FORMS)
        if (TatoebaText.isAllKatakana(originalWord)) return false

        if (foldedWord.endsWith("する") && foldedWord.length > 2) {
            val stem = foldedWord.dropLast(2)
            if (!canInflectStem(stem)) return false
            for (ending in SURU_NOUN_ENDINGS) {
                if (sentenceFolded.contains(stem + ending)) return true
                if (sentenceFolded.contains(stem + "を" + ending)) return true
                if (sentenceFolded.contains(stem + "が" + ending)) return true
            }
            return false
        }

        if (foldedWord.endsWith("る")) {
            val stem = foldedWord.dropLast(1)
            if (!canInflectStem(stem)) return false
            for (ending in ICHIDAN_ENDINGS) {
                if (sentenceFolded.contains(stem + ending)) return true
            }
            for (ending in GODAN_RU_ENDINGS) {
                if (sentenceFolded.contains(stem + ending)) return true
            }
            return false
        }

        if (foldedWord.endsWith("い")) {
            val stem = foldedWord.dropLast(1)
            if (!canInflectStem(stem)) return false
            for (ending in I_ADJECTIVE_ENDINGS) {
                if (sentenceFolded.contains(stem + ending)) return true
            }
            return false
        }

        val endings = GODAN_ENDINGS[foldedWord.last()] ?: return false
        val stem = foldedWord.dropLast(1)
        if (!canInflectStem(stem)) return false
        for (ending in endings) {
            if (sentenceFolded.contains(stem + ending)) return true
        }
        return false
    }

    private fun canInflectStem(stem: String): Boolean {
        if (stem.isEmpty()) return false
        if (stem.length >= 2) return true
        val ch = stem[0]
        return ch in '\u3400'..'\u9FFF' || ch in '\uF900'..'\uFAFF'
    }

    private fun containsAny(haystack: String, needles: List<String>): Boolean {
        for (needle in needles) if (haystack.contains(needle)) return true
        return false
    }

    private val KURU_KANJI_FORMS = listOf(
        "来る", "来た", "来て", "来ない", "来なかった", "来なくて", "来なければ",
        "来ます", "来ました", "来ません", "来れば", "来よう", "来い",
        "来られる", "来られ", "来させる", "来させ", "来ている", "来ています",
        "来ていた", "来ていなかった", "来ちゃう", "来ちゃった", "来なさい",
        "来てください", "来すぎる",
    )

    private val SURU_NOUN_ENDINGS = listOf(
        "する", "した", "して", "します", "しました", "しません", "しない",
        "しなかった", "しなくて", "しなければ", "すれば", "しよう", "しろ",
        "しなさい", "される", "された", "されて", "させる", "させた", "させて",
        "している", "しています", "していた", "していない", "してください",
        "しちゃう", "しちゃった", "しなくちゃ", "しなきゃ", "しやすい",
        "しにくい", "しすぎる", "できる", "できた", "できない", "できます",
        "できれば",
    )

    private val ICHIDAN_ENDINGS = listOf(
        "た", "て", "ない", "なかった", "なく", "なくて", "なければ", "ないで",
        "ず", "ずに", "ます", "ました", "ません", "ませんでした", "ましょう",
        "たい", "たかった", "たくない", "たくて", "ながら", "やすい", "にくい",
        "すぎる", "すぎた", "すぎて", "すぎない", "なさい", "れば", "よう", "ろ",
        "られる", "られない", "られた", "られて", "させる", "させない", "させた",
        "させて", "ている", "ています", "ていた", "ていなかった", "ていない",
        "ちゃう", "ちゃった", "ちゃいけない", "てください", "てから", "ても",
        "てみる", "てみた", "ておく", "ておいた", "てしまう", "てしまった",
        "てほしい",
    )

    private val GODAN_RU_ENDINGS = listOf(
        "らない", "らなかった", "らなくて", "らなければ", "らないで", "らず", "らずに",
        "ります", "りました", "りません", "りましょう", "りたい", "りたかった",
        "りたくない", "りながら", "りやすい", "りにくい", "りすぎる", "りなさい",
        "れば", "れる", "れない", "れた", "れて", "られる", "られない", "られた",
        "られて", "らせる", "らせない", "らせた", "らせて", "ろう", "れ",
        "って", "った", "っちゃう", "っちゃった", "っている", "っています",
        "っていた", "っていない", "っていなかった",
        "ってください", "ってから", "っても", "ってみる", "ってみた", "っておく",
        "っておいた", "ってしまう", "ってしまった", "ってほしい",
    )

    private val I_ADJECTIVE_ENDINGS = listOf(
        "く", "くない", "くなかった", "くなく", "くなくて", "くなければ", "くないで",
        "かった", "かったら", "かったり", "ければ", "くて", "さ", "すぎる",
        "すぎた", "すぎて", "すぎない", "すぎます", "くする", "くなる",
        "かったです", "くありません", "くないです", "くてはいけない",
    )

    private val GODAN_ENDINGS: Map<Char, List<String>> = mapOf(
        'う' to listOf(
            "わない", "わなかった", "わなくて", "わなければ", "わないで", "わず", "わずに",
            "います", "いました", "いません", "いましょう", "いたい", "いたかった",
            "いたくない", "いながら", "いやすい", "いにくい", "いすぎる", "いなさい",
            "って", "った", "っちゃう", "っちゃった", "っている", "っています",
            "っていた", "っていない", "っていなかった",
            "ってください", "ってから", "っても", "ってみる", "ってみた", "っておく",
            "っておいた", "ってしまう", "ってしまった", "ってほしい",
            "えば", "える", "えない", "えた", "えて", "えれば", "えられる",
            "えられない", "えられた", "えられて", "えさせる", "えさせない",
            "えさせた", "えさせて", "おう",
        ),
        'く' to listOf(
            "かない", "かなかった", "かなくて", "かなければ", "かないで", "かず", "かずに",
            "きます", "きました", "きません", "きましょう", "きたい", "きたかった",
            "きたくない", "きながら", "きやすい", "きにくい", "きすぎる", "きなさい",
            "いて", "いた", "いちゃう", "いちゃった", "いている", "いています",
            "いていた", "いていない", "いていなかった", "いてください", "いてから",
            "いても", "いてみる", "いてみた", "いておく", "いておいた", "いてしまう",
            "いてしまった", "いてほしい",
            "って", "った", "っちゃう", "っちゃった", "っている", "っています",
            "っていた", "っていない", "っていなかった", "ってください", "ってから",
            "っても", "ってみる", "ってみた", "っておく", "っておいた", "ってしまう",
            "ってしまった", "ってほしい",
            "けば", "ける", "けない", "けた", "けて", "けられる", "けられない",
            "けられた", "けられて", "けさせる", "けさせない", "けさせた", "けさせて",
            "こう",
        ),
        'ぐ' to listOf(
            "がない", "がなかった", "がなくて", "がなければ", "がないで", "がず", "がずに",
            "ぎます", "ぎました", "ぎません", "ぎましょう", "ぎたい", "ぎたかった",
            "ぎたくない", "ぎながら", "ぎやすい", "ぎにくい", "ぎすぎる", "ぎなさい",
            "いで", "いだ", "いじゃう", "いじゃった", "いでいる", "いでいます",
            "いでいた", "いでいない", "いでいなかった", "いでください", "いでから",
            "いでも", "いでみる", "いでみた", "いでおく", "いでおいた", "いでしまう",
            "いでしまった", "いでほしい",
            "げば", "げる", "げない", "げた", "げて", "げられる", "げられない",
            "げられた", "げられて", "げさせる", "げさせない", "げさせた", "げさせて",
            "ごう",
        ),
        'す' to listOf(
            "さない", "さなかった", "さなくて", "さなければ", "さないで", "さず", "さずに",
            "します", "しました", "しません", "しましょう", "したい", "したかった",
            "したくない", "しながら", "しやすい", "しにくい", "しすぎる", "しなさい",
            "して", "した", "しちゃう", "しちゃった", "している", "しています",
            "していた", "していない", "していなかった", "してください", "してから",
            "しても", "してみる", "してみた", "しておく", "しておいた", "してしまう",
            "してしまった", "してほしい",
            "せば", "せる", "せない", "せた", "せて", "せられる", "せられない",
            "せられた", "せられて", "せさせる", "せさせない", "せさせた", "せさせて",
            "そう",
        ),
        'つ' to listOf(
            "たない", "たなかった", "たなくて", "たなければ", "たないで", "たず", "たずに",
            "ちます", "ちました", "ちません", "ちましょう", "ちたい", "ちたかった",
            "ちたくない", "ちながら", "ちやすい", "ちにくい", "ちすぎる", "ちなさい",
            "って", "った", "っちゃう", "っちゃった", "っている", "っています",
            "っていた", "っていない", "っていなかった", "ってください", "ってから",
            "っても", "ってみる", "ってみた", "っておく", "っておいた", "ってしまう",
            "ってしまった", "ってほしい",
            "てば", "てる", "てない", "てた", "てて", "てられる", "てられない",
            "てられた", "てられて", "てさせる", "てさせない", "てさせた", "てさせて",
            "とう",
        ),
        'ぬ' to listOf(
            "なない", "ななかった", "ななくて", "ななければ", "なないで", "なず", "なずに",
            "にます", "にました", "にません", "にましょう", "にたい", "にたかった",
            "にたくない", "にながら", "にやすい", "ににくい", "にすぎる", "になさい",
            "んで", "んだ", "んじゃう", "んじゃった", "んでいる", "んでいます",
            "んでいた", "んでいない", "んでいなかった", "んでください", "んでから",
            "んでも", "んでみる", "んでみた", "んでおく", "んでおいた", "んでしまう",
            "んでしまった", "んでほしい",
            "ねば", "ねる", "ねない", "ねた", "ねて", "ねられる", "ねられない",
            "ねられた", "ねられて", "ねさせる", "ねさせない", "ねさせた", "ねさせて",
            "のう",
        ),
        'ぶ' to listOf(
            "ばない", "ばなかった", "ばなくて", "ばなければ", "ばないで", "ばず", "ばずに",
            "びます", "びました", "びません", "びましょう", "びたい", "びたかった",
            "びたくない", "びながら", "びやすい", "びにくい", "びすぎる", "びなさい",
            "んで", "んだ", "んじゃう", "んじゃった", "んでいる", "んでいます",
            "んでいた", "んでいない", "んでいなかった", "んでください", "んでから",
            "んでも", "んでみる", "んでみた", "んでおく", "んでおいた", "んでしまう",
            "んでしまった", "んでほしい",
            "べば", "べる", "べない", "べた", "べて", "べられる", "べられない",
            "べられた", "べられて", "べさせる", "べさせない", "べさせた", "べさせて",
            "ぼう",
        ),
        'む' to listOf(
            "まない", "まなかった", "まなくて", "まなければ", "まないで", "まず", "まずに",
            "みます", "みました", "みません", "みましょう", "みたい", "みたかった",
            "みたくない", "みながら", "みやすい", "みにくい", "みすぎる", "みなさい",
            "んで", "んだ", "んじゃう", "んじゃった", "んでいる", "んでいます",
            "んでいた", "んでいない", "んでいなかった", "んでください", "んでから",
            "んでも", "んでみる", "んでみた", "んでおく", "んでおいた", "んでしまう",
            "んでしまった", "んでほしい",
            "めば", "める", "めない", "めた", "めて", "められる", "められない",
            "められた", "められて", "めさせる", "めさせない", "めさせた", "めさせて",
            "もう",
        ),
    )
}
