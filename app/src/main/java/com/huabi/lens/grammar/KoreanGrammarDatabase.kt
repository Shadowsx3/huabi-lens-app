package com.huabi.lens.grammar

import java.util.Locale

/**
 * Original Korean grammar reference for the offline Grammar guide.
 *
 * Levels follow CEFR bands (A1 to B2) rather than JLPT, covering the core
 * beginner-to-upper-intermediate patterns a learner meets in textbooks,
 * graded readers, news and games. Examples carry Revised Romanization in the
 * shared [GrammarExample.pinyin] slot so the guide can show a pronunciation
 * line under each Korean sentence.
 */
object KoreanGrammarDatabase {

    const val LANGUAGE = "ko"

    val LEVELS: List<String> = listOf("A1", "A2", "B1", "B2")

    private class Example(val ko: String, val romaja: String, val en: String)

    private class Entry(
        val id: String,
        val pattern: String,
        val romaja: String,
        val level: String,
        val meaning: String,
        val formation: String,
        val notes: String,
        val tags: List<String>,
        val examples: List<Example>,
    )

    private fun ex(ko: String, romaja: String, en: String) = Example(ko, romaja, en)

    private fun pt(
        id: String,
        pattern: String,
        romaja: String,
        level: String,
        meaning: String,
        formation: String,
        notes: String,
        tags: List<String>,
        vararg examples: Example,
    ) = Entry(id, pattern, romaja, level, meaning, formation, notes, tags, examples.toList())

