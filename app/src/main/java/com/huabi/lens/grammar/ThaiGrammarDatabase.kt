package com.huabi.lens.grammar

import com.huabi.lens.nativebridge.ThaiGrammarNative
import java.util.Locale

/**
 * Original Thai grammar reference and offline sentence analyzer.
 *
 * Levels follow CEFR-style bands (A1 to B2) and cover the high-value patterns
 * a learner meets from first lessons through upper-intermediate reading and
 * news. Explanations are written in English; every example carries Thai in the
 * shared `ja` slot, romanization in the shared `pinyin` slot, an English
 * translation, and an empty `furigana` slot.
 *
 * Sentence matching runs in the Rust `huabi_core` native library (no model, no
 * Context, no network): the text is tokenized with a built-in function-word
 * lexicon and Thai Character Cluster fallback, and whole-token rules are
 * matched there (`rust/huabi-core/src/thai_grammar.rs`). This object keeps the
 * grammar catalog, guide search and the thin mapping from native entry
 * ids/spans to [GrammarPoint]/[ThaiGrammarMatch]. There is no Kotlin matching
 * fallback; if the native library cannot be loaded, matching throws
 * [IllegalStateException].
 *
 * Design notes from Thai NLP research: neural options such as OpenThai 2.0 NLP
 * Core Lite (31 MB int8 ONNX, Apache-2.0 code / CC-BY-SA 4.0 weights), UD
 * Thai-TUD / spaCy-Thai, attaparse (PhayaThaiBERT + Stanza) and PyThaiNLP
 * POS/ORCHID taggers give tokenization, UPOS and dependency trees, but none
 * ships as a small offline Android dependency here. The rule set below follows
 * the same UD-oriented view of Thai (function words as PART/ADP/SCONJ/AUX,
 * verbs as VERB, nouns as NOUN) while staying explainable to learners.
 */
object ThaiGrammarDatabase {

    const val LANGUAGE = "th"

    val LEVELS: List<String> = listOf("A1", "A2", "B1", "B2")

    private class Example(val th: String, val roman: String, val en: String)

    private class Entry(
        val id: String,
        val pattern: String,
        val romaji: String,
        val level: String,
        val meaning: String,
        val formation: String,
        val notes: String,
        val tags: List<String>,
        val examples: List<Example>,
    )

    private fun ex(th: String, roman: String, en: String) = Example(th, roman, en)

    private fun pt(
        id: String,
        pattern: String,
        romaji: String,
        level: String,
        meaning: String,
        formation: String,
        notes: String,
        tags: List<String>,
        examples: List<Example>,
    ) = Entry(id, pattern, romaji, level, meaning, formation, notes, tags, examples)

    // ── Curated grammar points ──────────────────────────────────────────

