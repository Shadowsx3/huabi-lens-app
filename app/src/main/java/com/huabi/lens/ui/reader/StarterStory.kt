package com.huabi.lens.ui.reader

import android.content.Context
import com.huabi.lens.Prefs
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.reader.BookMeta
import com.huabi.lens.reader.ReaderLibrary
import java.io.File

/**
 * Original bundled starter stories for the reading library.
 *
 * A new library is empty until the learner imports a book. "Try a sample
 * story" writes one short original story in the language they are studying
 * into the library, then opens it in the reader so tap-to-look-up, furigana /
 * readings, grading and read-aloud can be tried immediately. The stories are
 * written for this project (no third-party text) and are copied as ordinary
 * plain-text books, so the learner can remove them like any import.
 */
object StarterStory {

    data class Sample(val title: String, val language: String, val text: String)

    private val JAPANESE = Sample(
        title = "雨の日の喫茶店",
        language = "ja",
        text = """
            雨の日の喫茶店

            土曜日の午後、私は小さな喫茶店に入りました。
            外は強い雨で、通りの音が少し静かに聞こえました。
            店の中は暖かくて、コーヒーのいい匂いがしました。

            「いらっしゃいませ。窓側の席が空いていますよ」
            店員さんが笑って言いました。
            私は窓の近くに座って、温かいコーヒーを注文しました。

            隣の席には、学生らしい男の子が一人で本を読んでいました。
            彼はときどき窓の外を見て、それからまた本に戻りました。
            私もかばんから日本語の本を出して、ゆっくり読み始めました。

            しばらくすると、雨が少し弱くなりました。
            光が雲の間から見えて、店の中が明るくなりました。
            「雨が止みそうですね」と私は店員さんに言いました。
            「そうですね。でも、ゆっくりしていってください」と店員さんは答えました。

            私はコーヒーをもう一口飲んで、本の続きを読みました。
            静かな午後は、あっという間に過ぎていきました。
        """.trimIndent(),
    )

    private val KOREAN = Sample(
        title = "비 오는 날의 카페",
        language = "ko",
        text = """
            비 오는 날의 카페

            토요일 오후에 작은 카페에 들어갔어요.
            밖에는 비가 많이 와서 거리 소리가 조금 조용하게 들렸어요.
            카페 안은 따뜻했고, 커피 향기가 좋았어요.

            "어서 오세요. 창가 자리가 비어 있어요."
            직원이 웃으면서 말했어요.
            저는 창가에 앉아서 따뜻한 커피를 주문했어요.

            옆자리에는 학생처럼 보이는 남자가 혼자 책을 읽고 있었어요.
            그는 가끔 창밖을 보고, 다시 책으로 돌아갔어요.
            저도 가방에서 한국어 책을 꺼내서 천천히 읽기 시작했어요.

            잠시 후 비가 조금 약해졌어요.
            구름 사이로 빛이 들어와서 카페 안이 밝아졌어요.
            "비가 곧 그칠 것 같아요." 제가 직원에게 말했어요.
            "그래요? 그래도 천천히 계세요." 직원이 대답했어요.

            저는 커피를 한 모금 더 마시고 책을 계속 읽었어요.
            조용한 오후는 금방 지나갔어요.
        """.trimIndent(),
    )

    private val THAI = Sample(
        title = "ร้านกาแฟในวันฝนตก",
        language = "th",
        text = """
            ร้านกาแฟในวันฝนตก

            บ่ายวันเสาร์ ฉันเดินเข้าไปในร้านกาแฟเล็กๆ แห่งหนึ่ง.
            ข้างนอกฝนตกหนัก เสียงบนถนนจึงฟังดูเงียบกว่าปกติ.
            ในร้านอบอุ่นและมีกลิ่นหอมของกาแฟ.

            “ยินดีต้อนรับค่ะ โต๊ะริมหน้าต่างยังว่างอยู่.”
            พนักงานยิ้มแล้วพูด.
            ฉันนั่งลงใกล้หน้าต่างและสั่งกาแฟร้อนหนึ่งแก้ว.

            โต๊ะข้างๆ มีนักเรียนชายคนหนึ่งกำลังอ่านหนังสืออยู่คนเดียว.
            เขามองออกไปนอกหน้าต่างเป็นบางครั้ง แล้วก็กลับไปที่หนังสือ.
            ฉันหยิบหนังสือภาษาไทยออกมาจากกระเป๋าแล้วเริ่มอ่านช้าๆ.

            ผ่านไปสักพัก ฝนก็เบาลง.
            แสงส่องผ่านช่องเมฆ ร้านกาแฟจึงสว่างขึ้น.
            “ฝนดูเหมือนจะหยุดแล้วนะคะ” ฉันพูดกับพนักงาน.
            “ค่ะ แต่เชิญนั่งต่อตามสบายเลยค่ะ” พนักงานตอบ.

            ฉันจิบกาแฟอีกหนึ่งอึกแล้วอ่านหนังสือต่อ.
            บ่ายที่เงียบสงบผ่านไปอย่างรวดเร็ว.
        """.trimIndent(),
    )