    private val ENTRIES: List<Entry> = listOf(
        // ------------------------------------------------------------------ A1
        pt(
            "ko-ieyo-yeyo", "이에요/예요", "i-e-yo / ye-yo", "A1",
            "is / am / are (polite copula)",
            "Noun ending in a consonant + 이에요; noun ending in a vowel + 예요",
            "Use 이에요 after a final consonant (학생이에요) and 예요 after a vowel (의사예요, 저예요). It is the polite present form of 이다 and is safe in everyday conversation. The informal form is 이야/야.",
            listOf("copula", "polite", "basic"),
            ex("저는 학생이에요.", "jeo-neun haksaeng-i-e-yo.", "I am a student."),
            ex("이거는 제 책이에요.", "i-geo-neun je chaek-i-e-yo.", "This is my book."),
        ),
        pt(
            "ko-topic-eun-neun", "은/는", "eun / neun", "A1",
            "topic particle: as for ...; contrast or general statement",
            "Noun ending in a consonant + 은; noun ending in a vowel + 는",
            "은/는 marks what the sentence is about and often sets up a contrast with something else: 저는 학생이에요 (as for me, I am a student). Compare 이/가, which simply identifies the subject or brings focus to it.",
            listOf("particle", "topic", "contrast"),
            ex("저는 한국어를 배워요.", "jeo-neun hanguk-eo-reul bae-wo-yo.", "I learn Korean."),
            ex("오늘은 날씨가 좋아요.", "o-neul-eun nal-ssi-ga jo-a-yo.", "As for today, the weather is nice."),
        ),
        pt(
            "ko-subject-i-ga", "이/가", "i / ga", "A1",
            "subject particle: marks who or what does, is or exists",
            "Noun ending in a consonant + 이; noun ending in a vowel + 가",
            "Use 이/가 for the subject, especially with 있다/없다, adjectives and new information: 고양이가 있어요. In many simple sentences 이/가 and 은/는 both work, but the nuance changes from 'who is it?' to 'what about...?'.",
            listOf("particle", "subject"),
            ex("고양이가 있어요.", "go-yang-i-ga iss-eo-yo.", "There is a cat."),
            ex("날씨가 추워요.", "nal-ssi-ga chu-wo-yo.", "The weather is cold."),
        ),
        pt(
            "ko-object-eul-reul", "을/를", "eul / reul", "A1",
            "object particle: marks the thing a verb acts on",
            "Noun ending in a consonant + 을; noun ending in a vowel + 를",
            "Place 을/를 after a direct object before the verb: 밥을 먹어요. In casual speech it is often dropped once the meaning is clear, but keeping it makes the sentence easier to follow.",
            listOf("particle", "object"),
            ex("밥을 먹어요.", "ba-beul meog-eo-yo.", "I eat a meal."),
            ex("음악을 들어요.", "eum-ag-eul deur-eo-yo.", "I listen to music."),
        ),
        pt(
            "ko-direction-e", "에 가다", "e gada", "A1",
            "to (a place); at / on (a time)",
            "Place or time + 에 + movement or existence verb",
            "에 marks a destination with movement verbs (학교에 가요) and a point in time (세 시에 만나요). For an action happening at a place, use 에서 instead: 도서관에서 공부해요.",
            listOf("particle", "direction", "time"),
            ex("학교에 가요.", "hag-gyo-e ga-yo.", "I go to school."),
            ex("내일 서울에 가요.", "nae-il seo-ul-e ga-yo.", "I am going to Seoul tomorrow."),
        ),
        pt(
            "ko-eseo", "에서", "eseo", "A1",
            "at / in (a place of action); from (a place)",
            "Place + 에서 + action verb; place + 에서 + 오다/출발하다",
            "에서 marks where an action takes place (도서관에서 공부해요) or the starting point of movement (부산에서 왔어요). Do not use 에 for an action location: 학교에 공부해요 is wrong, 학교에서 공부해요 is right.",
            listOf("particle", "place", "origin"),
            ex("도서관에서 공부해요.", "do-seo-gwan-e-seo gong-bu-hae-yo.", "I study at the library."),
            ex("부산에서 왔어요.", "bu-san-e-seo wass-eo-yo.", "I came from Busan."),
        ),
        pt(
            "ko-possessive-ui", "의", "ui", "A1",
            "possessive particle: 's / of",
            "Owner + 의 + thing owned",
            "의 links a possessor to a noun: 선생님의 책 (the teacher's book). In everyday speech it is often pronounced 에 and dropped in familiar phrases like 제 책 (my book), 내 친구 (my friend).",
            listOf("particle", "possessive"),
            ex("선생님의 책이에요.", "seon-saeng-nim-ui chaeg-i-e-yo.", "It is the teacher's book."),
            ex("저의 친구를 만났어요.", "jeo-ui chin-gu-reul man-nass-eo-yo.", "I met my friend."),
        ),
        pt(
            "ko-do-also", "도", "do", "A1",
            "also / too",
            "Noun + 도 (replaces 은/는, 이/가 or 을/를)",
            "도 replaces the ordinary particle rather than stacking on top of it: 저도 학생이에요 (I am a student too), not 저는도. It can attach to almost any noun or pronoun.",
            listOf("particle", "addition"),
            ex("저도 학생이에요.", "jeo-do hagsaeng-i-e-yo.", "I am a student too."),
            ex("커피도 마실래요?", "keo-pi-do ma-sil-lae-yo?", "Would you like coffee too?"),
        ),
        pt(
            "ko-man-only", "만", "man", "A1",
            "only / just",
            "Noun + 만 (replaces ordinary particles; extra particles can follow)",
            "만 limits the noun to one thing: 물만 마셔요 (I only drink water). It can be followed by other particles, as in 물만으로는 부족해요. 잠깐만 means 'just a moment'.",
            listOf("particle", "limit"),
            ex("물만 마셔요.", "mul-man ma-syeo-yo.", "I only drink water."),
            ex("잠깐만 기다려 주세요.", "jam-kkan-man gi-da-ryeo ju-se-yo.", "Please wait just a moment."),
        ),
        pt(
            "ko-and-wa-gwa", "와/과, 하고, (이)랑", "wa / gwa, hago, (i)rang", "A1",
            "and / with (connecting nouns)",
            "Noun ending in a vowel + 와; consonant + 과; 하고 and (이)랑 work with either",
            "These connect only nouns, not sentences. 와/과 is neutral and slightly formal, 하고 is conversational, and (이)랑 is casual. With a verb like 만나다 or 가다 they also mean 'with': 친구하고 영화를 봤어요 (I watched a movie with a friend).",
            listOf("particle", "conjunction", "with"),
            ex("사과와 우유를 샀어요.", "sa-gwa-wa u-yu-reul sass-eo-yo.", "I bought apples and milk."),
            ex("친구하고 영화를 봤어요.", "chin-gu-ha-go yeong-hwa-reul bwass-eo-yo.", "I watched a movie with a friend."),
        ),
        pt(
            "ko-negation-an", "안 + 동사 / -지 않다", "an + verb / -ji anta", "A1",
            "not (negation)",
            "안 + verb (short form); verb stem + 지 않다 (long form)",
            "Both forms mean 'do not'. 안 is common in speech: 안 먹어요. -지 않다 is slightly more formal and is also used with adjectives and long verbs: 가지 않아요. For 못 (cannot) see the separate entry.",
            listOf("negation", "verb"),
            ex("저는 고기를 안 먹어요.", "jeo-neun go-gi-reul an meog-eo-yo.", "I do not eat meat."),
            ex("오늘은 학교에 가지 않아요.", "o-neul-eun hag-gyo-e ga-ji an-a-yo.", "I am not going to school today."),
        ),
        pt(
            "ko-negation-mot", "못 + 동사 / -지 못하다", "mot + verb / -ji motada", "A1",
            "cannot / be unable to",
            "못 + verb (short form); verb stem + 지 못하다 (long form)",
            "못 expresses inability or impossibility rather than refusal: 수영을 못 해요 (I cannot swim). 안 would mean 'I choose not to'. 못 is also used before 하다: 못 해요.",
            listOf("negation", "ability"),
            ex("저는 수영을 못 해요.", "jeo-neun su-yeong-eul mot hae-yo.", "I cannot swim."),
            ex("어제 잠을 자지 못했어요.", "eo-je jam-eul ja-ji mot-haess-eo-yo.", "I could not sleep yesterday."),
        ),
        pt(
            "ko-exist-isseoyo", "있어요/없어요", "iss-eo-yo / eops-eo-yo", "A1",
            "there is / have vs there is not / do not have",
            "Noun + 이/가 있어요 (exists / have); Noun + 이/가 없어요 (does not exist / do not have)",
            "These two verbs cover both existence and possession: 시간이 있어요 (I have time), 근처에 편의점이 없어요 (there is no convenience store nearby). The subject takes 이/가, not 을/를.",
            listOf("verb", "existence", "possession"),
            ex("시간이 있어요?", "si-gan-i iss-eo-yo?", "Do you have time?"),
            ex("근처에 편의점이 없어요.", "geun-cheo-e pyeon-ui-jeom-i eops-eo-yo.", "There is no convenience store nearby."),
        ),
        pt(
            "ko-juseyo", "주세요", "juseyo", "A1",
            "please give me / please do (for me)",
            "Noun + 주세요; verb stem + 아/어 주세요",
            "주세요 is the polite request form of 주다: 물 한 잔 주세요 (one glass of water, please). With a verb it asks someone to do something for you: 천천히 말해 주세요.",
            listOf("request", "polite", "verb"),
            ex("물 한 잔 주세요.", "mul han jan ju-se-yo.", "One glass of water, please."),
            ex("천천히 말해 주세요.", "cheon-cheon-hi mal-hae ju-se-yo.", "Please speak slowly."),
        ),
        pt(
            "ko-polite-present-ayo", "-아요/어요/해요", "-a-yo / -eo-yo / hae-yo", "A1",
            "polite present tense (informal polite)",
            "Verb/adjective stem + 아요 after ㅏ/ㅗ, otherwise 어요; 하다 verbs become 해요",
            "This is the default polite ending for daily conversation. 좋다 becomes 좋아요, 먹다 becomes 먹어요, 공부하다 becomes 공부해요. It also works for future questions and gentle suggestions depending on intonation.",
            listOf("ending", "polite", "present"),
            ex("매일 한국어를 공부해요.", "mae-il hanguk-eo-reul gong-bu-hae-yo.", "I study Korean every day."),
            ex("지금 음악을 들어요.", "ji-geum eum-ag-eul deur-eo-yo.", "I am listening to music now."),
        ),
        pt(
            "ko-not-copula-anieyo", "이/가 아니에요", "i / ga a-ni-e-yo", "A1",
            "is not",
            "Noun + 이/가 아니에요",
            "The negative of 이에요/예요 is 이/가 아니에요: 선생님이 아니에요 (I am not a teacher). In casual speech 아니야 is common. Do not use 안 with nouns.",
            listOf("negation", "copula"),
            ex("저는 선생님이 아니에요.", "jeo-neun seon-saeng-nim-i a-ni-e-yo.", "I am not a teacher."),
            ex("이건 제 가방이 아니에요.", "i-geon je ga-bang-i a-ni-e-yo.", "This is not my bag."),
        ),
        pt(
            "ko-basic-connectors", "그리고 / 그래서 / 하지만", "geu-ri-go / geu-rae-seo / ha-ji-man", "A1",
            "and / so / but (linking sentences)",
            "Sentence. + 그리고/그래서/하지만 + Sentence.",
            "These adverbs link whole sentences rather than nouns. 그리고 adds information, 그래서 gives a result, and 하지만 introduces a contrast. In writing they are usually followed by a comma.",
            listOf("conjunction", "discourse"),
            ex("피곤해요. 그래서 일찍 자요.", "pi-gon-hae-yo. geu-rae-seo il-jjik ja-yo.", "I am tired. So I go to bed early."),
            ex("비싸요. 하지만 좋아요.", "bi-ssa-yo. ha-ji-man jo-a-yo.", "It is expensive. But I like it."),
        ),

        pt(
            "ko-past-asseoyo", "-았/었어요", "-ass/eoss-eoyo", "A2",
            "past tense (informal polite)",
            "Verb/adjective stem ending in ㅏ or ㅗ + 았어요; other vowels + 었어요; 하다 → 했어요",
            "Use this ending for actions and states that were completed in the past. Contracted forms are very common: 가다 becomes 갔어요, 오다 becomes 왔어요, 보다 becomes 봤어요, 하다 becomes 했어요, and 쓰다 becomes 썼어요. Drop 요 for casual speech: 먹었어. In the formal polite style it becomes 았/었습니다 (먹었습니다).",
            listOf("ending", "polite", "past", "tense"),
            ex("어제 친구를 만났어요.", "eo-je chin-gu-reul man-nass-eo-yo.", "I met a friend yesterday."),
            ex("지난 주말에 영화를 봤어요.", "ji-nan ju-ma-re yeong-hwa-reul bwass-eo-yo.", "I watched a movie last weekend."),
        ),
        pt(
            "ko-formal-polite-seumnida", "-습니다/ㅂ니다", "-seumnida / -mnida", "A2",
            "formal polite declarative ending (present)",
            "Stem ending in a consonant + 습니다; stem ending in a vowel + ㅂ니다; 하다 → 합니다; past + 았/었습니다; question + 습니까/ㅂ니까",
            "This is the neutral formal style used in announcements, news, interviews, service situations and much written Korean. After a noun, 입니다 is the copula 이다 and 아닙니다 is its negative. Compare the warmer everyday 아/어요 style: 공부해요 is friendly, while 공부합니다 is formal and self-introductions or presentations usually prefer it.",
            listOf("ending", "polite", "formal", "present"),
            ex("매일 한국어를 공부합니다.", "mae-il han-guk-eo-reul gong-bu-ham-ni-da.", "I study Korean every day."),
            ex("오늘 날씨가 좋습니다.", "o-neul nal-ssi-ga jo-seum-ni-da.", "The weather is nice today."),
            ex("신청하시겠습니까?", "sin-cheong-ha-si-get-seum-ni-kka?", "Would you like to apply?"),
        ),

        // ------------------------------------------------------------------ A2
        pt(
            "ko-go-sipda", "-고 싶다", "-go sipda", "A2",
            "want to (do something)",
            "Verb stem + 고 싶어요",
            "Attach 고 싶어요 to the verb stem: 가고 싶어요 (I want to go). For 'I want you to...' use the separate pattern -았/었으면 좋겠다 or 부탁하다; simply using -고 싶어요 with another subject can sound like the subject's own wish.",
            listOf("desire", "verb"),
            ex("한국에 가고 싶어요.", "han-gug-e ga-go si-peo-yo.", "I want to go to Korea."),
            ex("뭐 먹고 싶어요?", "mwo meog-go si-peo-yo?", "What do you want to eat?"),
        ),
        pt(
            "ko-go-itda", "-고 있다", "-go itda", "A2",
            "is doing (progressive / ongoing state)",
            "Verb stem + 고 있어요",
            "고 있어요 describes an action in progress: 지금 책을 읽고 있어요. With wear verbs like 입다, 쓰다, 신다 it often describes the resulting state: 모자를 쓰고 있어요 (is wearing a hat).",
            listOf("aspect", "progressive"),
            ex("지금 책을 읽고 있어요.", "ji-geum chae-geul ilg-go iss-eo-yo.", "I am reading a book now."),
            ex("비가 오고 있어요.", "bi-ga o-go iss-eo-yo.", "It is raining."),
        ),
        pt(
            "ko-future-lgeoyeyo", "-(으)ㄹ 거예요", "-(eu)l geoyeyo", "A2",
            "will / be going to / probably",
            "Verb stem ending in a vowel or ㄹ + ㄹ 거예요; other consonants + 을 거예요",
            "This form covers future plans and likely situations: 내일 친구를 만날 거예요 (I will meet a friend tomorrow). With adjectives it can make a guess: 맛있을 거예요 (it will probably be delicious).",
            listOf("future", "intention", "guess"),
            ex("내일 친구를 만날 거예요.", "nae-il chin-gu-reul man-nal geo-ye-yo.", "I will meet a friend tomorrow."),
            ex("주말에 뭐 할 거예요?", "ju-ma-re mwo hal geo-ye-yo?", "What are you going to do at the weekend?"),
        ),
        pt(
            "ko-l-su-itda", "-(으)ㄹ 수 있다/없다", "-(eu)l su itda / eopda", "A2",
            "can / cannot; be able or unable to",
            "Verb stem + (으)ㄹ 수 있어요 / (으)ㄹ 수 없어요",
            "This is the standard ability and possibility pattern: 한국어를 조금 말할 수 있어요. Use 수 없어요 for impossibility or inability. For learned skills, (으)ㄹ 줄 알다 is more specific.",
            listOf("ability", "possibility", "verb"),
            ex("한국어를 조금 말할 수 있어요.", "han-guk-eo-reul jo-geum mal-hal su iss-eo-yo.", "I can speak a little Korean."),
            ex("오늘은 갈 수 없어요.", "o-neul-eun gal su eops-eo-yo.", "I cannot go today."),
        ),
        pt(
            "ko-aseo-eoseo", "-아/어서", "-a/eo-seo", "A2",
            "because ... (reason); and then (sequence)",
            "Verb/adjective stem + 아서/어서; 하다 → 해서",
            "With a reason it means 'because': 배가 아파서 약을 먹었어요. It cannot be followed by an imperative or suggestion (use 으니까 for that). It also links closely connected actions in sequence: 역에 가서 표를 샀어요.",
            listOf("connector", "reason", "sequence"),
            ex("배가 아파서 약을 먹었어요.", "bae-ga a-pa-seo yag-eul meog-eoss-eo-yo.", "My stomach hurt, so I took medicine."),
            ex("역에 가서 표를 샀어요.", "yeog-e ga-seo pyo-reul sass-eo-yo.", "I went to the station and bought a ticket."),
        ),
        pt(
            "ko-unikka", "-(으)니까", "-(eu)nikka", "A2",
            "because / since (and therefore); after finding out",
            "Verb/adjective stem + 으니까 (consonant) or 니까 (vowel); past + 았/었으니까",
            "Unlike 아/어서, 으니까 can be followed by a request or suggestion: 비가 오니까 우산을 가져가세요. It also marks a discovery that leads to the next statement: 가 보니까 좋았어요.",
            listOf("connector", "reason"),
            ex("비가 오니까 우산을 가져가세요.", "bi-ga o-ni-kka u-san-eul ga-jyeo-ga-se-yo.", "It is raining, so please take an umbrella."),
            ex("맛있으니까 한번 드셔 보세요.", "ma-siss-eu-ni-kka han-beon deu-syeo bo-se-yo.", "It is delicious, so try it once."),
        ),
        pt(
            "ko-jiman", "-지만", "-jiman", "A2",
            "although / but",
            "Verb/adjective stem + 지만",
            "지만 joins two clauses that contrast: 이 식당은 비싸지만 맛있어요. It works with past tenses too: 어제는 피곤했지만 기분이 좋았어요. It is more compact than a separate 하지만 sentence.",
            listOf("connector", "contrast"),
            ex("이 식당은 비싸지만 맛있어요.", "i sig-dang-eun bi-ssa-ji-man ma-siss-eo-yo.", "This restaurant is expensive but delicious."),
            ex("어제는 피곤했지만 기분이 좋았어요.", "eo-je-neun pi-gon-haess-ji-man gi-bun-i jo-ass-eo-yo.", "Yesterday I was tired but in a good mood."),
        ),
        pt(
            "ko-go-naseo", "-고 나서", "-go naseo", "A2",
            "after doing (and then)",
            "Verb stem + 고 나서",
            "고 나서 stresses that the first action is completely finished before the second begins: 숙제를 하고 나서 게임을 했어요. 아/어서 can also show sequence, but 고 나서 makes the order clearer.",
            listOf("connector", "sequence", "time"),
            ex("숙제를 하고 나서 게임을 했어요.", "sug-je-reul ha-go na-seo ge-im-eul haess-eo-yo.", "After finishing my homework, I played a game."),
            ex("샤워하고 나서 아침을 먹어요.", "sya-wo-ha-go na-seo a-chim-eul meog-eo-yo.", "After showering, I eat breakfast."),
        ),
        pt(
            "ko-gi-jeone", "-기 전에", "-gi jeone", "A2",
            "before doing",
            "Verb stem + 기 전에",
            "The action before 전에 happens after the main clause: 자기 전에 이를 닦아요 (I brush my teeth before going to bed). The subjects of both clauses can differ: 제가 가기 전에 전화하세요.",
            listOf("connector", "time", "sequence"),
            ex("자기 전에 이를 닦아요.", "ja-gi jeon-e i-reul dak-a-yo.", "I brush my teeth before going to bed."),
            ex("출발하기 전에 전화하세요.", "chul-bal-ha-gi jeon-e jeon-hwa-ha-se-yo.", "Please call before departing."),
        ),
        pt(
            "ko-myeon", "-(으)면", "-(eu)myeon", "A2",
            "if / when (condition)",
            "Verb/adjective stem + 으면 (consonant) or 면 (vowel); past + 았/었으면",
            "This is the basic conditional: 시간이 있으면 같이 가요. With adjectives and verbs it can mean 'when' in general conditions: 봄이 오면 꽃이 펴요. For 'if I had...' use 았/었으면 좋겠다 or 았/었더라면.",
            listOf("conditional", "connector"),
            ex("시간이 있으면 같이 가요.", "si-gan-i iss-eu-myeon gat-i ga-yo.", "If you have time, let's go together."),
            ex("봄이 오면 꽃이 펴요.", "bom-i o-myeon kkoch-i pyeo-yo.", "When spring comes, flowers bloom."),
        ),
        pt(
            "ko-ah-eo-boda", "-아/어 보다", "-a/eo boda", "A2",
            "try doing (experience something)",
            "Verb stem + 아/어 보세요 / 아/어 봤어요",
            "This pattern is used for trying an action or having the experience of doing it: 먹어 봤어요? (Have you tried eating it?), 입어 보세요 (try it on). The past form 봤어요 often just asks about experience.",
            listOf("experience", "try", "verb"),
            ex("한국 음식을 먹어 봤어요?", "han-guk eum-sig-eul meog-eo bwa-ss-eo-yo?", "Have you tried Korean food?"),
            ex("이 옷을 입어 보세요.", "i o-seul ib-eo bo-se-yo.", "Try on these clothes."),
        ),
        pt(
            "ko-aya-hada", "-아/어야 하다/되다", "-a/eo-ya hada / doeda", "A2",
            "must / have to",
            "Verb stem + 아/어야 해요 or 아/어야 돼요",
            "Both forms express obligation; 해요 and 돼요 are interchangeable in most speech: 지금 출발해야 해요. The negative form is -지 않아도 돼요 (do not have to).",
            listOf("obligation", "modal", "verb"),
            ex("지금 출발해야 해요.", "ji-geum chul-bal-hae-ya hae-yo.", "I have to leave now."),
            ex("약을 먹어야 돼요.", "yag-eul meog-eo-ya dwae-yo.", "You have to take medicine."),
        ),
        pt(
            "ko-ji-maseyo", "-지 마세요", "-ji maseyo", "A2",
            "do not ... (polite negative command)",
            "Verb stem + 지 마세요; casual + 지 마",
            "Use 지 마세요 for a polite prohibition: 여기에서 사진을 찍지 마세요. In close relationships, 지 마 is casual. It attaches to the plain stem, not to the 아/어요 form.",
            listOf("imperative", "negative", "polite"),
            ex("여기에서 사진을 찍지 마세요.", "yeo-gi-e-seo sa-jin-eul jjig-ji ma-se-yo.", "Please do not take photos here."),
            ex("걱정하지 마세요.", "geog-jeong-ha-ji ma-se-yo.", "Do not worry."),
        ),
        pt(
            "ko-euseyo", "-(으)세요", "-(eu)seyo", "A2",
            "please do (polite imperative)",
            "Verb stem ending in vowel or ㄹ + 세요; other consonants + 으세요",
            "This is the standard polite command or request: 앉으세요 (please sit), 천천히 드세요 (please eat slowly). It can also be a polite question with rising intonation: 어디 가세요? (where are you going?).",
            listOf("imperative", "polite"),
            ex("앉으세요.", "an-jeu-se-yo.", "Please sit down."),
            ex("천천히 드세요.", "cheon-cheon-hi deu-se-yo.", "Please eat slowly."),
        ),
        pt(
            "ko-gesseoyo", "-겠어요", "-gesseoyo", "A2",
            "will / intend to (polite); must be / probably (guess)",
            "Verb stem + 겠어요",
            "겠어요 expresses a firm intention or offer (제가 하겠어요) and, with adjectives, a guess based on evidence (맛있겠어요! That looks delicious!). It is common in announcements and service speech: 도와드리겠습니다.",
            listOf("future", "intention", "guess"),
            ex("제가 하겠어요.", "je-ga ha-gess-eo-yo.", "I will do it."),
            ex("맛있겠어요!", "ma-siss-get-eo-yo!", "That looks delicious!"),
        ),

        // ------------------------------------------------------------------ B1
        pt(
            "ko-neun-geot", "-는 것", "-neun geot", "B1",
            "doing (noun form of a verb); the fact that",
            "Verb stem + 는 것 / 는 것을 / 는 것이",
            "는 것 turns a verb into a noun phrase: 운동하는 것을 좋아해요 (I like exercising). In speech 것 is often shortened to 거: 운동하는 거 좋아해요. With adjectives use -(으)ㄴ 것.",
            listOf("nominalizer", "verb", "noun-clause"),
            ex("운동하는 것을 좋아해요.", "un-dong-ha-neun geos-eul jo-a-hae-yo.", "I like exercising."),
            ex("비 오는 것은 괜찮아요?", "bi o-neun geos-eun gwaen-chan-a-yo?", "Is it okay if it rains?"),
        ),
        pt(
            "ko-gi", "-기", "-gi", "B1",
            "doing (short noun form, often before adjectives or 하다)",
            "Verb stem + 기",
            "기 is a compact nominalizer used before easy/hard/good verbs: 일찍 일어나기 어려워요 (it is hard to wake up early). It is also the base of -기로 하다, -기 전에 and -기 시작하다.",
            listOf("nominalizer", "verb"),
            ex("일찍 일어나기 어려워요.", "il-jjik i-reo-na-gi eo-ryeo-wo-yo.", "It is hard to wake up early."),
            ex("담배를 끊기가 힘들어요.", "dam-bae-reul kkeun-gi-ga him-deu-reo-yo.", "Quitting smoking is difficult."),
        ),
        pt(
            "ko-ajida", "-아/어지다", "-a/eo-jida", "B1",
            "become (change of state)",
            "Adjective stem + 아/어지다; 하다 → 해지다",
            "This pattern changes an adjective into a 'become' verb: 날씨가 따뜻해졌어요 (the weather has become warm), 재미있어졌어요 (became interesting). It also makes a passive verb from some transitive verbs: 고쳐지다 (get fixed).",
            listOf("change", "verb", "adjective"),
            ex("날씨가 따뜻해졌어요.", "nal-ssi-ga tta-tteut-hae-jyeoss-eo-yo.", "The weather has become warm."),
            ex("한국어가 재미있어졌어요.", "han-guk-eo-ga jae-mi-iss-eo-jyeoss-eo-yo.", "Korean has become interesting."),
        ),
        pt(
            "ko-ge-doeda", "-게 되다", "-ge doeda", "B1",
            "come to do / end up doing (change of circumstances)",
            "Verb stem + 게 되다 / 게 됐다",
            "게 되다 stresses that circumstances or an outside event led to a result: 서울에 살게 되었어요 (I came to live in Seoul). It softens direct statements of decision compared with -기로 하다 or ㄹ 거예요.",
            listOf("change", "circumstance", "verb"),
            ex("서울에 살게 되었어요.", "seo-ul-e sal-ge doe-eoss-eo-yo.", "I came to live in Seoul."),
            ex("그 사람을 다시 만나게 됐어요.", "geu sa-ram-eul da-si man-na-ge dwae-eoss-eo-yo.", "I ended up meeting that person again."),
        ),
        pt(
            "ko-dorok", "-도록", "-dorok", "B1",
            "so that / in order to; until (a limit)",
            "Verb stem + 도록",
            "도록 expresses purpose or a result to be achieved: 늦지 않도록 서두르세요 (hurry so you are not late). It is also used with time or degree: 밤새도록 (all night long), 보이도록 (so that it is visible).",
            listOf("purpose", "connector", "limit"),
            ex("늦지 않도록 서두르세요.", "neut-ji an-do-rog seo-du-reu-se-yo.", "Please hurry so you are not late."),
            ex("앉을 수 있도록 자리를 비켜 주세요.", "an-jeul su iss-do-rog ja-ri-reul bi-kkyeo ju-se-yo.", "Please move over so I can sit."),
        ),
        pt(
            "ko-neunde", "-는데/은데", "-neunde / eunde", "B1",
            "background info: ... and / but / while (setting the scene)",
            "Verb stem + 는데; adjective stem + 은데/ㄴ데; 이다 → 인데; past + 았/었는데",
            "는데/은데 conveniently provides background information or mild contrast before the main point: 비가 오는데 우산이 없어요 (it is raining, but I have no umbrella). It is softer than 지만 and very common in storytelling.",
            listOf("connector", "background", "contrast"),
            ex("비가 오는데 우산이 없어요.", "bi-ga o-neun-de u-san-i eops-eo-yo.", "It is raining, but I do not have an umbrella."),
            ex("이 식당은 가까운데 인기가 많아요.", "i sig-dang-eun ga-kka-un-de in-gi-ga man-a-yo.", "This restaurant is close and very popular."),
        ),
        pt(
            "ko-ryeogo", "-(으)려고", "-(eu)ryeogo", "B1",
            "intending to / in order to",
            "Verb stem + 으려고 (consonant) or 려고 (vowel); ㄹ stems use 려고",
            "This expresses the speaker's intention or purpose: 책을 사려고 서점에 갔어요. The two clauses should share one subject. For a question about someone else's intention use -려고 해요? (what are you planning to do?).",
            listOf("purpose", "intention", "connector"),
            ex("책을 사려고 서점에 갔어요.", "chae-geul sa-ryeo-go seo-jeom-e gass-eo-yo.", "I went to the bookstore to buy a book."),
            ex("뭐 하려고 그래요?", "mwo ha-ryeo-go geu-rae-yo?", "What are you planning to do?"),
        ),
        pt(
            "ko-giro-hada", "-기로 하다", "-giro hada", "B1",
            "decide to / agree to",
            "Verb stem + 기로 했어요",
            "기로 했다 reports a decision or an agreement between people: 주말에 만나기로 했어요 (we agreed to meet at the weekend). To soften a decision in the moment, use -(으)ㄹ게요.",
            listOf("decision", "plan", "verb"),
            ex("주말에 만나기로 했어요.", "ju-ma-re man-na-gi-ro haess-eo-yo.", "We decided to meet at the weekend."),
            ex("매일 운동하기로 했어요.", "mae-il un-dong-ha-gi-ro haess-eo-yo.", "I decided to exercise every day."),
        ),
        pt(
            "ko-lgeyo", "-(으)ㄹ게요", "-lgeyo", "B1",
            "I will ... (promise or offer to the listener)",
            "Verb stem + (으)ㄹ게요",
            "This future form is tied to the listener's expectations or a promise: 제가 전화할게요 (I'll call you), 내일 다시 올게요. It cannot be used for a third-person narration; use -(으)ㄹ 거예요 there.",
            listOf("future", "promise", "polite"),
            ex("제가 전화할게요.", "je-ga jeon-hwa-hal-ge-yo.", "I will call you."),
            ex("내일 다시 올게요.", "nae-il da-si ol-ge-yo.", "I will come again tomorrow."),
        ),
        pt(
            "ko-lkkaoyo", "-(으)ㄹ까요", "-(eu)lkkaoyo", "B1",
            "shall we ...? / should I ...? / I wonder if ...",
            "Verb stem + (으)ㄹ까요",
            "This ending asks for a suggestion, the listener's opinion or a guess: 같이 점심 먹을까요? (shall we have lunch together?), 창문을 닫을까요? (shall I close the window?). With adjectives it can express wondering: 비쌀까요?",
            listOf("question", "suggestion", "guess"),
            ex("같이 점심 먹을까요?", "gat-i jeom-sim meog-eul-kka-yo?", "Shall we have lunch together?"),
            ex("창문을 닫을까요?", "chang-mun-eul dad-eul-kka-yo?", "Shall I close the window?"),
        ),
        pt(
            "ko-ado-eodo", "-아/어도", "-a/eo-do", "B1",
            "even if / although (allowing a possibility)",
            "Verb/adjective stem + 아/어도",
            "This means 'even if' or 'even though': 아파도 학교에 갔어요 (even though I was sick, I went to school). With nouns use 이라도/여도, and with past situations use 았/었어도.",
            listOf("concession", "connector"),
            ex("아파도 학교에 갔어요.", "a-pa-do hag-gyo-e gass-eo-yo.", "Even though I was sick, I went to school."),
            ex("바빠도 연락하세요.", "ba-ppa-do yeon-rak-ha-se-yo.", "Even if you are busy, keep in touch."),
        ),
        pt(
            "ko-neun-dongan", "-는 동안", "-neun dongan", "B1",
            "while / during (two actions happening together)",
            "Verb stem + 는 동안; noun + 동안",
            "동안 marks a period, and with a verb it shows one action continuing while another happens: 제가 요리하는 동안 설거지를 해 주세요. With nouns it simply means 'during': 방학 동안 (during vacation).",
            listOf("time", "while", "connector"),
            ex("제가 요리하는 동안 설거지를 해 주세요.", "je-ga yo-ri-ha-neun dong-an seol-geo-ji-reul hae ju-se-yo.", "Please wash the dishes while I cook."),
            ex("여행하는 동안 사진을 많이 찍었어요.", "yeo-haeng-ha-neun dong-an sa-jin-eul man-i jjig-eoss-eo-yo.", "I took many photos while travelling."),
        ),
        pt(
            "ko-jamaja", "-자마자", "-jamaja", "B1",
            "as soon as",
            "Verb stem + 자마자",
            "자마자 links two actions that happen immediately one after the other: 집에 도착하자마자 잤어요 (I fell asleep as soon as I got home). Past tense is only marked on the final verb.",
            listOf("time", "sequence", "connector"),
            ex("집에 도착하자마자 잤어요.", "jib-e do-chak-ha-ja-ma-ja jass-eo-yo.", "I slept as soon as I got home."),
            ex("수업이 끝나자마자 전화했어요.", "su-eob-i kkeut-na-ja-ma-ja jeon-hwa-haess-eo-yo.", "I called as soon as class ended."),
        ),
        pt(
            "ko-eun-jeogi-itda", "-(으)ㄴ 적이 있다", "-(eu)n jeogi itda", "B1",
            "have done before (experience)",
            "Verb stem + (으)ㄴ 적이 있어요 / 없어요",
            "This pattern asks or states whether an experience has happened at least once: 제주도에 가 본 적이 있어요 (I have been to Jeju). It often pairs with -아/어 보다. Use it with the subject 이/가.",
            listOf("experience", "past", "verb"),
            ex("제주도에 가 본 적이 있어요.", "je-ju-do-e ga bon jeog-i iss-eo-yo.", "I have been to Jeju before."),
            ex("그 영화를 본 적이 있어요.", "geu yeong-hwa-reul bon jeog-i iss-eo-yo.", "I have seen that movie before."),
        ),
        pt(
            "ko-noun-modifier", "-(으)ㄴ/는/(으)ㄹ + 명사", "-(eu)n / neun / (eu)l + noun", "B1",
            "noun-modifying forms: past / present / future descriptions",
            "Verb stem + 은/ㄴ (completed/past); + 는 (present/ongoing); + 을/ㄹ (future/possible); adjective + 은/ㄴ",
            "Korean puts descriptions before the noun. 어제 만난 사람 (the person I met yesterday), 지금 읽는 책 (the book I am reading now), 내일 할 일 (things to do tomorrow). The form changes with tense and with whether the word is a verb or an adjective.",
            listOf("modifier", "relative-clause", "tense"),
            ex("어제 만난 사람은 제 친구예요.", "eo-je man-nan sa-ram-eun je chin-gu-ye-yo.", "The person I met yesterday is my friend."),
            ex("지금 읽는 책이 재미있어요.", "ji-geum ilg-neun chae-gi jae-mi-iss-eo-yo.", "The book I am reading now is interesting."),
            ex("내일 할 일이 많아요.", "nae-il hal il-i man-a-yo.", "I have a lot of things to do tomorrow."),
        ),

        pt(
            "ko-honorific-si", "-(으)시-", "-(eu)si-", "B1",
            "honorific marker for the subject of the sentence",
            "Verb/adjective stem ending in a vowel or ㄹ + 시; other consonants + 으시; before 아/어요 → (으)세요; past → (으)셨어요; honored subject + 께서",
            "Attach (으)시 to the verb or adjective whose subject is someone you respect, such as a teacher, grandparent, customer or stranger. Use 께서 instead of 이/가 to mark that subject. Do not use it for yourself or for your own actions. Everyday examples include 선생님께서 오세요, 할아버지께서 신문을 읽으세요 and the set expressions 드시다, 주무시다 and 계시다.",
            listOf("honorific", "politeness", "verb", "subject"),
            ex("선생님께서 오세요.", "seon-saeng-nim-kke-seo o-se-yo.", "The teacher is coming."),
            ex("할아버지께서 신문을 읽으세요.", "hal-a-beo-ji-kke-seo sin-mun-eul ilg-eu-se-yo.", "Grandfather reads the newspaper."),
        ),

        // ------------------------------------------------------------------ B2
        pt(
            "ko-gi-mareunida", "-기 마련이다", "-gi mareunida", "B2",
            "it is natural / bound to happen",
            "Verb/adjective stem + 기 마련이다",
            "This expresses a general truth or an inevitable outcome: 사람은 실수하기 마련이에요 (people are bound to make mistakes). It is often used in explanations and advice, not for a single personal event.",
            listOf("inevitability", "general-truth", "formal"),
            ex("사람은 실수하기 마련이에요.", "sa-ram-eun sil-su-ha-gi ma-reun-i-e-yo.", "People are bound to make mistakes."),
            ex("노력하면 좋은 결과가 나오기 마련이에요.", "no-ryeok-ha-myeon jo-eun gyeol-gwa-ga na-o-gi ma-reun-i-e-yo.", "If you make an effort, good results naturally follow."),
        ),
        pt(
            "ko-l-subakke-eopda", "-(으)ㄹ 수밖에 없다", "-(eu)l subakke eopda", "B2",
            "have no choice but to / cannot help but",
            "Verb stem + (으)ㄹ 수밖에 없어요",
            "This states that circumstances leave only one option: 기차를 놓쳐서 택시를 탈 수밖에 없었어요. It is stronger than -아/어야 하다 because it emphasizes there is no alternative.",
            listOf("obligation", "no-choice", "modal"),
            ex("기차를 놓쳐서 택시를 탈 수밖에 없었어요.", "gi-cha-reul mot-chyeo-seo taek-si-reul tal su-bak-ke eops-eoss-eo-yo.", "I missed the train, so I had no choice but to take a taxi."),
            ex("이제 포기할 수밖에 없어요.", "i-je po-gi-hal su-bak-ke eops-eo-yo.", "Now there is no choice but to give up."),
        ),
        pt(
            "ko-neun-semida", "-는 셈이다", "-neun semida", "B2",
            "it amounts to / it is effectively the case that",
            "Verb stem + 는 셈이다; noun + 인 셈이다; adjective + 은/ㄴ 셈이다",
            "This summarizes a situation as effectively equivalent to something else: 오늘 열 시간을 일했으니 거의 밤새운 셈이에요 (having worked ten hours today, it amounts to staying up all night). It is used in reasoning and conclusions.",
            listOf("conclusion", "effectively", "formal"),
            ex("오늘 열 시간을 일했으니 거의 밤새운 셈이에요.", "o-neul yeol si-gan-eul il-haess-eu-ni geo-ui bam-sae-un sem-i-e-yo.", "Having worked ten hours today, it is practically like staying up all night."),
            ex("그건 거의 포기한 셈이에요.", "geu-geon geo-ui po-gi-han sem-i-e-yo.", "That is effectively the same as giving up."),
        ),
        pt(
            "ko-l-ppunman-anira", "-(으)ㄹ 뿐만 아니라", "-(eu)l ppunman anira", "B2",
            "not only ... but also",
            "Verb/adjective stem + (으)ㄹ 뿐만 아니라; noun + 뿐만 아니라",
            "This adds a second, often stronger point: 그 식당은 맛있을 뿐만 아니라 값도 싸요 (not only is it delicious, it is cheap). The clause after it usually carries 도 or another additive marker.",
            listOf("addition", "connector", "formal"),
            ex("그 식당은 맛있을 뿐만 아니라 값도 싸요.", "geu sig-dang-eun ma-siss-eul ppun-man a-ni-ra gap-do ssa-yo.", "That restaurant is not only delicious but also cheap."),
            ex("한국어를 잘할 뿐만 아니라 일본어도 해요.", "han-guk-eo-reul jal-hal ppun-man a-ni-ra il-bon-eo-do hae-yo.", "Not only is he good at Korean, he also speaks Japanese."),
        ),
        pt(
            "ko-deorado", "-더라도", "-deorado", "B2",
            "even if / no matter how (hypothetical concession)",
            "Verb/adjective stem + 더라도; past + 았/었더라도",
            "This is a stronger, more hypothetical 'even if' than 아/어도: 아무리 바쁘더라도 식사는 꼭 하세요. It often pairs with 아무리, 아무리 ...더라도, or 얼마나 ...더라도.",
            listOf("concession", "hypothetical", "connector"),
            ex("아무리 바쁘더라도 식사는 꼭 하세요.", "a-mu-ri ba-ppeu-deo-ra-do sig-sa-neun kkok ha-se-yo.", "No matter how busy you are, make sure to eat."),
            ex("실패하더라도 다시 도전할 거예요.", "sil-pae-ha-deo-ra-do da-si do-jeon-hal geo-ye-yo.", "Even if I fail, I will try again."),
        ),
        pt(
            "ko-assdeoramyeon", "-았/었더라면", "-ass/eotdeoramyeon", "B2",
            "if I had ... (past counterfactual with regret)",
            "Verb stem + 았/었더라면 + 았/었을 거예요 / 았/었을 텐데",
            "This looks back at an unreal past possibility and often hints at regret: 일찍 출발했더라면 기차를 탔을 거예요. The following clause is usually hypothetical (았/었을 거예요/텐데) and does not happen in reality.",
            listOf("conditional", "past", "regret"),
            ex("일찍 출발했더라면 기차를 탔을 거예요.", "il-jjik chul-bal-haess-deo-ra-myeon gi-cha-reul tass-eul geo-ye-yo.", "If I had left early, I would have caught the train."),
            ex("돈을 더 모았더라면 여행을 갔을 텐데.", "do-neul deo mo-ass-deo-ra-myeon yeo-haeng-eul gass-eul ten-de.", "If I had saved more money, I would have gone travelling."),
        ),
        pt(
            "ko-gi-sipsangida", "-기 십상이다", "-gi sipsangida", "B2",
            "be very likely to (usually something undesirable)",
            "Verb stem + 기 십상이에요",
            "This warns that a bad result is very easy to happen: 길이 미끄러워서 넘어지기 십상이에요 (the road is slippery, so it is easy to fall). It is mostly used for negative outcomes.",
            listOf("likelihood", "warning", "formal"),
            ex("길이 미끄러워서 넘어지기 십상이에요.", "gil-i mi-kkeu-reo-wo-seo neo-meo-ji-gi sip-sang-i-e-yo.", "The road is slippery, so it is very easy to fall."),
            ex("급하게 먹으면 체하기 십상이에요.", "geup-ha-ge meog-eu-myeon che-ha-gi sip-sang-i-e-yo.", "If you eat too quickly, you are very likely to get an upset stomach."),
        ),
        pt(
            "ko-neun-han", "-는 한", "-neun han", "B2",
            "as long as (a condition holds)",
            "Verb stem + 는 한; noun + 인 한",
            "This sets a continuing condition: 살아 있는 한 포기하지 않을 거예요 (as long as I am alive, I will not give up). It is formal and common in promises, speeches and writing.",
            listOf("condition", "formal", "connector"),
            ex("살아 있는 한 포기하지 않을 거예요.", "sa-ra iss-neun han po-gi-ha-ji an-eul geo-ye-yo.", "As long as I am alive, I will not give up."),
            ex("시간이 허락하는 한 도와드릴게요.", "si-gan-i heo-rak-ha-neun han do-wa-deu-ril-ge-yo.", "As long as time allows, I will help you."),
        ),
        pt(
            "ko-l-riga-eopda", "-(으)ㄹ 리가 없다", "-(eu)l riga eopda", "B2",
            "there is no way that / it is impossible that",
            "Verb/adjective stem + (으)ㄹ 리가 없어요",
            "This rejects a possibility strongly: 그렇게 성실한 사람이 약속을 잊을 리가 없어요 (there is no way such a diligent person would forget the appointment). The opposite -(으)ㄹ 리가 있다 is much rarer.",
            listOf("impossibility", "guess", "modal"),
            ex("그렇게 성실한 사람이 약속을 잊을 리가 없어요.", "geu-reo-ke seong-sil-han sa-ram-i yak-sog-eul ij-eul ri-ga eops-eo-yo.", "There is no way such a diligent person would forget an appointment."),
            ex("이렇게 쉬운 문제가 틀릴 리가 없어요.", "i-reo-ke swi-un mun-je-ga teul-ril ri-ga eops-eo-yo.", "There is no way I would get such an easy problem wrong."),
        ),
        pt(
            "ko-eoss-eoya-haenneunde", "-았/었어야 했는데", "-ass/eosseoya haenneunde", "B2",
            "should have ... (but did not, with regret)",
            "Verb stem + 았/었어야 했는데(요)",
            "This expresses regret about something not done in the past: 어제 일찍 잤어야 했는데 늦게 잤어요 (I should have gone to bed early yesterday, but I stayed up late). The 했는데 ending adds the 'but...' nuance.",
            listOf("regret", "past", "obligation"),
            ex("어제 일찍 잤어야 했는데 늦게 잤어요.", "eo-je il-jjik jass-eo-ya haen-neun-de neut-ge jass-eo-yo.", "I should have gone to bed early yesterday, but I went to bed late."),
            ex("우산을 가져왔어야 했는데 비가 오네요.", "u-san-eul ga-jyeo-wass-eo-ya haen-neun-de bi-ga o-ne-yo.", "I should have brought an umbrella, and now it is raining."),
        ),
        pt(
            "ko-go-malda", "-고 말다", "-go malda", "B2",
            "end up doing (something unintended or unwanted)",
            "Verb stem + 고 말았어요 / 고 말 거예요",
            "This shows that something happened despite the speaker's wishes: 버스를 놓치고 말았어요 (I ended up missing the bus). It is often used with a regretful or surprising result.",
            listOf("result", "unintended", "past"),
            ex("버스를 놓치고 말았어요.", "beo-seu-reul mot-chi-go ma-rass-eo-yo.", "I ended up missing the bus."),
            ex("결국 그를 다시 만나고 말았어요.", "gyeol-guk geu-reul da-si man-na-go ma-rass-eo-yo.", "In the end I ended up meeting him again."),
        ),
        pt(
            "ko-neun-barame", "-는 바람에", "-neun barame", "B2",
            "because of (an unexpected event that caused a result)",
            "Verb stem + 는 바람에",
            "바람에 links an unintended cause to its result: 갑자기 비가 오는 바람에 옷이 젖었어요 (because it suddenly rained, my clothes got wet). The second clause is usually a negative or unexpected consequence.",
            listOf("reason", "unexpected", "connector"),
            ex("갑자기 비가 오는 바람에 옷이 젖었어요.", "gap-ja-gi bi-ga o-neun ba-ram-e o-seul jeoj-eoss-eo-yo.", "Because it suddenly rained, my clothes got wet."),
            ex("버스를 놓치는 바람에 지각했어요.", "beo-seu-reul no-chi-neun ba-ram-e ji-gak-haess-eo-yo.", "Because I missed the bus, I was late."),
        ),
    )