    private val ENTRIES: List<Entry> = listOf(
        // ================================================================== A1
        pt(
            id = "th-word-order-svo",
            pattern = "ประธาน + กริยา + กรรม",
            romaji = "prathaan + kriya + kam",
            level = "A1",
            meaning = "basic word order: subject + verb + object (SVO)",
            formation = "Subject + Verb + Object; modifiers follow the noun, so the core order is Subject + Verb + Object",
            notes = "Thai is an isolating language: verbs never change for person, number or tense, and there is no article. The subject often comes first, then the verb, then the object (ฉันกินข้าว). Adverbs and time phrases are flexible and often come at the end or the start of the sentence. Pronouns are frequently dropped once the situation makes them clear.",
            tags = listOf("word-order", "sentence-structure", "basic"),
            examples = listOf(
                ex("ฉันกินข้าวที่ร้าน", "chan kin khao thii ran", "I eat at the restaurant."),
                ex("เขาเป็นครู", "khao pen khru", "He is a teacher."),
            ),
        ),
        pt(
            id = "th-copula-pen",
            pattern = "เป็น",
            romaji = "pen",
            level = "A1",
            meaning = "to be (identity, role, class or nationality)",
            formation = "Subject + เป็น + noun or noun phrase",
            notes = "เป็น links a person or thing to what it is: a job (เป็นครู), a nationality (เป็นคนไทย), a category (เป็นสัตว์เลี้ยงลูกด้วยนม) or an abstract role (เป็นปัญหา). For location use อยู่, and for a definition or equation (A is B, namely) use คือ. In fast speech it is simply pronounced pen with a light final n; the written form never changes.",
            tags = listOf("verb", "copula", "basic"),
            examples = listOf(
                ex("ผมเป็นนักเรียน", "phom pen nakrian", "I am a student."),
                ex("เขาเป็นครู", "khao pen khru", "He is a teacher."),
            ),
        ),
        pt(
            id = "th-copula-khue",
            pattern = "คือ",
            romaji = "khue",
            level = "A1",
            meaning = "to be (definition, equation): is, namely, that is",
            formation = "Noun phrase + คือ + noun phrase",
            notes = "คือ equates two things or gives a definition, like 'is / namely': นี่คือหนังสือ (This is a book). It is more formal and written than เป็น and is the natural choice for 'A is B' definitions, headlines and explanations. In conversation เป็น is often used instead when describing someone's job or class.",
            tags = listOf("verb", "copula", "definition"),
            examples = listOf(
                ex("นี่คือหนังสือของฉัน", "nii khue nangsue khong chan", "This is my book."),
                ex("กรุงเทพคือเมืองหลวงของไทย", "krungthep khue mueang luang khong thai", "Bangkok is the capital of Thailand."),
            ),
        ),
        pt(
            id = "th-location-yuu",
            pattern = "อยู่ (ที่)",
            romaji = "yuu (thii)",
            level = "A1",
            meaning = "to be at, to stay, to live; to be in a state",
            formation = "Subject + อยู่ + (ที่) + place or state",
            notes = "อยู่ is the 'where' verb: it covers be at, live, stay and remain. Put the place before or after อยู่: ฉันอยู่ที่บ้าน (I am at home), แมวอยู่ใต้โต๊ะ (The cat is under the table). With another verb it marks a continuing state: นอนอยู่ (is sleeping), ยืนอยู่ (is standing). For 'there is' use มี, not อยู่.",
            tags = listOf("verb", "location", "existence"),
            examples = listOf(
                ex("ฉันอยู่ที่บ้าน", "chan yuu thii ban", "I am at home."),
                ex("แมวอยู่ใต้โต๊ะ", "maew yuu tai to", "The cat is under the table."),
            ),
        ),
        pt(
            id = "th-possession-mii",
            pattern = "มี",
            romaji = "mii",
            level = "A1",
            meaning = "to have; there is / there are",
            formation = "Subject + มี + thing possessed; place + มี + thing that exists",
            notes = "มี covers both possession (ฉันมีรถหนึ่งคัน) and existence (ในห้องมีคนสามคน). Its negative is ไม่มี, which means 'do not have' or 'there is no ...'. Thai does not change มี for plural subjects or tense; add แล้ว, จะ or เคย elsewhere in the sentence for time.",
            tags = listOf("verb", "possession", "existence"),
            examples = listOf(
                ex("ฉันมีรถหนึ่งคัน", "chan mii rot nueng khan", "I have one car."),
                ex("ในห้องมีคนสามคน", "nai hong mii khon sam khon", "There are three people in the room."),
            ),
        ),
        pt(
            id = "th-negation-mai",
            pattern = "ไม่ + กริยา / คำคุณศัพท์",
            romaji = "mai + kriya / kham khunsap",
            level = "A1",
            meaning = "not (general negation before a verb or adjective)",
            formation = "Subject + ไม่ + Verb / Adjective",
            notes = "ไม่ is placed directly before the word it negates: ไม่กิน (do not eat), ไม่สวย (not beautiful), ไม่ไป (do not go). It covers both present refusal and past non-action; Thai has no 'did not' ending. For 'cannot' use ไม่ได้, for 'have no' use ไม่มี, and for 'is not (a noun)' use ไม่ใช่.",
            tags = listOf("negation", "basic"),
            examples = listOf(
                ex("ฉันไม่ชอบกาแฟ", "chan mai chop kafae", "I do not like coffee."),
                ex("วันนี้เขาไม่มา", "wannii khao mai ma", "He is not coming today."),
            ),
        ),
        pt(
            id = "th-negation-mai-dai",
            pattern = "ไม่ได้",
            romaji = "mai dai",
            level = "A1",
            meaning = "cannot, be unable to; did not get the chance to",
            formation = "Subject + (Verb + Object) + ไม่ได้; or Subject + ไม่ได้ + Verb",
            notes = "ไม่ได้ expresses inability or unavailability rather than simple refusal: ฉันไปไม่ได้ (I cannot go), พูดภาษาไทยไม่ได้ (cannot speak Thai). The word order depends on what is in focus: ไม่ได้ + verb often reports that something did not happen or was not allowed, while verb + ไม่ได้ stresses inability. Compare ไม่ which simply says 'not'.",
            tags = listOf("negation", "ability", "modal"),
            examples = listOf(
                ex("ฉันไปไม่ได้", "chan pai mai dai", "I cannot go."),
                ex("วันนี้ฉันไม่ได้ไปทำงาน", "wannii chan mai dai pai tham ngan", "I did not get to go to work today."),
            ),
        ),
        pt(
            id = "th-polite-khrap",
            pattern = "ครับ",
            romaji = "khrap",
            level = "A1",
            meaning = "polite particle spoken by a male speaker",
            formation = "Add ครับ at the end of a statement or question",
            notes = "A male speaker adds ครับ to sound polite: สวัสดีครับ (hello), ขอบคุณครับ (thank you), ไปไหนครับ (where are you going?). It normally closes the sentence and follows any question particle: ไปไหนครับ (Where are you going?). Women use ค่ะ / คะ instead; using the wrong one sounds odd, not just informal.",
            tags = listOf("particle", "politeness", "register"),
            examples = listOf(
                ex("ขอบคุณครับ", "khopkhun khrap", "Thank you. (male speaker)"),
                ex("รอสักครู่ครับ", "ro sak khru khrap", "Please wait a moment. (male speaker)"),
            ),
        ),
        pt(
            id = "th-polite-kha",
            pattern = "ค่ะ / คะ",
            romaji = "kha / kha",
            level = "A1",
            meaning = "polite particle spoken by a female speaker: ค่ะ for statements, คะ for questions",
            formation = "Statement + ค่ะ; Question + คะ (นะคะ softens a request)",
            notes = "A female speaker closes statements with ค่ะ (falling tone, polite confirmation) and questions with คะ (rising tone): สวัสดีค่ะ, คุณชื่ออะไรคะ. In writing both are common even where tone marks are omitted. Men use ครับ in all these positions; using the wrong particle sounds odd rather than rude.",
            tags = listOf("particle", "politeness", "register"),
            examples = listOf(
                ex("สวัสดีค่ะ", "sawatdii kha", "Hello. (female speaker)"),
                ex("คุณชื่ออะไรคะ", "khun chue arai kha", "What is your name? (female speaker)"),
            ),
        ),
        pt(
            id = "th-polite-na",
            pattern = "นะ",
            romaji = "na",
            level = "A1",
            meaning = "softening particle: a gentle reminder, friendly suggestion or request",
            formation = "Phrase + นะ (or นะคะ / นะครับ for extra politeness)",
            notes = "นะ makes a request or statement sound warm rather than blunt: รอหน่อยนะ (wait a moment, okay?), ไปก่อนนะ (I'll be going now). It often follows หน่อย or a command. In a question it asks for agreement. It is informal-friendly: use it with friends, family and service staff, and add คะ/ครับ in more formal settings.",
            tags = listOf("particle", "politeness", "softener"),
            examples = listOf(
                ex("อันนี้อร่อยนะ", "annii aroi na", "This one is delicious, you know."),
                ex("ไปก่อนนะ", "pai kon na", "I'll be going now, okay?"),
            ),
        ),
        pt(
            id = "th-question-mai",
            pattern = "ไหม / มั้ย",
            romaji = "mai / mai",
            level = "A1",
            meaning = "yes-no question particle: ...? (is it so?)",
            formation = "Statement + ไหม / มั้ย (mั้ย is the casual spoken spelling)",
            notes = "Put ไหม at the end of a statement to turn it into a yes-no question: คุณสบายดีไหม (How are you? literally: are you well?). The answer repeats the verb: สบายดี (I'm well) or ไม่สบาย (not well). มั้ย is the same word in casual chat. With ครับ/ค่ะ it becomes ไหมครับ / ไหมคะ.",
            tags = listOf("question", "particle"),
            examples = listOf(
                ex("คุณสบายดีไหม", "khun sabai di mai", "How are you? / Are you well?"),
                ex("อาหารอร่อยไหมครับ", "ahan aroi mai khrap", "Is the food delicious? (male speaker)"),
            ),
        ),
        pt(
            id = "th-question-rue-plao",
            pattern = "หรือเปล่า / รึเปล่า",
            romaji = "rue plao / rue plao",
            level = "A1",
            meaning = "is it or not? (yes-no question asking for confirmation)",
            formation = "Statement + หรือเปล่า (casual: รึเปล่า)",
            notes = "หรือเปล่า literally means 'or not' and asks the listener to confirm: คุณจะไปหรือเปล่า (Are you going or not?). It is neutral and very common in speech. Compare ไหม, which is a plain yes-no question, and หรือ, which offers a choice or marks a formal question.",
            tags = listOf("question", "particle", "confirmation"),
            examples = listOf(
                ex("คุณจะไปหรือเปล่า", "khun cha pai rue plao", "Are you going or not?"),
                ex("นี่ของคุณรึเปล่า", "nii khong khun rue plao", "Is this yours?"),
            ),
        ),
        pt(
            id = "th-question-or",
            pattern = "หรือ",
            romaji = "rue",
            level = "A1",
            meaning = "or; question marker (formal or written)",
            formation = "A หรือ B (choice); Statement + หรือ (formal yes-no question)",
            notes = "หรือ joins two alternatives: กาแฟหรือชา (coffee or tea). It can also turn a statement into a question in more formal or written Thai: คุณจะมาหรือ (Will you come?). In speech หรือเปล่า is more natural for yes-no questions, and หรือยัง asks 'yet?'. Do not confuse หรือ (or) with หรือเปล่า (or not).",
            tags = listOf("question", "conjunction", "choice"),
            examples = listOf(
                ex("คุณอยากกินข้าวหรือกินก๋วยเตี๋ยว", "khun yak kin khao rue kin kuaitiao", "Do you want to eat rice or noodles?"),
                ex("คุณกินข้าวหรือยัง", "khun kin khao rue yang", "Have you eaten yet?"),
            ),
        ),
        pt(
            id = "th-question-khrai",
            pattern = "ใคร",
            romaji = "khrai",
            level = "A1",
            meaning = "who / whom / whose",
            formation = "Question word stays where the answer would go; + ครับ/คะ to be polite",
            notes = "ใคร asks about people. Unlike English, it does not move to the front: นี่ใคร (Who is this?), คุณรอใคร (Who are you waiting for?). For 'whose' Thai says ของใคร: นี่กระเป๋าของใคร (Whose bag is this?). With a group, add กัน: ใครกัน.",
            tags = listOf("question", "question-word"),
            examples = listOf(
                ex("นี่ใคร", "nii khrai", "Who is this?"),
                ex("คุณรอใครอยู่", "khun ro khrai yuu", "Who are you waiting for?"),
            ),
        ),
        pt(
            id = "th-question-arai",
            pattern = "อะไร",
            romaji = "arai",
            level = "A1",
            meaning = "what / anything",
            formation = "Question word stays in the answer's position",
            notes = "อะไร asks about things: นี่อะไร (What is this?), คุณอยากกินอะไร (What do you want to eat?). With ไม่ it means 'anything' in a negative sentence: ไม่กินอะไร (not eating anything). In casual speech it is often pronounced อะไร (a-rai) and shortened to ไง in set phrases.",
            tags = listOf("question", "question-word"),
            examples = listOf(
                ex("นี่อะไรครับ", "nii arai khrap", "What is this? (male speaker)"),
                ex("คุณชื่ออะไร", "khun chue arai", "What is your name?"),
            ),
        ),
        pt(
            id = "th-question-nai",
            pattern = "ไหน",
            romaji = "nai",
            level = "A1",
            meaning = "which / where",
            formation = "Noun + ไหน (which ...?); place + ไหน (where?)",
            notes = "ไหน follows the noun it asks about: หนังสือเล่มไหน (which book?), ร้านไหน (which shop?). For 'where' Thai normally says ที่ไหน (where?) or อยู่ไหน: คุณอยู่ไหน (Where are you?). ไหน is different from ไหม (question particle) and นัย (meaning), so watch the spelling.",
            tags = listOf("question", "question-word"),
            examples = listOf(
                ex("คุณอยู่ไหน", "khun yuu nai", "Where are you?"),
                ex("คุณชอบหนังสือเล่มไหน", "khun chop nangsue lem nai", "Which book do you like?"),
            ),
        ),
        pt(
            id = "th-question-muearai",
            pattern = "เมื่อไร / เมื่อไหร่",
            romaji = "muea-rai / muea-rai",
            level = "A1",
            meaning = "when",
            formation = "Question word at the end or at the point of time in the sentence",
            notes = "เมื่อไร asks about time and usually comes at the end of the sentence: คุณจะกลับเมื่อไร (When will you come back?). เมื่อไหร่ is the common spoken spelling. For 'when' as a conjunction ('when I arrived') Thai uses เมื่อ or ตอนที่, not เมื่อไร.",
            tags = listOf("question", "question-word", "time"),
            examples = listOf(
                ex("คุณจะกลับเมื่อไร", "khun cha klap muea-rai", "When will you come back?"),
                ex("งานเริ่มเมื่อไหร่", "ngan roem muea-rai", "When does the event start?"),
            ),
        ),
        pt(
            id = "th-question-thammai",
            pattern = "ทำไม",
            romaji = "thammai",
            level = "A1",
            meaning = "why",
            formation = "ทำไม + clause; or clause + ทำไม",
            notes = "ทำไม asks for a reason and commonly comes at the start of the question: ทำไมคุณไม่มา (Why didn't you come?). It can also close the sentence for emphasis: คุณไม่มาทำไม. The answer often uses เพราะ (because). Treat ทำไม as one fixed question word rather than breaking it into ทำ and ไม.",
            tags = listOf("question", "question-word", "reason"),
            examples = listOf(
                ex("ทำไมคุณไม่มา", "thammai khun mai ma", "Why didn't you come?"),
                ex("คุณถามทำไม", "khun tham thammai", "Why do you ask?"),
            ),
        ),
        pt(
            id = "th-question-yangrai",
            pattern = "อย่างไร / ยังไง",
            romaji = "yangrai / yangngai",
            level = "A1",
            meaning = "how; in what way",
            formation = "Verb + อย่างไร; อย่างไรก็ได้ (anything is fine)",
            notes = "อย่างไร asks about manner: คุณทำอาหารอย่างไร (How do you cook?). In conversation ยังไง is far more common. For 'how much' use เท่าไร, and for 'how many' use กี่ + classifier. The phrase อย่างไรก็ได้ means 'whatever / anything is fine'.",
            tags = listOf("question", "question-word", "manner"),
            examples = listOf(
                ex("คุณทำอาหารอย่างไร", "khun tham ahan yangrai", "How do you cook?"),
                ex("ไปยังไง", "pai yangngai", "How do you get there?"),
            ),
        ),
        pt(
            id = "th-question-thaorai",
            pattern = "เท่าไร / กี่",
            romaji = "thaorai / kii",
            level = "A1",
            meaning = "how much (price, amount) / how many (+ classifier)",
            formation = "เท่าไร at the end (price, amount); กี่ + classifier + noun",
            notes = "เท่าไร asks the price or amount and comes at the end: ราคาเท่าไร (How much is it?). กี่ must be followed by a classifier: กี่คน (how many people), กี่เล่ม (how many books), กี่ปี (how many years). เท่าไหร่ is the casual written form of เท่าไร.",
            tags = listOf("question", "question-word", "quantity"),
            examples = listOf(
                ex("หนังสือเล่มนี้ราคาเท่าไร", "nangsue lem nii rakha thaorai", "How much is this book?"),
                ex("คุณมีพี่น้องกี่คน", "khun mii phii nong kii khon", "How many siblings do you have?"),
            ),
        ),
        pt(
            id = "th-classifier",
            pattern = "จำนวน + ลักษณนาม",
            romaji = "chamnuan + laksananam",
            level = "A1",
            meaning = "classifiers: counting nouns with a number + classifier",
            formation = "Noun + Number + Classifier (หนังสือสองเล่ม); Classifier can repeat the noun (คนสองคน)",
            notes = "Thai never says a number directly before a noun: a classifier (ลักษณนาม) comes between them. คน for people, ตัว for animals and tables/chairs, เล่ม for books and knives, คัน for vehicles and umbrellas, หลัง for houses, ใบ for flat/leaf-like things, ผล for fruit, เครื่อง for machines, แก้ว for glasses of drink. For 'one' the number หนึ่ง often follows the noun: หนังสือเล่มหนึ่ง (one book).",
            tags = listOf("classifier", "noun-phrase", "counting"),
            examples = listOf(
                ex("ฉันซื้อหนังสือสองเล่ม", "chan sue nangsue song lem", "I bought two books."),
                ex("แมวสามตัวนอนอยู่บนโซฟา", "maew sam tua non yuu bon sofa", "Three cats are sleeping on the sofa."),
            ),
        ),
        pt(
            id = "th-language-phasa",
            pattern = "ภาษา + ชื่อภาษา",
            romaji = "phaasaa + chue phaasaa",
            level = "A1",
            meaning = "languages: ภาษา + language name; พูดภาษา...ได้ (can speak ...)",
            formation = "ภาษา + ไทย / อังกฤษ / จีน / ญี่ปุ่น / เกาหลี; พูดภาษา...ได้",
            notes = "ภาษา means 'language' and comes before the language name, unlike English: ภาษาไทย (Thai), ภาษาอังกฤษ (English), ภาษาจีน (Chinese), ภาษาญี่ปุ่น (Japanese). To say which language someone speaks, use พูดภาษา...ได้ or พูดภาษา...เป็น: เขาพูดภาษาไทยได้ (He can speak Thai). To say 'in Thai' use เป็นภาษาไทย: พูดเป็นภาษาไทย.",
            tags = listOf("noun", "language", "usage"),
            examples = listOf(
                ex("เขาพูดภาษาไทยได้", "khao phut phasa thai dai", "He can speak Thai."),
                ex("ฉันเรียนภาษาอังกฤษ", "chan rian phasa angkrit", "I am learning English."),
            ),
        ),

        // ================================================================== A2
        pt(
            id = "th-negation-mai-chai",
            pattern = "ไม่ใช่",
            romaji = "mai chai",
            level = "A2",
            meaning = "is not (negating a noun or correcting a claim)",
            formation = "Subject + ไม่ใช่ + noun / pronoun / clause",
            notes = "ไม่ใช่ is the negative of เป็น/คือ when the complement is a noun: นี่ไม่ใช่กระเป๋าของฉัน (This is not my bag). It also corrects what someone said: ไม่ใช่ครับ (No, that's not right). Do not use ไม่ alone before a noun in this way.",
            tags = listOf("negation", "copula"),
            examples = listOf(
                ex("นี่ไม่ใช่กระเป๋าของฉัน", "nii mai chai krapao khong chan", "This is not my bag."),
                ex("เขาไม่ใช่ครู", "khao mai chai khru", "He is not a teacher."),
            ),
        ),
        pt(
            id = "th-negation-mai-mii",
            pattern = "ไม่มี",
            romaji = "mai mii",
            level = "A2",
            meaning = "there is no / do not have",
            formation = "Subject / place + ไม่มี + noun",
            notes = "ไม่มี is the negative of มี: ฉันไม่มีเงิน (I have no money), ในห้องไม่มีคน (There is nobody in the room). It covers both possession and existence, and the object needs no article or particle.",
            tags = listOf("negation", "possession", "existence"),
            examples = listOf(
                ex("ห้องน้ำไม่มีกระดาษ", "hongnam mai mii kradat", "There is no paper in the bathroom."),
                ex("ฉันไม่มีเวลาวันนี้", "chan mai mii wela wannii", "I do not have time today."),
            ),
        ),
        pt(
            id = "th-negation-yang-mai",
            pattern = "ยังไม่",
            romaji = "yang mai",
            level = "A2",
            meaning = "not yet",
            formation = "Subject + ยังไม่ + Verb / Adjective",
            notes = "ยังไม่ says that something has not happened yet, with the expectation that it may still happen: ฉันยังไม่กินข้าว (I haven't eaten yet). Contrast ยัง + positive verb, which means 'still ...': เขายังอยู่ที่นี่ (He is still here). For 'never' use ไม่เคย.",
            tags = listOf("negation", "aspect", "time"),
            examples = listOf(
                ex("ฉันยังไม่กินข้าว", "chan yang mai kin khao", "I have not eaten yet."),
                ex("เขายังไม่กลับบ้าน", "khao yang mai klap ban", "He has not gone home yet."),
            ),
        ),
        pt(
            id = "th-never-mai-khoei",
            pattern = "ไม่เคย",
            romaji = "mai khoei",
            level = "A2",
            meaning = "never (have never done something)",
            formation = "Subject + ไม่เคย + Verb",
            notes = "ไม่เคย denies any past experience: ฉันไม่เคยไปญี่ปุ่น (I have never been to Japan). It is the negative of เคย. For 'not yet' use ยังไม่ + verb, which leaves the door open for the future.",
            tags = listOf("negation", "aspect", "experience"),
            examples = listOf(
                ex("ฉันไม่เคยไปญี่ปุ่น", "chan mai khoei pai yipun", "I have never been to Japan."),
                ex("เขาไม่เคยกินอาหารไทย", "khao mai khoei kin ahan thai", "He has never eaten Thai food."),
            ),
        ),
        pt(
            id = "th-future-cha",
            pattern = "จะ",
            romaji = "cha",
            level = "A2",
            meaning = "will, going to; would (future and hypothetical)",
            formation = "Subject + จะ + Verb (+ time phrase)",
            notes = "จะ marks future plans, predictions and promises: พรุ่งนี้ฉันจะไปเชียงใหม่ (Tomorrow I will go to Chiang Mai). To negate it, put ไม่ after จะ: จะไม่ไป (will not go). จะ also appears in hypothetical results with ถ้า (if). Thai often omits จะ when a time word already makes the future clear.",
            tags = listOf("tense", "future", "auxiliary"),
            examples = listOf(
                ex("พรุ่งนี้ฉันจะไปเชียงใหม่", "phrungnii chan cha pai chiangmai", "Tomorrow I will go to Chiang Mai."),
                ex("เขาจะไม่มาวันนี้", "khao cha mai ma wannii", "He will not come today."),
            ),
        ),
        pt(
            id = "th-progressive-kamlang",
            pattern = "กำลัง + กริยา",
            romaji = "kamlang + kriya",
            level = "A2",
            meaning = "is (in the middle of) doing; progressive",
            formation = "Subject + กำลัง + Verb (+ อยู่)",
            notes = "กำลัง marks an action in progress right now: ตอนนี้เขากำลังอ่านหนังสือ (He is reading a book now). It often pairs with อยู่ after the verb for extra vividness: กำลังกินอยู่. With จะ it means 'about to': กำลังจะไป (about to leave). Stative verbs like รู้ or ชอบ normally do not take กำลัง.",
            tags = listOf("aspect", "progressive", "auxiliary"),
            examples = listOf(
                ex("ตอนนี้เขากำลังอ่านหนังสือ", "tonnii khao kamlang an nangsue", "He is reading a book now."),
                ex("ฉันกำลังจะออกจากบ้าน", "chan kamlang cha ok chak ban", "I am about to leave the house."),
            ),
        ),
        pt(
            id = "th-completed-laew",
            pattern = "แล้ว",
            romaji = "laew",
            level = "A2",
            meaning = "already; completed action; then",
            formation = "Verb + แล้ว; Subject + Verb + Object + แล้ว",
            notes = "แล้ว after a verb says the action is complete or the state has changed: ฉันกินข้าวแล้ว (I have already eaten). In a sequence it means 'and then': กินข้าวแล้วไปเรียน (eat and then go to class). It can also close a sentence for emphasis. Do not use แล้ว for a fixed past time as English uses the past tense; Thai needs no tense ending there.",
            tags = listOf("aspect", "perfect", "time"),
            examples = listOf(
                ex("ฉันกินข้าวแล้ว", "chan kin khao laew", "I have already eaten."),
                ex("เขากลับบ้านแล้ว", "khao klap ban laew", "He has gone home already."),
            ),
        ),
        pt(
            id = "th-experience-khoei",
            pattern = "เคย + กริยา",
            romaji = "khoei + kriya",
            level = "A2",
            meaning = "used to; have done before (experience)",
            formation = "Subject + เคย + Verb (+ มาแล้ว)",
            notes = "เคย before a verb says the action happened at least once in the past: ฉันเคยไปปูเก็ต (I have been to Phuket). With a state it means 'used to': เขาเคยเป็นครู (He used to be a teacher). Its negative is ไม่เคย (never).",
            tags = listOf("aspect", "experience", "past"),
            examples = listOf(
                ex("ฉันเคยไปภูเก็ต", "chan khoei pai phuket", "I have been to Phuket."),
                ex("เขาเคยเป็นครู", "khao khoei pen khru", "He used to be a teacher."),
            ),
        ),
        pt(
            id = "th-just-poeng",
            pattern = "เพิ่ง + กริยา",
            romaji = "phoeng + kriya",
            level = "A2",
            meaning = "just (did something a moment ago)",
            formation = "Subject + เพิ่ง + Verb (+ Object)",
            notes = "เพิ่ง marks an action that happened only a short time ago: เขาเพิ่งกลับบ้าน (He has just got home). It often combines with แล้ว: เพิ่งกินข้าวแล้ว. Like เคย, it goes before the verb and does not change form.",
            tags = listOf("aspect", "recent-past", "time"),
            examples = listOf(
                ex("เขาเพิ่งกลับบ้าน", "khao phoeng klap ban", "He has just got home."),
                ex("ฉันเพิ่งกินข้าวเสร็จ", "chan phoeng kin khao set", "I have just finished eating."),
            ),
        ),
        pt(
            id = "th-request-dai-mai",
            pattern = "…ได้ไหม / …ได้มั้ย",
            romaji = "... dai mai / ... dai mai",
            level = "A2",
            meaning = "can I ...? / can you ...? (polite request or asking permission)",
            formation = "Verb (+ Object) + ได้ไหม / ได้มั้ย",
            notes = "Adding ได้ไหม to a verb asks permission or makes a request: ห้องนี้ใช้ได้ไหม (Can I use this room?), รูปนี้ถ่ายได้ไหม (May I take this photo?). It is neutral-polite; with ครับ/คะ it becomes very polite: ขอได้ไหมครับ. For 'can (ability)' the same ได้ appears, so the question particle is what makes it a request.",
            tags = listOf("request", "question", "permission"),
            examples = listOf(
                ex("ห้องนี้ใช้ได้ไหม", "hong nii chai dai mai", "Can I use this room?"),
                ex("รูปนี้ถ่ายได้ไหมครับ", "rup nii thai dai mai khrap", "May I take this photo? (male speaker)"),
            ),
        ),
        pt(
            id = "th-tag-chai-mai",
            pattern = "ใช่ไหม / ใช่หรือเปล่า",
            romaji = "chai mai / chai rue plao",
            level = "A2",
            meaning = "right? isn't it? (asking for confirmation)",
            formation = "Statement + ใช่ไหม / ใช่หรือเปล่า",
            notes = "ใช่ไหม is the Thai tag question: คุณเป็นคนไทยใช่ไหม (You're Thai, right?). The expected answer is yes or no about the whole statement. Use มั้ย for a casual spelling. It is different from ไหม, which asks an open yes-no question.",
            tags = listOf("question", "confirmation", "particle"),
            examples = listOf(
                ex("คุณเป็นคนไทยใช่ไหม", "khun pen khon thai chai mai", "You are Thai, right?"),
                ex("นี่ของคุณใช่ไหมครับ", "nii khong khun chai mai khrap", "This is yours, right? (male speaker)"),
            ),
        ),
        pt(
            id = "th-please-chuai-noi",
            pattern = "ช่วย + กริยา + หน่อย",
            romaji = "chuai + kriya + noi",
            level = "A2",
            meaning = "please help / please do something (for me)",
            formation = "ช่วย + Verb (+ Object) + หน่อย",
            notes = "ช่วย ... หน่อย is the everyday polite request frame: ช่วยพูดช้าๆหน่อย (Please speak slowly), ช่วยเปิดประตูหน่อย (Please open the door). ช่วย literally means 'help', so the pattern softens the request, and หน่อย at the end adds 'a little / for me'. Add นะ/ครับ/ค่ะ to make it warmer.",
            tags = listOf("request", "imperative", "polite"),
            examples = listOf(
                ex("ช่วยพูดช้าๆหน่อย", "chuai phut cha-cha noi", "Please speak slowly."),
                ex("ช่วยเปิดประตูหน่อยครับ", "chuai poet pratu noi khrap", "Please open the door. (male speaker)"),
            ),
        ),
        pt(
            id = "th-softener-noi",
            pattern = "หน่อย",
            romaji = "noi",
            level = "A2",
            meaning = "a little; please (softens a request or command)",
            formation = "Verb / Adjective + หน่อย",
            notes = "หน่อย literally means 'a little' and softens commands, requests and suggestions: รอหน่อย (wait a bit), ลองชิมหน่อย (try a little). With ขอ it forms ขอ...หน่อย (may I have...?). Without it a bare command can sound abrupt, so learners should add หน่อย and a polite particle.",
            tags = listOf("particle", "softener", "request"),
            examples = listOf(
                ex("รอหน่อยนะ", "ro noi na", "Wait a moment, okay?"),
                ex("ขอน้ำหน่อยครับ", "kho nam noi khrap", "May I have some water? (male speaker)"),
            ),
        ),
        pt(
            id = "th-imperative-si",
            pattern = "สิ / ซิ",
            romaji = "si",
            level = "A2",
            meaning = "do it (urgent or encouraging imperative); come on",
            formation = "Verb / Phrase + สิ (ซิ after a falling tone)",
            notes = "สิ pushes a command or suggestion: กินข้าวก่อนสิ (Come on, eat first), ไปสิ (Go on, go!). It can sound impatient or playful depending on tone, so use it with people you are close to. For polite requests use ช่วย...หน่อย or ...ได้ไหม instead.",
            tags = listOf("particle", "imperative", "register"),
            examples = listOf(
                ex("กินข้าวก่อนสิ", "kin khao kon si", "Come on, eat first."),
                ex("ลองดูสิ", "long du si", "Go on, try it."),
            ),
        ),
        pt(
            id = "th-particle-ko",
            pattern = "ก็",
            romaji = "ko",
            level = "A2",
            meaning = "then, so, also; links clauses and adds emphasis",
            formation = "Subject / time phrase + ก็ + Verb; in ถ้า...ก็ the result clause takes ก็",
            notes = "ก็ is a small linking particle with several jobs: it marks the result in ถ้า...ก็ (if ... then), links a sequence (กินข้าวก็ไปเรียน), and adds 'also / as expected' (ฉันก็ไปเหมือนกัน). It often makes speech sound natural and less blunt. In fixed phrases it combines with other words: ก็ได้ (that's fine), ก็แล้วแต่ (it's up to you).",
            tags = listOf("particle", "discourse", "linking"),
            examples = listOf(
                ex("ฉันก็ชอบอาหารไทยเหมือนกัน", "chan ko chop ahan thai muean kan", "I like Thai food too."),
                ex("งั้นเราก็ไปกันเถอะ", "ngan rao ko pai kan thoe", "Then let's go together."),
            ),
        ),
        pt(
            id = "th-prohibition-ya",
            pattern = "อย่า + กริยา",
            romaji = "yaa + kriya",
            level = "A2",
            meaning = "do not ...! (negative command or prohibition)",
            formation = "อย่า + Verb (+ Object)",
            notes = "อย่า gives a negative command: อย่าไปสาย (Don't be late), อย่าเปิดประตู (Don't open the door). It is direct but not rude; add นะ or ครับ/ค่ะ to soften it: อย่าลืมนะ (Don't forget, okay?). For 'not' in statements use ไม่.",
            tags = listOf("imperative", "negation", "prohibition"),
            examples = listOf(
                ex("อย่าไปสาย", "yaa pai sai", "Don't be late."),
                ex("อย่าเปิดประตู", "yaa poet pratu", "Don't open the door."),
            ),
        ),
        pt(
            id = "th-ability-dai",
            pattern = "กริยา + ได้ / ได้ + กริยา",
            romaji = "kriya + dai / dai + kriya",
            level = "A2",
            meaning = "can, be able to; get the chance to",
            formation = "Verb (+ Object) + ได้ (can); Subject + ได้ + Verb (got to do)",
            notes = "ได้ marks ability or opportunity. After the verb it means 'can': ฉันว่ายน้ำได้ (I can swim), พูดภาษาไทยได้ (can speak Thai). Before the verb it says something was possible or happened: เมื่อวานได้ไปเที่ยว (got to go out yesterday). Its negative is ไม่ได้. Note that ได้ is different from ได้ไหม (request).",
            tags = listOf("modal", "ability", "auxiliary"),
            examples = listOf(
                ex("ฉันว่ายน้ำได้", "chan wainam dai", "I can swim."),
                ex("พรุ่งนี้ฉันได้ไปเที่ยวทะเล", "phrungnii chan dai pai thiao thale", "Tomorrow I get to go to the seaside."),
            ),
        ),
        pt(
            id = "th-desire-yaak",
            pattern = "อยาก + กริยา",
            romaji = "yaak + kriya",
            level = "A2",
            meaning = "want to (do something)",
            formation = "Subject + อยาก + Verb (+ Object)",
            notes = "อยาก goes directly before the verb: ฉันอยากไปเที่ยวญี่ปุ่น (I want to go to Japan). For 'want a noun' Thai uses อยากได้ + noun: อยากได้หนังสือเล่มนี้ (I want this book). To soften a desire, add หน่อย or use อยาก...บ้าง.",
            tags = listOf("modal", "desire", "verb"),
            examples = listOf(
                ex("ฉันอยากไปเที่ยวญี่ปุ่น", "chan yak pai thiao yipun", "I want to go to Japan."),
                ex("เขาอยากกินก๋วยเตี๋ยว", "khao yak kin kuaitiao", "He wants to eat noodles."),
            ),
        ),
        pt(
            id = "th-obligation-tong",
            pattern = "ต้อง + กริยา",
            romaji = "tong + kriya",
            level = "A2",
            meaning = "must, have to (obligation or strong necessity)",
            formation = "Subject + ต้อง + Verb (+ Object)",
            notes = "ต้อง states an obligation or necessity: นักเรียนต้องทำการบ้าน (Students must do homework), คุณต้องไปหาหมอนะ (You should go see a doctor). In the negative ต้องไม่ + verb means 'must not', while ไม่ต้อง + verb means 'do not have to'. For advice, ควร (should) is softer.",
            tags = listOf("modal", "obligation", "auxiliary"),
            examples = listOf(
                ex("นักเรียนต้องทำการบ้าน", "nakrian tong tham kanban", "Students must do their homework."),
                ex("คุณต้องพักผ่อนบ้างนะ", "khun tong phakphon bang na", "You should get some rest, okay?"),
            ),
        ),
        pt(
            id = "th-should-khuan",
            pattern = "ควร + กริยา",
            romaji = "khuan + kriya",
            level = "A2",
            meaning = "should, ought to (advice or expectation)",
            formation = "Subject + ควร + Verb (+ Object)",
            notes = "ควร gives advice or states what is proper: คุณควรพักผ่อนบ้าง (You should rest a little), เขาควรไปพบหมอ (He ought to see a doctor). It is gentler than ต้อง. In the negative ไม่ควร + verb means 'should not'.",
            tags = listOf("modal", "advice", "auxiliary"),
            examples = listOf(
                ex("คุณควรพักผ่อนบ้าง", "khun khuan phakphon bang", "You should get some rest."),
                ex("เราไม่ควรทิ้งขยะที่นี่", "rao mai khuan thing khaya thii nii", "We should not leave rubbish here."),
            ),
        ),
        pt(
            id = "th-ability-samart",
            pattern = "สามารถ + กริยา",
            romaji = "samat + kriya",
            level = "A2",
            meaning = "can, be able to (formal or written)",
            formation = "Subject + สามารถ + Verb (+ ได้)",
            notes = "สามารถ is the formal synonym of ได้ (ability) and is common in news, signs, job ads and official writing: เขาสามารถพูดภาษาอังกฤษได้ (He can speak English). It usually pairs with ได้ after the verb. In conversation ได้ alone is more natural.",
            tags = listOf("modal", "ability", "formal"),
            examples = listOf(
                ex("เขาสามารถพูดภาษาอังกฤษได้", "khao samat phut phasa angkrit dai", "He is able to speak English."),
                ex("ผู้สมัครสามารถสมัครออนไลน์ได้", "phu samak samat samak onlai dai", "Applicants can apply online."),
            ),
        ),
        pt(
            id = "th-conjunction-lae-kap",
            pattern = "และ / กับ",
            romaji = "lae / kap",
            level = "A2",
            meaning = "and; กับ also means 'with' (accompanying someone)",
            formation = "Noun + และ + Noun; Noun + กับ + Noun; Subject + Verb + กับ + person",
            notes = "และ is the general 'and' for words and clauses, common in writing and formal speech: ฉันชอบอ่านหนังสือและฟังเพลง. กับ is the everyday word for joining nouns and also means 'with': ฉันไปกับเพื่อน (I go with a friend), ข้าวกับไข่ (rice and egg). In speech และ is often reduced to กับ or dropped.",
            tags = listOf("conjunction", "and", "comitative"),
            examples = listOf(
                ex("ฉันชอบอ่านหนังสือและฟังเพลง", "chan chop an nangsue lae fang phleng", "I like reading books and listening to music."),
                ex("ฉันไปกับเพื่อน", "chan pai kap phuean", "I am going with a friend."),
            ),
        ),
        pt(
            id = "th-but-dtae",
            pattern = "แต่",
            romaji = "tae",
            level = "A2",
            meaning = "but; however",
            formation = "Clause + แต่ + Clause",
            notes = "แต่ joins two contrasting clauses: อาหารอร่อยแต่ราคาแพง (The food is delicious but expensive). It can follow a comma or stand at the start of a sentence in writing. It is not used inside the fixed frame ไม่เพียงแต่...ยัง (not only ... but also), where แต่ belongs to the larger pattern.",
            tags = listOf("conjunction", "contrast"),
            examples = listOf(
                ex("อาหารอร่อยแต่ราคาแพง", "ahan aroi tae rakha phaeng", "The food is delicious but expensive."),
                ex("ฉันอยากไปแต่ไม่มีเวลา", "chan yak pai tae mai mii wela", "I want to go, but I do not have time."),
            ),
        ),
        pt(
            id = "th-because-phro",
            pattern = "เพราะ / เพราะว่า",
            romaji = "phro / phro wa",
            level = "A2",
            meaning = "because",
            formation = "Clause + เพราะ / เพราะว่า + Clause (reason can come first or last)",
            notes = "เพราะ introduces a reason: ฉันไม่ไปเพราะฝนตก (I am not going because it is raining). เพราะว่า is slightly more explicit and often starts the sentence: เพราะว่าฝนตกฉันจึงไม่ไป. For a formal 'due to' use เนื่องจาก.",
            tags = listOf("conjunction", "reason", "cause"),
            examples = listOf(
                ex("ฉันไม่ไปเพราะฝนตก", "chan mai pai phro fon tok", "I am not going because it is raining."),
                ex("เพราะว่าเขาป่วยเขาจึงไม่มา", "phro wa khao puai khao choeng mai ma", "Because he is sick, he did not come."),
            ),
        ),
        pt(
            id = "th-if-tha",
            pattern = "ถ้า",
            romaji = "thaa",
            level = "A2",
            meaning = "if (real condition); in ถ้า...ก็ the result clause takes ก็",
            formation = "ถ้า + condition, (result clause with ก็)",
            notes = "ถ้า introduces a condition that may really happen: ถ้าฝนตกฉันจะอยู่บ้าน (If it rains, I will stay home). Thai often does not translate 'then', but ก็ can appear before the result verb for rhythm: ถ้าคุณมีเวลาเราก็ไปด้วยกัน. For an unreal or impossible condition Thai usually still uses ถ้า and relies on context.",
            tags = listOf("conditional", "conjunction"),
            examples = listOf(
                ex("ถ้าฝนตกฉันจะอยู่บ้าน", "thaa fon tok chan cha yuu ban", "If it rains, I will stay home."),
                ex("ถ้าคุณมีเวลาโทรหาฉันนะ", "thaa khun mii wela tho ha chan na", "If you have time, give me a call."),
            ),
        ),
        pt(
            id = "th-so-doi",
            pattern = "ดังนั้น / จึง / เลย",
            romaji = "dangnan / choeng / loei",
            level = "A2",
            meaning = "so, therefore, as a result",
            formation = "Reason clause + ดังนั้น / จึง / เลย + result clause",
            notes = "ดังนั้น (therefore) is formal and common in news and essays: ฝนตกหนัก ดังนั้นเราจึงไม่ไป. จึง is a written 'therefore, accordingly' placed before the result verb: เขาป่วยเขาจึงไม่มา. เลย is the conversational 'so / then' and often adds 'right away': งั้นฉันไปเลย (Then I'll go now).",
            tags = listOf("conjunction", "result", "consequence"),
            examples = listOf(
                ex("เขาป่วยดังนั้นเขาจึงไม่มา", "khao puai dangnan khao choeng mai ma", "He is sick, so he did not come."),
                ex("ฝนตกฉันเลยไม่ไป", "fon tok chan loei mai pai", "It is raining, so I am not going."),
            ),
        ),
        pt(
            id = "th-before-korn",
            pattern = "ก่อน",
            romaji = "kon",
            level = "A2",
            meaning = "before; first, beforehand",
            formation = "ก่อน + (ที่) + clause; Verb + ก่อน (do something first)",
            notes = "ก่อน marks what happens earlier: ก่อนนอนฉันดื่มนม (Before bed I drink milk). After a verb it means 'first / before doing anything else': กินข้าวก่อน (Let's eat first), ไปก่อนนะ (I'm leaving first). For 'before' as a conjunction before a clause, ก่อนที่ is common.",
            tags = listOf("time", "sequence", "preposition"),
            examples = listOf(
                ex("ก่อนนอนฉันดื่มนม", "kon non chan duem nom", "Before going to bed, I drink milk."),
                ex("กินข้าวก่อนนะ", "kin khao kon na", "Let's eat first, okay?"),
            ),
        ),
        pt(
            id = "th-after-lang",
            pattern = "หลัง / หลังจาก",
            romaji = "lang / lang chak",
            level = "A2",
            meaning = "after; หลัง also means 'behind' (space)",
            formation = "หลัง(จาก) + noun / clause; Verb + หลัง",
            notes = "หลัง(จาก) marks what happened before the main event: หลังอาหารฉันกินยา (After meals I take medicine), หลังจากนั้น (after that). The same word หลัง means 'back' or 'behind': ข้างหลังบ้าน (behind the house), ปวดหลัง (backache).",
            tags = listOf("time", "sequence", "preposition"),
            examples = listOf(
                ex("หลังอาหารฉันกินยา", "lang ahan chan kin ya", "After meals I take medicine."),
                ex("หลังจากนั้นเราไปตลาด", "lang chak nan rao pai talat", "After that we went to the market."),
            ),
        ),
        pt(
            id = "th-comparative-kwa",
            pattern = "A + (คุณศัพท์) + กว่า + B",
            romaji = "A + khunsap + kwaa + B",
            level = "A2",
            meaning = "more ... than (comparative)",
            formation = "A + Adjective + กว่า + B; more + Adjective = Adjective + กว่า",
            notes = "กว่า follows the adjective to compare two things: เขาสูงกว่าฉัน (He is taller than me), รถคันนี้เร็วกว่ารถคันนั้น (This car is faster than that one). For 'more than' with a verb or amount use มากกว่า: มากกว่าห้าคน (more than five people). The adjective itself does not change.",
            tags = listOf("comparison", "adjective", "degree"),
            examples = listOf(
                ex("เขาสูงกว่าฉัน", "khao sung kwa chan", "He is taller than me."),
                ex("วันนี้อากาศดีกว่าเมื่อวาน", "wannii akat di kwa mueawanni", "The weather is better today than yesterday."),
            ),
        ),
        pt(
            id = "th-superlative-thi-sut",
            pattern = "ที่สุด",
            romaji = "thii sut",
            level = "A2",
            meaning = "the most / -est (superlative)",
            formation = "Adjective / Verb + ที่สุด",
            notes = "ที่สุด after an adjective or verb means 'the most' or '-est': รถคันนี้เร็วที่สุด (This car is the fastest), อาหารที่นี่อร่อยที่สุด (The food here is the most delicious). In very informal speech it is sometimes reduced to สุดๆ, but ที่สุด works in every register.",
            tags = listOf("comparison", "superlative", "degree"),
            examples = listOf(
                ex("รถคันนี้เร็วที่สุด", "rot khan nii reo thii sut", "This car is the fastest."),
                ex("อาหารที่นี่อร่อยที่สุด", "ahan thii nii aroi thii sut", "The food here is the most delicious."),
            ),
        ),

        // ================================================================== B1
        pt(
            id = "th-relative-thi",
            pattern = "คำนาม + ที่ + ประโยค",
            romaji = "khamnaam + thii + pra-yok",
            level = "B1",
            meaning = "relative clause marker: who / which / that",
            formation = "Noun + ที่ + clause (the clause can end in a verb or adjective)",
            notes = "ที่ links a noun to the clause that describes it: หนังสือที่ฉันอ่านสนุกมาก (The book that I read is very fun), คนที่ยืนหน้าประตู (the person standing in front of the door). The noun comes first and the clause follows with no relative pronoun change. Do not confuse it with ที่ as 'at' in อยู่ที่บ้าน, or with fixed words such as ที่สุด (most), ที่ไหน (where) and ที่นี่ (here).",
            tags = listOf("relative-clause", "clause", "noun-modifier"),
            examples = listOf(
                ex("หนังสือที่ฉันอ่านสนุกมาก", "nangsue thii chan an sanuk mak", "The book that I read is very fun."),
                ex("คนที่ยืนหน้าประตูคือครูของฉัน", "khon thii yuen na pratu khue khru khong chan", "The person standing at the door is my teacher."),
            ),
        ),
        pt(
            id = "th-passive-thuuk",
            pattern = "ถูก / โดน + (ผู้กระทำ) + กริยา",
            romaji = "thuuk / don + (phu kratham) + kriya",
            level = "B1",
            meaning = "passive voice: something is done to the subject (often unwanted)",
            formation = "Receiver + ถูก / โดน + (Agent) + Verb",
            notes = "ถูก before a verb turns the subject into the receiver of the action: กระเป๋าถูกขโมย (The bag was stolen), เขาถูกครูดุ (He was scolded by the teacher). The agent can sit between ถูก and the verb. โดน is the colloquial passive and strongly suggests something unpleasant: โดนฝน (got caught in the rain). Do not confuse ถูก (passive) with ถูก 'cheap / correct' (ราคาถูก, ถูกต้อง).",
            tags = listOf("passive", "voice", "structure"),
            examples = listOf(
                ex("กระเป๋าของฉันถูกขโมยเมื่อวานนี้", "krapao khong chan thuuk khamoi mueawanni", "My bag was stolen yesterday."),
                ex("เขาถูกครูดุหน้าชั้นเรียน", "khao thuuk khru du na chan rian", "He was scolded by the teacher in front of the class."),
            ),
        ),
        pt(
            id = "th-reciprocal-kan",
            pattern = "กริยา + กัน",
            romaji = "kriya + kan",
            level = "B1",
            meaning = "each other / one another; together; and กัน also marks 'same'",
            formation = "Subject (plural) + Verb + กัน",
            notes = "กัน after a verb says the action is mutual or shared: เขาสองคนรักกันมาก (The two of them love each other very much), เราช่วยกันทำงาน (We work together). It also appears in comparisons with the sense 'the same': เหมือนกัน (the same), ไม่เหมือนกัน (different). With commands กัน invites everyone: ไปกันเถอะ (Let's go, everyone).",
            tags = listOf("particle", "reciprocal", "plural"),
            examples = listOf(
                ex("เขาสองคนรักกันมาก", "khao song khon rak kan mak", "The two of them love each other very much."),
                ex("เราช่วยกันทำงาน", "rao chuai kan tham ngan", "We work together."),
            ),
        ),
        pt(
            id = "th-serial-verb",
            pattern = "กริยา + กริยา (ไป / มา / เข้า / ออก / ขึ้น / ลง)",
            romaji = "kriya + kriya",
            level = "B1",
            meaning = "serial verbs: two verbs in a row without a conjunction",
            formation = "Motion verb (ไป / มา) + Verb; Verb + direction verb (ไป / มา / เข้า / ออก / ขึ้น / ลง)",
            notes = "Thai strings verbs together without 'to' or 'and': ไปกินข้าว (go eat), มาเรียน (come to study), เดินไป (walk away), วิ่งมา (come running), หยิบขึ้น (pick up). The first verb carries the main action or direction and the second adds purpose or direction. English needs prepositions or infinitives here; Thai needs none.",
            tags = listOf("serial-verb", "verb", "syntax"),
            examples = listOf(
                ex("ฉันไปกินข้าวกับเพื่อน", "chan pai kin khao kap phuean", "I go to eat with a friend."),
                ex("เขาเดินมาจากบ้าน", "khao doen ma chak ban", "He walked here from his house."),
            ),
        ),
        pt(
            id = "th-complement-wa",
            pattern = "กริยา + ว่า + ประโยค",
            romaji = "kriya + waa + pra-yok",
            level = "B1",
            meaning = "that (introduces a reported statement, thought or feeling)",
            formation = "Speech or thought verb (บอก, พูด, คิด, รู้, เห็น ...) + ว่า + clause",
            notes = "ว่า introduces the content of saying, thinking, knowing or hearing: เขาบอกว่าพรุ่งนี้จะมา (He said that he will come tomorrow), ฉันคิดว่าอาหารอร่อย (I think the food is delicious). The clause after ว่า keeps normal word order and does not need a tense change.",
            tags = listOf("clause", "complement", "reporting"),
            examples = listOf(
                ex("เมื่อวานเขาบอกว่าพรุ่งนี้จะมา", "mueawanni khao bok wa phrungnii cha ma", "Yesterday he said that he would come tomorrow."),
                ex("ฉันคิดว่าอาหารร้านนี้อร่อย", "chan khit wa ahan ran nii aroi", "I think the food at this restaurant is delicious."),
            ),
        ),
        pt(
            id = "th-complement-hai",
            pattern = "ให้ + คน + กริยา / กริยา + ให้",
            romaji = "hai + khon + kriya",
            level = "B2",
            meaning = "to let or make someone do; to do something for someone",
            formation = "Verb + ให้ + person + Verb; Speech/request verb + ให้; Verb + Object + ให้ + person",
            notes = "ให้ has two grammar jobs besides 'give'. (1) After a verb it means 'for someone': ซื้อหนังสือให้เธอ (buy a book for her). (2) Before a person and a verb it means 'let / have someone do': แม่ให้ฉันซื้อนม (Mother had me buy milk), ครูสั่งให้นักเรียนทำการบ้าน (The teacher told the students to do homework). The person comes between ให้ and the second verb.",
            tags = listOf("causative", "benefactive", "verb"),
            examples = listOf(
                ex("แม่ให้ฉันซื้อนม", "mae hai chan sue nom", "Mother had me buy milk."),
                ex("ครูสั่งให้นักเรียนทำการบ้าน", "khru sang hai nakrian tham kanban", "The teacher told the students to do their homework."),
            ),
        ),
        pt(
            id = "th-causative-thamhai",
            pattern = "ทำให้",
            romaji = "tham hai",
            level = "B2",
            meaning = "to make (someone or something) do or become; to cause",
            formation = "Subject + ทำให้ + (Object) + Verb / Adjective",
            notes = "ทำให้ combines ทำ (do) with ให้ (make/let) and says that something causes a result: เรื่องนี้ทำให้ฉันดีใจ (This made me glad), เสียงดังทำให้ฉันนอนไม่หลับ (The noise made me unable to sleep). The result can be a verb or an adjective; the object comes right after ทำให้.",
            tags = listOf("causative", "verb", "result"),
            examples = listOf(
                ex("เรื่องนี้ทำให้ฉันดีใจ", "rueang nii tham hai chan di chai", "This made me glad."),
                ex("เสียงดังทำให้ฉันนอนไม่หลับ", "siang dang tham hai chan non mai lap", "The loud noise kept me from sleeping."),
            ),
        ),
        pt(
            id = "th-if-then-ko",
            pattern = "ถ้า … ก็",
            romaji = "thaa ... ko",
            level = "B1",
            meaning = "if ... then ... (correlative conditional)",
            formation = "ถ้า + condition + (subject) + ก็ + result",
            notes = "Thai conditionals often pair ถ้า with ก็ in the result clause: ถ้าคุณมีเวลาเราก็ไปด้วยกัน (If you have time, we'll go together). ก็ here is a linking 'then' and does not change the verb. It is optional, but it makes the sentence flow naturally and signals that the first clause is the condition.",
            tags = listOf("conditional", "correlative", "conjunction"),
            examples = listOf(
                ex("ถ้าคุณมีเวลาเราก็ไปด้วยกัน", "thaa khun mii wela rao ko pai duai kan", "If you have time, we will go together."),
                ex("ถ้าฝนไม่ตกฉันก็จะไปวิ่ง", "thaa fon mai tok chan ko cha pai wing", "If it does not rain, I will go running."),
            ),
        ),
        pt(
            id = "th-concessive-mae",
            pattern = "แม้ว่า / ถึงแม้ว่า",
            romaji = "mae wa / thueng mae wa",
            level = "B2",
            meaning = "although, even though",
            formation = "แม้ว่า / ถึงแม้ว่า + clause, (result clause with ก็)",
            notes = "แม้ว่า introduces a fact that contrasts with the main clause: แม้ว่าฝนจะตกเราก็ไป (Even though it was raining, we went). ถึงแม้ว่า is a stronger, more formal variant. The result clause often carries ก็. For 'even if' in a hypothetical case, Thai also uses ถึง...ก็ in speech.",
            tags = listOf("concession", "conjunction", "contrast"),
            examples = listOf(
                ex("แม้ว่าฝนจะตกเราก็ไป", "mae wa fon cha tok rao ko pai", "Even though it was raining, we went."),
                ex("ถึงแม้ว่ารถติดเขาก็มาทันเวลา", "thueng mae wa rot tit khao ko ma than wela", "Although the traffic was bad, he arrived on time."),
            ),
        ),
        pt(
            id = "th-purpose-phuea",
            pattern = "เพื่อ + กริยา / คำนาม",
            romaji = "phuea + kriya / khamnaam",
            level = "B1",
            meaning = "in order to; for (purpose or beneficiary)",
            formation = "Subject + Verb + เพื่อ + Verb / Noun",
            notes = "เพื่อ introduces a purpose: ฉันมาเพื่อเรียนภาษาไทย (I came to study Thai), เขาทำเพื่อครอบครัว (He does it for his family). It is slightly more formal than ให้ in purpose clauses. To say 'so that someone can ...', use เพื่อให้ + clause.",
            tags = listOf("purpose", "preposition", "conjunction"),
            examples = listOf(
                ex("ฉันมาเพื่อเรียนภาษาไทย", "chan ma phuea rian phasa thai", "I came to study Thai."),
                ex("เขาทำงานหนักเพื่อครอบครัว", "khao tham ngan nak phuea khropkhrua", "He works hard for his family."),
            ),
        ),
        pt(
            id = "th-only-thaonan",
            pattern = "เท่านั้น",
            romaji = "thaonan",
            level = "B1",
            meaning = "only; that is all",
            formation = "Noun / Clause + เท่านั้น",
            notes = "เท่านั้น at the end of a phrase limits it: ฉันมีเงินห้าสิบบาทเท่านั้น (I have only fifty baht), เขาพูดเท่านั้น (He only said that). It is stronger and more formal than แค่ / เพียง (only), which go before the noun or verb: แค่ห้าบาท (just five baht).",
            tags = listOf("limit", "particle", "focus"),
            examples = listOf(
                ex("ฉันมีเงินห้าสิบบาทเท่านั้น", "chan mii ngoen hasip bat thaonan", "I have only fifty baht."),
                ex("เขาต้องการของขวัญชิ้นเดียวเท่านั้น", "khao tongkan khong khwan chin diao thaonan", "He wants only one gift."),
            ),
        ),
        pt(
            id = "th-since-tang-tae",
            pattern = "ตั้งแต่",
            romaji = "tang tae",
            level = "B1",
            meaning = "since; from (a time or a starting point)",
            formation = "ตั้งแต่ + time / place / noun",
            notes = "ตั้งแต่ marks the starting point of a period or range: ฉันอยู่ที่นี่ตั้งแต่ปีที่แล้ว (I have lived here since last year), ร้านเปิดตั้งแต่เก้าโมงเช้า (The shop is open from 9 a.m.). The action that started in the past needs no special tense in Thai; the time phrase carries the meaning.",
            tags = listOf("time", "preposition", "starting-point"),
            examples = listOf(
                ex("ฉันอยู่ที่นี่ตั้งแต่ปีที่แล้ว", "chan yuu thii nii tang tae pii thii laew", "I have lived here since last year."),
                ex("ร้านเปิดตั้งแต่เก้าโมงเช้า", "ran poet tang tae kao mong chao", "The shop is open from 9 a.m."),
            ),
        ),
        pt(
            id = "th-maybe-at",
            pattern = "อาจ / อาจจะ",
            romaji = "at / at cha",
            level = "B1",
            meaning = "may, might; perhaps (possibility)",
            formation = "Subject + (อาจ) + Verb; Subject + อาจจะ + Verb",
            notes = "อาจ or อาจจะ before a verb says something is possible: เขาอาจจะไม่มา (He might not come), อาจมีฝนตกตอนบ่าย (It might rain in the afternoon). It is common in both speech and writing, and softer than ต้อง. For a stronger guess use คง or น่าจะ.",
            tags = listOf("modal", "possibility", "adverb"),
            examples = listOf(
                ex("เขาอาจจะไม่มา", "khao at cha mai ma", "He might not come."),
                ex("อาจมีฝนตกตอนบ่าย", "at mii fon tok ton bai", "It might rain in the afternoon."),
            ),
        ),
        pt(
            id = "th-probably-na-cha",
            pattern = "น่าจะ",
            romaji = "na cha",
            level = "B1",
            meaning = "probably; should (expectation based on reasoning)",
            formation = "Subject + น่าจะ + Verb / Adjective",
            notes = "น่าจะ gives a confident guess or expectation: เขาน่าจะถึงแล้ว (He has probably arrived by now), อากาศน่าจะดีพรุ่งนี้ (The weather should be nice tomorrow). It combines น่า (worth/likely) with จะ and is softer than saying something is certain. For advice ('you should') use ควร instead.",
            tags = listOf("modal", "probability", "expectation"),
            examples = listOf(
                ex("เขาน่าจะถึงแล้ว", "khao na cha thueng laew", "He has probably arrived by now."),
                ex("พรุ่งนี้น่าจะอากาศดี", "phrungnii na cha akat di", "The weather should be nice tomorrow."),
            ),
        ),

        // ================================================================== B2
        pt(
            id = "th-which-sung",
            pattern = "ซึ่ง",
            romaji = "sueng",
            level = "B2",
            meaning = "who / which / that (formal relative marker, also 'and therefore')",
            formation = "Noun + ซึ่ง + clause; Clause + ซึ่ง + result",
            notes = "ซึ่ง is the formal relative marker, common in news, reports and academic writing: เขาซึ่งเป็นเพื่อนสนิทของฉันจะไปต่างประเทศ (He, who is my close friend, will go abroad). Unlike ที่, it is rarely used in casual speech. It can also introduce a result clause: ฝนตกหนักซึ่งทำให้การเดินทางล่าช้า (It rained heavily, which delayed the journey).",
            tags = listOf("relative-clause", "formal", "written"),
            examples = listOf(
                ex("เขาซึ่งเป็นเพื่อนสนิทของฉันจะไปต่างประเทศ", "khao sueng pen phuean sanit khong chan cha pai tangprathet", "He, who is my close friend, will go abroad."),
                ex("ฝนตกหนักซึ่งทำให้การเดินทางล่าช้า", "fon tok nak sueng tham hai kan doenthang lacha", "It rained heavily, which delayed the journey."),
            ),
        ),
        pt(
            id = "th-not-only-mai-thiang",
            pattern = "ไม่เพียงแต่ … ยัง …",
            romaji = "mai phiang tae ... yang ...",
            level = "B2",
            meaning = "not only ... but also ...",
            formation = "Subject + ไม่เพียงแต่ + Verb/Predicate + (Subject) + ยัง + Verb/Predicate + (ด้วย)",
            notes = "ไม่เพียงแต่...ยัง... adds a second, usually stronger point: เขาไม่เพียงแต่พูดภาษาอังกฤษได้ยังพูดภาษาจีนได้ด้วย (He not only speaks English but also Chinese). The second clause often ends in ด้วย. ไม่เพียงแค่...ยัง... is a common, slightly less formal alternative, and the second clause often ends in ด้วย.",
            tags = listOf("correlative", "addition", "formal"),
            examples = listOf(
                ex("เขาไม่เพียงแต่พูดภาษาอังกฤษได้ยังพูดภาษาจีนได้ด้วย", "khao mai phiang tae phut phasa angkrit dai yang phut phasa chin dai duai", "He not only speaks English but also Chinese."),
                ex("อาหารไทยไม่เพียงแต่อร่อยยังมีประโยชน์ด้วย", "ahan thai mai phiang tae aroi yang mii prayot duai", "Thai food is not only delicious but also healthy."),
            ),
        ),
        pt(
            id = "th-as-soon-thanthi",
            pattern = "ทันทีที่",
            romaji = "thanthii thii",
            level = "B2",
            meaning = "as soon as (the moment that ...)",
            formation = "ทันทีที่ + clause, result clause",
            notes = "ทันทีที่ joins two events that happen immediately one after the other: เขาตื่นทันทีที่ได้ยินเสียงปลุก (He woke up as soon as he heard the alarm). It is a single fixed connector and can start the sentence or follow the subject. For 'as soon as' in speech, พอ...ก็ is more common.",
            tags = listOf("time", "conjunction", "sequence"),
            examples = listOf(
                ex("เขาตื่นทันทีที่ได้ยินเสียงปลุก", "khao tuen thanthii thii dai yin siang pluk", "He woke up as soon as he heard the alarm."),
                ex("ฉันจะโทรหาคุณทันทีที่ถึงบ้าน", "chan cha tho ha khun thanthii thii thueng ban", "I will call you as soon as I get home."),
            ),
        ),
        pt(
            id = "th-seem-du-muean",
            pattern = "ดูเหมือน (ว่า)",
            romaji = "du muean (wa)",
            level = "B2",
            meaning = "it seems; it looks like (seeming or appearance)",
            formation = "ดูเหมือน (ว่า) + clause; Subject + ดูเหมือน + Adjective",
            notes = "ดูเหมือน reports an impression rather than a fact: ดูเหมือนเขาจะไม่สบาย (It seems he is not well), เขาดูเหมือนจะรู้เรื่องนี้ (He seems to know about this). With ว่า the clause is more explicit: ดูเหมือนว่าฝนจะตก. For 'look like' with a noun use เหมือน: เขาเหมือนพ่อ.",
            tags = listOf("evidential", "seeming", "verb"),
            examples = listOf(
                ex("ดูเหมือนเขาจะไม่สบาย", "du muean khao cha mai sabai", "It seems he is not well."),
                ex("ดูเหมือนว่าฝนจะตกตอนเย็น", "du muean wa fon cha tok ton yen", "It looks like it will rain this evening."),
            ),
        ),
    )