    private val CHINESE_SIMPLIFIED = Sample(
        title = "雨天的咖啡馆",
        language = "zh",
        text = """
            雨天的咖啡馆

            星期六下午，我走进一家小小的咖啡馆。
            外面雨下得很大，街上的声音听起来安静了一些。
            店里很暖和，咖啡的香味也很好闻。

            “欢迎光临。靠窗的位置还空着。”
            店员笑着说。
            我坐在窗边，点了一杯热咖啡。

            旁边的位子上，一个看起来像学生的男孩正独自看书。
            他有时看看窗外，然后又回到书里。
            我也从包里拿出中文书，慢慢读了起来。

            过了一会儿，雨小了一点。
            阳光从云里透出来，店里变得明亮了。
            “雨好像快停了。”我对店员说。
            “是啊。不过您慢慢坐，不着急。”店员回答。

            我又喝了一口咖啡，继续读我的书。
            安静的下午很快就过去了。
        """.trimIndent(),
    )

    private val CHINESE_TRADITIONAL = Sample(
        title = "雨天的咖啡館",
        language = "zh-Hant",
        text = """
            雨天的咖啡館

            星期六下午，我走進一家小小的咖啡館。
            外面雨下得很大，街上的聲音聽起來安靜了一些。
            店裡很暖和，咖啡的香味也很好聞。

            「歡迎光臨。靠窗的位置還空著。」
            店員笑著說。
            我坐在窗邊，點了一杯熱咖啡。

            旁邊的位子上，一個看起來像學生的男孩正獨自看書。
            他有時看看窗外，然後又回到書裡。
            我也從包裡拿出中文書，慢慢讀了起來。

            過了一會兒，雨小了一點。
            陽光從雲裡透出來，店裡變得明亮了。
            「雨好像快停了。」我對店員說。
            「是啊。不過您慢慢坐，不著急。」店員回答。

            我又喝了一口咖啡，繼續讀我的書。
            安靜的下午很快就過去了。
        """.trimIndent(),
    )

    private val SPANISH = Sample(
        title = "La cafetería en un día de lluvia",
        language = "es",
        text = """
            La cafetería en un día de lluvia

            El sábado por la tarde entré en una pequeña cafetería.
            Afuera llovía fuerte y la calle se oía más tranquila que de costumbre.
            Adentro hacía calor y olía muy bien a café.

            -Bienvenido. El asiento junto a la ventana está libre -dijo la mesera con una sonrisa.
            Me senté cerca de la ventana y pedí un café caliente.

            En la mesa de al lado, un estudiante leía un libro solo.
            De vez en cuando miraba por la ventana y luego volvía al libro.
            Yo también saqué un libro de mi mochila y empecé a leer despacio.

            Después de un rato, la lluvia se hizo más suave.
            Entró luz entre las nubes y la cafetería quedó más clara.
            -Parece que la lluvia ya va a parar -le dije a la mesera.
            -Sí. Pero quédese el tiempo que quiera -contestó ella.

            Tomé otro sorbo de café y seguí leyendo.
            La tarde tranquila pasó volando.
        """.trimIndent(),
    )

    private val ENGLISH = Sample(
        title = "The Cafe on a Rainy Day",
        language = "en",
        text = """
            The Cafe on a Rainy Day

            On Saturday afternoon, I walked into a small cafe.
            It was raining hard outside, and the street sounded quieter than usual.
            Inside it was warm, and the smell of coffee filled the room.

            "Welcome in. The seat by the window is free."
            The server smiled as she spoke.
            I sat by the window and ordered a hot coffee.

            At the next table, a student was reading a book alone.
            Every now and then he looked out of the window, then went back to his book.
            I took a book out of my bag too and began to read slowly.

            After a while, the rain became lighter.
            Light came through the clouds, and the cafe grew brighter.
            "It looks like the rain is stopping," I said to the server.
            "It does. Take your time and stay as long as you like," she answered.

            I took another sip of coffee and kept reading.
            The quiet afternoon passed by very quickly.
        """.trimIndent(),
    )

    /** True when an original starter story exists in [language]. The library
     *  only offers "Try a sample story" for these, so a learner studying a
     *  language without a story never gets an unrelated English text. */
    fun hasSample(language: SourceLangId?): Boolean = when (language) {
        SourceLangId.KO, SourceLangId.ZH, SourceLangId.ZH_HANT,
        SourceLangId.JA, SourceLangId.ES, SourceLangId.EN, SourceLangId.TH,
        -> true
        else -> false
    }

    fun sampleFor(language: SourceLangId?): Sample = when (language) {
        SourceLangId.KO -> KOREAN
        SourceLangId.TH -> THAI
        SourceLangId.ZH -> CHINESE_SIMPLIFIED
        SourceLangId.ZH_HANT -> CHINESE_TRADITIONAL
        SourceLangId.JA -> JAPANESE
        SourceLangId.ES -> SPANISH
        else -> ENGLISH
    }

    fun sampleForApp(ctx: Context): Sample =
        sampleFor(runCatching { Prefs(ctx).sourceLangId }.getOrDefault(SourceLangId.JA))

    /**
     * Imports the starter story for the app's current source language into
     * the reader library and returns the created (or existing, when the same
     * title is already on the shelf) book.
     */
    suspend fun importSample(ctx: Context): Result<BookMeta> {
        val app = ctx.applicationContext
        val sample = sampleForApp(app)
        val existing = runCatching { ReaderLibrary.list(app) }.getOrDefault(emptyList())
            .firstOrNull { it.title == sample.title }
        if (existing != null) return Result.success(existing)
        val tempDir = File(app.cacheDir, "starter_story").apply { mkdirs() }
        val file = File(tempDir, "${sample.title}.txt")
        file.writeText(sample.text + "\n")
        return ReaderLibrary.importFile(app, file, formatHint = com.huabi.lens.reader.BookFormat.TEXT)
            .also { runCatching { file.delete() } }
    }
}