    fun all(): List<GrammarPoint> = ENTRIES.map { it.toPoint() }

    /** Letters and digits only: drops spaces, hyphens, slashes and grammar
     *  brackets so "고 싶다", "-고싶다", "고싶다" and "(으)ㄹ게요"/"을게요"
     *  compare cleanly against the stored pattern and romanization. */
    private fun compact(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            if (ch.isLetterOrDigit()) sb.append(ch)
        }
        return sb.toString()
    }

    /** Compact query spellings, including surface spellings of (으)ㄹ
     *  patterns (을게요 → ㄹ게요) and an 으-less form. */
    private fun queryVariants(text: String): Set<String> {
        val base = compact(text)
        val out = LinkedHashSet<String>()
        if (base.isEmpty()) return out
        out.add(base)
        val spellings = listOf(
            "을게요" to "ㄹ게요", "을래요" to "ㄹ래요", "을까요" to "ㄹ까요",
            "을게" to "ㄹ게", "을래" to "ㄹ래", "을까" to "ㄹ까",
            "을거예요" to "ㄹ거예요", "을거야" to "ㄹ거야", "을때" to "ㄹ때",
            "을수" to "ㄹ수", "을줄" to "ㄹ줄", "을뿐" to "ㄹ뿐",
            "을리가" to "ㄹ리가", "을수밖에" to "ㄹ수밖에",
        )
        for ((from, to) in spellings) {
            if (base.endsWith(from)) out.add(base.removeSuffix(from) + to)
        }
        if (base.contains('으')) out.add(base.replace("으", ""))
        return out
    }

    /** Non-empty alternatives of a slash-separated query ("아/어요" →
     *  [아, 어요]) when every part appears in the pattern. */
    private fun slashMatches(query: String, targetCompact: String): Boolean {
        if (!query.contains('/')) return false
        val parts = query.split('/').map { compact(it) }.filter { it.isNotEmpty() }
        return parts.size >= 2 && parts.all { targetCompact.contains(it) }
    }

    /** Search the Korean grammar guide by pattern, romanization, meaning, formation, notes or tags. */
    fun search(
        query: String,
        level: String? = null,
        limit: Int = 200,
    ): List<GrammarPoint> {
        val lvl = level?.takeIf { it in LEVELS }
        val pool = if (lvl == null) ENTRIES else ENTRIES.filter { it.level == lvl }
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return pool.take(limit).map { it.toPoint() }
        val variants = queryVariants(q)
        return pool.mapNotNull { entry ->
            var score = 0
            val pattern = entry.pattern.lowercase(Locale.ROOT)
            val romaja = entry.romaja.lowercase(Locale.ROOT)
            val patternCompact = compact(pattern)
            val romajaCompact = compact(romaja)
            val meaning = entry.meaning.lowercase(Locale.ROOT)
            val formation = entry.formation.lowercase(Locale.ROOT)
            val notes = entry.notes.lowercase(Locale.ROOT)
            if (pattern == q || romaja == q ||
                patternCompact in variants || romajaCompact in variants
            ) {
                score += 200
            } else if (variants.any { patternCompact.startsWith(it) || romajaCompact.startsWith(it) }) {
                score += 100
            } else if (variants.any { patternCompact.contains(it) || romajaCompact.contains(it) }) {
                score += 60
            }
            // "아/어요" means either 아요 or 어요: accept a pattern that
            // contains every slash-separated alternative even though the
            // pattern writes each full form ("-아요/어요/해요").
            if (score < 150 && slashMatches(q, patternCompact)) score = 150
            if (meaning.contains(q)) score += 40
            if (formation.contains(q)) score += 25
            if (notes.contains(q)) score += 15
            if (entry.tags.any { it.contains(q) }) score += 14
            if (entry.examples.any {
                    it.ko.lowercase(Locale.ROOT).contains(q) ||
                        it.romaja.lowercase(Locale.ROOT).contains(q) ||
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
        ).take(limit).map { it.first.toPoint() }
    }

    private fun Entry.toPoint(): GrammarPoint = GrammarPoint(
        id = id,
        pattern = pattern,
        reading = "",
        romaji = romaja,
        level = level,
        meaning = meaning,
        formation = formation,
        notes = notes,
        examples = examples.map {
            GrammarExample(
                ja = it.ko,
                furigana = "",
                en = it.en,
                pinyin = it.romaja,
            )
        },
        tags = tags,
        language = LANGUAGE,
        anchor = "",
        langTag = "ko",
    )
}