    private val ENTRIES_BY_ID: Map<String, Entry> = ENTRIES.associateBy { it.id }

    // ── Public API ──────────────────────────────────────────────────────

    /** All Thai grammar points in guide order (A1 to B2, then curated order). */
    fun all(): List<GrammarPoint> = ENTRIES.map { it.toPoint(anchor = "") }

    /**
     * Grammar points found in [text], most important first, with each point's
     * exact trigger surface in [GrammarPoint.anchor]. [max] caps the result.
     */
    fun matchSentence(text: String, max: Int = 6): List<GrammarPoint> =
        matchSentenceDetailed(text, max).map { it.point }

    /**
     * Same as [matchSentence] but also reports the token and character span of
     * each matched anchor, so callers and tests can locate the trigger in the
     * original text without guessing when an anchor string repeats.
     *
     * All tokenization, TCC segmentation, rule matching and ranking run in the
     * Rust `huabi_core` library ([ThaiGrammarNative]); this method only maps
     * the returned entry ids/spans back to [GrammarPoint]s. There is no Kotlin
     * matching fallback: if the native library cannot be loaded the call throws
     * [IllegalStateException].
     */
    internal fun matchSentenceDetailed(text: String, max: Int = 6): List<ThaiGrammarMatch> {
        if (max <= 0 || text.isBlank()) return emptyList()
        val rows = ThaiGrammarNative.matchSentence(text, max)
        if (rows.isEmpty()) return emptyList()
        val out = ArrayList<ThaiGrammarMatch>(rows.size)
        for (row in rows) {
            val entry = ENTRIES_BY_ID[row.entryId]
                ?: throw IllegalStateException(
                    "huabi_core matchThaiGrammar returned unknown Thai grammar entry '${row.entryId}'",
                )
            if (row.charStart < 0 || row.charEnd < row.charStart || row.charEnd > text.length) {
                throw IllegalStateException(
                    "huabi_core matchThaiGrammar returned invalid span ${row.charStart}..${row.charEnd} " +
                        "for '${row.entryId}' in text of length ${text.length}",
                )
            }
            if (row.startToken < 0 || row.endToken < row.startToken) {
                throw IllegalStateException(
                    "huabi_core matchThaiGrammar returned invalid token span ${row.startToken}..${row.endToken} " +
                        "for '${row.entryId}'",
                )
            }
            out.add(
                ThaiGrammarMatch(
                    point = entry.toPoint(anchor = text.substring(row.charStart, row.charEnd)),
                    startToken = row.startToken,
                    endToken = row.endToken,
                    charStart = row.charStart,
                    charEnd = row.charEnd,
                    priority = row.priority,
                ),
            )
        }
        return out
    }

