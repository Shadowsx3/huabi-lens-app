package com.huabi.lens.reader

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Plain-text book: the source is copied to source.txt and paged on open with
 * [TextPager]. Pages are plain text plus a minimal escaped-paragraphs HTML
 * rendition and the chapter title covering the page.
 */
internal class TextDocument(
    override val meta: BookMeta,
    private val sourceFile: File,
) : BookDocument {

    private val paged: TextPager.Paged

    @Volatile
    private var closed = false

    init {
        if (!sourceFile.isFile) throw IOException("Text source is missing")
        val text = ReaderFormats.readTextFile(sourceFile, ReaderFormats.MAX_TEXT_BYTES)
        paged = TextPager.paginate(text, meta.title)
    }

    override val pageCount: Int get() = paged.pages.size

    override val chapters: List<Chapter> get() = paged.chapters

    override suspend fun page(index: Int): BookPage = withContext(Dispatchers.IO) {
        if (closed) throw IllegalStateException("Document is closed")
        if (index < 0 || index >= paged.pages.size) {
            throw IndexOutOfBoundsException("Page $index out of range 0..${paged.pages.size - 1}")
        }
        val text = paged.pages[index]
        BookPage.Text(
            index = index,
            text = text,
            html = toHtml(text),
            title = paged.titles.getOrNull(index),
        )
    }

    override fun close() {
        closed = true
    }

    companion object {
        /** Escaped paragraph HTML for a paged text block, or null for an empty page. */
        fun toHtml(text: String): String? {
            if (text.isEmpty()) return null
            val paragraphs = text.split("\n\n")
            val sb = StringBuilder(text.length + 32)
            for (rawParagraph in paragraphs) {
                val paragraph = rawParagraph.trim()
                if (paragraph.isEmpty()) continue
                sb.append("<p>")
                val lines = paragraph.split('\n')
                for (i in lines.indices) {
                    if (i > 0) sb.append("<br/>")
                    sb.append(escapeHtml(lines[i]))
                }
                sb.append("</p>")
            }
            return if (sb.isEmpty()) null else sb.toString()
        }
    }
}

/** Copies and validates a plain-text source, computing its page count up front. */
internal object TextImporter {

    fun import(
        bookDir: File,
        id: String,
        source: File,
        displayName: String,
        origin: String,
        staged: Boolean,
        observer: ImportObserver?,
    ): BookMeta {
        if (source.length() > ReaderFormats.MAX_TEXT_BYTES) throw IOException("Text file is too large")
        val dest = File(bookDir, "source.txt")
        if (staged) {
            val total = source.length()
            ReaderFormats.moveOrCopyInto(source, dest, ReaderFormats.MAX_TEXT_BYTES, null)
            observer?.onProgress(total, total)
        } else {
            ReaderFormats.copyFileBounded(source, dest, ReaderFormats.MAX_TEXT_BYTES, observer, source.length())
        }
        val text = ReaderFormats.readTextFile(dest, ReaderFormats.MAX_TEXT_BYTES)
        if (text.isBlank()) throw IOException("Text file is empty")
        val title = ReaderFormats.titleFromName(displayName)
        val paged = TextPager.paginate(text, title)
        val now = System.currentTimeMillis()
        return BookMeta(
            id = id,
            title = title,
            author = null,
            format = BookFormat.TEXT,
            sourcePath = dest.absolutePath,
            coverPath = null,
            pageCount = paged.pages.size,
            addedAt = now,
            lastReadAt = 0L,
            lastPage = 0,
            rtl = false,
            language = ReaderFormats.guessChineseLanguage(text),
            source = origin,
        )
    }
}
