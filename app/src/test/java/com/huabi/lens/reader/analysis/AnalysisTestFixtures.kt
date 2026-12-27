package com.huabi.lens.reader.analysis

import com.huabi.lens.reader.BookDocument
import com.huabi.lens.reader.BookFormat
import com.huabi.lens.reader.BookMeta
import com.huabi.lens.reader.BookPage
import com.huabi.lens.reader.Chapter

/** Deterministic tokenizer that answers only exact input strings and records calls. */
internal class ScriptedTokenizer(
    private val responses: Map<String, List<AnalysisToken>> = emptyMap(),
) : AnalysisTokenizer {
    var calls: Int = 0
        private set
    val requested: MutableList<String> = ArrayList()

    override suspend fun tokenize(text: String): List<AnalysisToken> {
        calls++
        requested.add(text)
        return responses[text].orEmpty()
    }
}

internal fun token(
    surface: String,
    base: String = surface,
    reading: String? = null,
    kind: TokenKind = TokenKind.CONTENT,
    start: Int = -1,
): AnalysisToken = AnalysisToken(
    surface = surface,
    base = base,
    reading = reading,
    kind = kind,
    start = start,
    end = if (start >= 0) start + surface.length else -1,
)

internal fun testMeta(
    id: String = "book-1",
    title: String = "Test Book",
    language: String? = "ja",
): BookMeta = BookMeta(
    id = id,
    title = title,
    format = BookFormat.TEXT,
    sourcePath = "memory://$id",
    language = language,
)

internal class FakeBookDocument(
    override val meta: BookMeta,
    private val pages: List<BookPage>,
    override val chapters: List<Chapter> = emptyList(),
) : BookDocument {
    var closed: Boolean = false
        private set

    override val pageCount: Int get() = pages.size

    override suspend fun page(index: Int): BookPage {
        if (index !in pages.indices) throw IndexOutOfBoundsException("page $index")
        return pages[index]
    }

    override fun close() {
        closed = true
    }
}

internal fun textPage(index: Int, text: String, title: String? = null): BookPage =
    BookPage.Text(index = index, text = text, title = title)

internal fun imagePage(index: Int, path: String = "/tmp/page-$index.png"): BookPage =
    BookPage.Image(index = index, imagePath = path)