    /** Search the Thai grammar guide by Thai pattern, romanization, meaning or tag. */
    fun search(
        query: String,
        level: String? = null,
        limit: Int = 200,
    ): List<GrammarPoint> {
        val lvl = level?.takeIf { it in LEVELS }
        val pool = if (lvl == null) ENTRIES else ENTRIES.filter { it.level == lvl }
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return pool.take(limit).map { it.toPoint("") }
        val compact = compactQuery(q)
        val scored = pool.mapNotNull { entry ->
            var score = 0
            val pattern = entry.pattern.lowercase(Locale.ROOT)
            val patternCompact = compactQuery(pattern)
            val romaji = entry.romaji.lowercase(Locale.ROOT)
            val romajiCompact = compactQuery(romaji)
            val meaning = entry.meaning.lowercase(Locale.ROOT)
            val formation = entry.formation.lowercase(Locale.ROOT)
            val notes = entry.notes.lowercase(Locale.ROOT)
            if (pattern == q || patternCompact == compact || romaji == q || romajiCompact == compact) {
                score += 200
            } else if (pattern.startsWith(q) || patternCompact.startsWith(compact) ||
                romaji.startsWith(q) || romajiCompact.startsWith(compact)
            ) {
                score += 100
            } else if (pattern.contains(q) || patternCompact.contains(compact) ||
                romaji.contains(q) || romajiCompact.contains(compact)
            ) {
                score += 60
            }
            if (meaning.contains(q)) score += 40
            if (formation.contains(q)) score += 25
            if (notes.contains(q)) score += 15
            if (entry.tags.any { it.lowercase(Locale.ROOT).contains(q) }) score += 14
            if (entry.examples.any {
                    it.th.lowercase(Locale.ROOT).contains(q) ||
                        compactQuery(it.roman.lowercase(Locale.ROOT)).contains(compact) ||
                        it.en.lowercase(Locale.ROOT).contains(q)
                }
            ) {
                score += 8
            }
            if (score > 0) entry to score else null
        }.sortedWith(
            compareByDescending<Pair<Entry, Int>> { it.second }
                .thenBy { it.first.pattern.length }
                .thenBy { LEVELS.indexOf(it.first.level) },
        ).take(limit).map { it.first.toPoint("") }
        return scored
    }

    // ── Internals ───────────────────────────────────────────────────────

    private fun compactQuery(input: String): String =
        input.replace(" ", "").replace("-", "").replace(".", "").replace("…", "")

    private fun Entry.toPoint(anchor: String): GrammarPoint = GrammarPoint(
        id = id,
        pattern = pattern,
        reading = "",
        romaji = romaji,
        level = level,
        meaning = meaning,
        formation = formation,
        notes = notes,
        examples = examples.map {
            GrammarExample(
                ja = it.th,
                furigana = "",
                en = it.en,
                pinyin = it.roman,
            )
        },
        tags = tags,
        language = LANGUAGE,
        anchor = anchor,
        langTag = "th",
    )
}

/** A grammar match with its exact character span in the source sentence. */
internal data class ThaiGrammarMatch(
    val point: GrammarPoint,
    val startToken: Int,
    val endToken: Int,
    val charStart: Int,
    val charEnd: Int,
    val priority: Int,
)
