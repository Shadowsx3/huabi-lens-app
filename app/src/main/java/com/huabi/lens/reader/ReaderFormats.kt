package com.huabi.lens.reader

import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale
import java.util.zip.ZipFile

/**
 * Shared helpers for the reader engine: format sniffing (extension + magic),
 * natural ordering, bounded I/O, entry-name sanitisation, text decoding and
 * small HTML/entity helpers. Pure JVM except for the bitmap bounds probe,
 * which is wrapped so a decoding failure just yields 0x0.
 */
internal object ReaderFormats {

    /** Maximum pages/images accepted in an archive or folder import. */
    const val MAX_PAGES = 2000

    /**
     * Maximum bytes read from one imported source (EPUB, PDF, text, archive).
     * Large enough for heavy art books and manga volumes while still bounding
     * what a picked multi-GB file can write into app storage.
     */
    const val MAX_IMPORT_BYTES = 2L shl 30

    /** Maximum size of a plain-text source. */
    const val MAX_TEXT_BYTES = 32L * 1024 * 1024

    /** Maximum declared uncompressed size of an archive (CBZ/ZIP) index. */
    const val MAX_ARCHIVE_TOTAL_BYTES = 8L shl 30

    /** Maximum central-directory entries inspected in any zip. */
    const val MAX_ZIP_ENTRIES = 50_000

    /** Maximum declared uncompressed size of an EPUB archive. */
    const val MAX_EPUB_TOTAL_BYTES = 2L shl 30

    /** Maximum bytes for one EPUB entry read at once. */
    const val MAX_EPUB_ENTRY_BYTES = 64L * 1024 * 1024

    /** Maximum XHTML spine document size. */
    const val MAX_XHTML_BYTES = 16L * 1024 * 1024

    /** Maximum container / OPF / NCX / nav document size. */
    const val MAX_OPF_BYTES = 4L * 1024 * 1024

    /** Maximum cover image size. */
    const val MAX_COVER_BYTES = 16L * 1024 * 1024

    /** Maximum raw bytes of one image inlined as a data URI in EPUB HTML. */
    const val MAX_INLINE_IMAGE_BYTES = 4L * 1024 * 1024

    /** Maximum raw bytes of all images inlined in one EPUB page. */
    const val MAX_INLINE_PAGE_BYTES = 12L * 1024 * 1024

    /** Maximum bytes streamed for one lazily extracted archive page. */
    const val MAX_LAZY_PAGE_BYTES = 160L * 1024 * 1024

    /** Sub-folder of cacheDir holding lazily extracted archive/EPUB page images. */
    const val PAGE_CACHE_DIR = "reader_pages"

    /** Maximum lazily extracted page files kept in the page cache per book. */
    const val PAGE_CACHE_MAX_FILES = 32

    /** Maximum total bytes of lazily extracted page files kept per book. */
    const val PAGE_CACHE_MAX_BYTES = 192L * 1024 * 1024

    /** PDF page render width cap in pixels. */
    const val PDF_RENDER_MAX_WIDTH = 1600

    /** Smallest width tried when a PDF render runs out of memory (adaptive downscale). */
    const val PDF_RENDER_MIN_WIDTH = 400

    /** PDF page render height cap in pixels (guards extreme page aspect ratios). */
    const val PDF_RENDER_MAX_HEIGHT = 4096

    /** PDF cover thumbnail width rendered on demand. */
    const val PDF_COVER_MAX_WIDTH = 360

    /** Copy buffer size shared by all streaming copies and entry reads. */
    const val COPY_BUFFER_BYTES = 128 * 1024

    /** Progress updates are emitted at least this many bytes apart... */
    const val PROGRESS_BYTES = 256L * 1024

    /** ...or at least this often while copying. */
    const val PROGRESS_NANOS = 100L * 1000L * 1000L

    enum class Magic { PDF, ZIP, IMAGE, NONE }

    private val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    private val TEXT_EXTENSIONS = setOf("txt", "text", "md", "markdown")

    // ---------------------------------------------------------------- names

    /**
     * Lower-cased extension of the final path component, or "" when there is
     * none. Hidden files such as ".txt" have no extension.
     */
    fun extensionOf(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        if (dot <= 0 || dot == base.length - 1) return ""
        return base.substring(dot + 1).lowercase(Locale.ROOT)
    }

    /**
     * Normalised image extension ("jpg", "png", "webp", "gif", "bmp") when
     * [name] names an image, else null. "jpeg" is folded to "jpg".
     */
    fun imageExtension(name: String): String? {
        val ext = extensionOf(name)
        if (ext !in IMAGE_EXTENSIONS) return null
        return if (ext == "jpeg") "jpg" else ext
    }

    /** Human title guess from a file name: base name without extension. */
    fun titleFromName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        val dot = base.lastIndexOf('.')
        val stem = if (dot > 0) base.substring(0, dot) else base
        val cleaned = stem.trim()
        if (cleaned.isNotEmpty()) return cleaned
        val fallback = base.trim()
        return if (fallback.isNotEmpty()) fallback else "Untitled"
    }

    // ----------------------------------------------------------- byte sniff

    /** Reads up to [max] bytes from the start of [file]; empty on failure. */
    fun readHead(file: File, max: Int = 16): ByteArray {
        val out = ByteArray(max)
        var n = 0
        try {
            file.inputStream().use { input ->
                while (n < max) {
                    val r = input.read(out, n, max - n)
                    if (r < 0) break
                    n += r
                }
            }
        } catch (e: IOException) {
            return ByteArray(0)
        }
        return if (n == max) out else out.copyOf(n)
    }

    /** Magic classification from the first bytes of [file]. */
    fun sniffMagic(file: File): Magic {
        val h = readHead(file, 16)
        if (isPdfHeader(h)) return Magic.PDF
        if (isZipHeader(h)) return Magic.ZIP
        if (imageExtensionFromBytes(h) != null) return Magic.IMAGE
        return Magic.NONE
    }

    fun isPdfHeader(h: ByteArray): Boolean =
        h.size >= 5 && h[0] == 0x25.toByte() && h[1] == 0x50.toByte() &&
            h[2] == 0x44.toByte() && h[3] == 0x46.toByte() && h[4] == 0x2D.toByte()

    fun isZipHeader(h: ByteArray): Boolean {
        if (h.size < 4) return false
        if (h[0] != 0x50.toByte() || h[1] != 0x4B.toByte()) return false
        val a = h[2]
        val b = h[3]
        return (a == 0x03.toByte() && b == 0x04.toByte()) ||
            (a == 0x05.toByte() && b == 0x06.toByte()) ||
            (a == 0x07.toByte() && b == 0x08.toByte())
    }

    /**
     * Image extension from file bytes alone: JPEG, PNG, GIF or WebP.
     * Null when the bytes do not carry a recognised image signature.
     */
    fun imageExtensionFromBytes(h: ByteArray): String? {
        if (h.size >= 3 && h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() && h[2] == 0xFF.toByte()) return "jpg"
        if (h.size >= 8 && h[0] == 0x89.toByte() && h[1] == 0x50.toByte() && h[2] == 0x4E.toByte() &&
            h[3] == 0x47.toByte() && h[4] == 0x0D.toByte() && h[5] == 0x0A.toByte() &&
            h[6] == 0x1A.toByte() && h[7] == 0x0A.toByte()
        ) return "png"
        if (h.size >= 6 && h[0] == 0x47.toByte() && h[1] == 0x49.toByte() && h[2] == 0x46.toByte() &&
            h[3] == 0x38.toByte() && (h[4] == 0x37.toByte() || h[4] == 0x39.toByte()) && h[5] == 0x61.toByte()
        ) return "gif"
        if (h.size >= 12 && h[0] == 0x52.toByte() && h[1] == 0x49.toByte() && h[2] == 0x46.toByte() &&
            h[3] == 0x46.toByte() && h[8] == 0x57.toByte() && h[9] == 0x45.toByte() &&
            h[10] == 0x42.toByte() && h[11] == 0x50.toByte()
        ) return "webp"
        // BMP's "BM" prefix is too weak to sniff (plain text can start with it);
        // .bmp files are recognised by extension instead.
        return null
    }

    /** MIME type for a normalised image extension. */
    fun imageMimeType(ext: String): String = when (ext) {
        "jpg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "bmp" -> "image/bmp"
        else -> "application/octet-stream"
    }

    /** True when the zip at [file] carries EPUB markers (container.xml or mimetype). */
    fun zipLooksLikeEpub(file: File): Boolean {
        return try {
            ZipFile(file).use { zip ->
                if (zip.getEntry("META-INF/container.xml") != null) {
                    true
                } else {
                    val mime = zip.getEntry("mimetype")
                    if (mime == null) {
                        false
                    } else {
                        val bytes = zip.getInputStream(mime).use { input -> readBytesBounded(input, 64L) }
                        decodeUtf8(bytes).trim() == "application/epub+zip"
                    }
                }
            }
        } catch (e: Exception) {
            false
        }
    }

    /** Heuristic: no NUL byte in the first 4 KiB means text-like. */
    fun looksLikeText(file: File): Boolean {
        val head = readHead(file, 4096)
        for (b in head) {
            if (b == 0.toByte()) return false
        }
        return true
    }

    /**
     * Resolve the format of [file] (imported under [displayName]) using magic
     * bytes first, then the extension, then a text sniff. [hint] wins when
     * detection is inconclusive, and bridges the IMAGES/ARCHIVE pair (a zip
     * hinted as IMAGES is an archive; a single image hinted as ARCHIVE is a
     * one-page image book).
     */
    fun detect(file: File, displayName: String, hint: BookFormat?): BookFormat? {
        val ext = extensionOf(displayName)
        val magic = sniffMagic(file)
        val extFormat: BookFormat? = when {
            ext == "pdf" -> BookFormat.PDF
            ext == "epub" -> BookFormat.EPUB
            ext == "cbz" || ext == "zip" -> BookFormat.ARCHIVE
            ext in IMAGE_EXTENSIONS -> BookFormat.IMAGES
            ext in TEXT_EXTENSIONS -> BookFormat.TEXT
            else -> null
        }
        val detected: BookFormat? = when (magic) {
            Magic.PDF -> BookFormat.PDF
            Magic.ZIP -> if (ext == "epub" || zipLooksLikeEpub(file)) BookFormat.EPUB else BookFormat.ARCHIVE
            Magic.IMAGE -> BookFormat.IMAGES
            Magic.NONE -> when {
                extFormat == BookFormat.TEXT -> BookFormat.TEXT
                // BMP and other magic-less image files: extension plus binary content.
                extFormat == BookFormat.IMAGES && !looksLikeText(file) -> BookFormat.IMAGES
                extFormat != null -> null
                looksLikeText(file) -> BookFormat.TEXT
                else -> null
            }
        }
        if (hint == null) return detected
        if (detected == null) return hint
        if (detected == hint) return detected
        if (hint == BookFormat.IMAGES && detected == BookFormat.ARCHIVE) return BookFormat.ARCHIVE
        if (hint == BookFormat.ARCHIVE && detected == BookFormat.IMAGES) return BookFormat.IMAGES
        return detected
    }

    // --------------------------------------------------------- zip entries

    /**
     * Normalises an archive entry name to a root-relative forward-slash path.
     * Returns null for absolute paths, drive letters, traversal (".."), and
     * empty names. Backslashes are treated as separators before checking.
     */
    fun normalizeZipName(raw: String): String? {
        val unified = raw.replace('\\', '/')
        if (unified.startsWith("/")) return null
        if (unified.length >= 2 && unified[1] == ':') return null
        val parts = unified.split('/')
        val out = ArrayList<String>(parts.size)
        for (part in parts) {
            if (part.isEmpty() || part == ".") continue
            if (part == "..") return null
            out.add(part)
        }
        if (out.isEmpty()) return null
        return out.joinToString("/")
    }

    /** True when [raw] is a safe relative archive entry name. */
    fun isSafeEntryName(raw: String): Boolean = normalizeZipName(raw) != null

    /** True when any path segment is hidden (".DS_Store", "__MACOSX", ...). */
    fun isHiddenPath(normalized: String): Boolean {
        for (part in normalized.split('/')) {
            if (part.startsWith(".") || part.equals("__MACOSX", ignoreCase = true)) return true
        }
        return false
    }

    /**
     * Validates the declared entry count and total uncompressed size of a zip
     * before any entry is read. Declared sizes can lie; individual reads are
     * additionally bounded by [readBytesBounded] / [boundedCopy].
     */
    fun validateZip(zip: ZipFile, maxEntries: Int, maxTotalUncompressed: Long) {
        var count = 0
        var total = 0L
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val e = entries.nextElement()
            count++
            if (count > maxEntries) throw IOException("Archive has too many entries")
            if (!e.isDirectory && e.size > 0L) {
                total += e.size
                if (total > maxTotalUncompressed) throw IOException("Archive is too large")
            }
        }
    }

    // -------------------------------------------------------- natural sort

    /** ASCII-only digit check (avoids exotic Unicode digit forms). */
    private fun Char.isAsciiDigit(): Boolean = this in '0'..'9'

    /**
     * Natural ordering: digit runs compare numerically, text compares case
     * insensitively, and exact ties fall back to the raw string so the order
     * is total and deterministic ("p2" < "p10", "ch1/2" < "ch1/10").
     */
    fun naturalCompare(a: String, b: String): Int {
        val x = a.lowercase(Locale.ROOT)
        val y = b.lowercase(Locale.ROOT)
        var i = 0
        var j = 0
        while (i < x.length && j < y.length) {
            val cx = x[i]
            val cy = y[j]
            if (cx.isAsciiDigit() && cy.isAsciiDigit()) {
                var si = i
                while (si < x.length && x[si].isAsciiDigit()) si++
                var sj = j
                while (sj < y.length && y[sj].isAsciiDigit()) sj++
                var zi = i
                while (zi < si - 1 && x[zi] == '0') zi++
                var zj = j
                while (zj < sj - 1 && y[zj] == '0') zj++
                val lenX = si - zi
                val lenY = sj - zj
                if (lenX != lenY) return lenX - lenY
                for (k in 0 until lenX) {
                    val d = x[zi + k].compareTo(y[zj + k])
                    if (d != 0) return d
                }
                i = si
                j = sj
            } else {
                val d = cx.compareTo(cy)
                if (d != 0) return d
                i++
                j++
            }
        }
        val remX = x.length - i
        val remY = y.length - j
        if (remX != remY) return remX - remY
        return a.compareTo(b)
    }

    // ----------------------------------------------------------- bounded IO

    /** Throws [ImportCancelledException] when [observer] asks to stop. */
    fun checkCancelled(observer: ImportObserver?) {
        if (observer != null && observer.isCancelled()) throw ImportCancelledException()
    }

    /**
     * Copies [input] to [out] with a fixed streaming buffer, throwing
     * [IOException] as soon as more than [maxBytes] have been read. Does not
     * close the streams. When [observer] is set, progress is reported
     * (throttled, plus start and final events) and cancellation is polled on
     * every chunk. [totalHint] is the expected total, or -1 when unknown.
     */
    fun boundedCopy(
        input: InputStream,
        out: OutputStream,
        maxBytes: Long,
        observer: ImportObserver? = null,
        totalHint: Long = -1L,
    ): Long {
        val buf = ByteArray(COPY_BUFFER_BYTES)
        var total = 0L
        var lastReported = 0L
        observer?.onProgress(0L, totalHint)
        var lastReportNanos = System.nanoTime()
        while (true) {
            checkCancelled(observer)
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            total += n
            if (total > maxBytes) throw IOException("File is too large")
            out.write(buf, 0, n)
            if (observer != null && total != lastReported) {
                val now = System.nanoTime()
                if (total - lastReported >= PROGRESS_BYTES || now - lastReportNanos >= PROGRESS_NANOS) {
                    observer.onProgress(total, totalHint)
                    lastReported = total
                    lastReportNanos = now
                }
            }
        }
        if (observer != null && total != lastReported) observer.onProgress(total, totalHint)
        return total
    }

    /** Reads [input] fully into memory, failing past [maxBytes]. Does not close it. */
    fun readBytesBounded(input: InputStream, maxBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (n == 0) continue
            total += n
            if (total > maxBytes) throw IOException("Entry is too large")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /**
     * Streams [src] to [dst] (creating parent folders) inside the size cap.
     * Returns the number of bytes copied; reports progress and polls
     * cancellation through [observer] when provided.
     */
    fun copyFileBounded(
        src: File,
        dst: File,
        maxBytes: Long,
        observer: ImportObserver? = null,
        totalHint: Long = src.length(),
    ): Long {
        dst.parentFile?.mkdirs()
        var copied = 0L
        src.inputStream().use { input ->
            dst.outputStream().use { out ->
                copied = boundedCopy(input, out, maxBytes, observer, totalHint)
            }
        }
        return copied
    }

    /**
     * Moves [src] to [dst] when both are on the same file system (a staged SAF
     * copy being adopted into the library), falling back to a streaming copy.
     * Emits start and final progress events for the observer.
     */
    fun moveOrCopyInto(src: File, dst: File, maxBytes: Long, observer: ImportObserver? = null): Long {
        val total = src.length()
        if (total > maxBytes) throw IOException("File is too large")
        checkCancelled(observer)
        dst.parentFile?.mkdirs()
        if (src.renameTo(dst)) {
            observer?.onProgress(0L, total)
            observer?.onProgress(total, total)
            return total
        }
        return copyFileBounded(src, dst, maxBytes, observer, total)
    }

    /** Writes [text] to [target] through a temp file and rename, falling back to a direct write. */
    fun writeTextAtomically(target: File, text: String) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(target.absolutePath + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }

    /** Deletes [file] and, when it is a directory, everything below it. */
    fun deleteRecursively(file: File) {
        if (!file.exists()) return
        if (file.isDirectory) {
            val children = file.listFiles()
            if (children != null) {
                for (child in children) deleteRecursively(child)
            }
        }
        runCatching { file.delete() }
    }

    // -------------------------------------------------------- text decoding

    /** Bytes sampled from a text file to choose its legacy encoding. */
    private const val DETECT_SAMPLE_BYTES = 256 * 1024

    private data class EncodingChoice(val charset: Charset, val bomSkip: Int)

    private enum class LegacyKind { JAPANESE, SIMPLIFIED, TRADITIONAL }

    private data class LegacyCandidate(val charset: Charset, val kind: LegacyKind)

    private fun charsetOrNull(vararg names: String): Charset? {
        for (name in names) {
            val cs = try {
                Charset.forName(name)
            } catch (e: Exception) {
                null
            }
            if (cs != null) return cs
        }
        return null
    }

    /**
     * Legacy encodings tried when bytes are not valid UTF-8 and carry no BOM:
     * Japanese CP932/Shift_JIS, Simplified Chinese GB18030 (a superset of
     * GBK/GB2312), and Traditional Chinese Big5. Availability is probed once.
     */
    private val LEGACY_CANDIDATES: List<LegacyCandidate> by lazy {
        val out = ArrayList<LegacyCandidate>(3)
        charsetOrNull("windows-31j", "Shift_JIS", "x-windows-31j")?.let {
            out.add(LegacyCandidate(it, LegacyKind.JAPANESE))
        }
        charsetOrNull("GB18030", "GBK", "GB2312")?.let {
            out.add(LegacyCandidate(it, LegacyKind.SIMPLIFIED))
        }
        val big5 = charsetOrNull("Big5", "x-windows-950")
        if (big5 != null) out.add(LegacyCandidate(big5, LegacyKind.TRADITIONAL))
        // Big5-HKSCS adds Hong Kong Traditional characters (嘅, 鰂, 埗, ...)
        // that plain Big5 rejects; try it as its own candidate so zh-HK text
        // does not fall through to the UTF-8 replacement path.
        val big5Hkscs = charsetOrNull("Big5-HKSCS", "x-Big5-HKSCS")
        if (big5Hkscs != null && big5Hkscs != big5) {
            out.add(LegacyCandidate(big5Hkscs, LegacyKind.TRADITIONAL))
        }
        out
    }

    /**
     * Strictly decodes [length] bytes at [offset] with [charset]. Returns null
     * on any malformed or unmappable byte. When [allowIncompleteTail] is true
     * (a bounded sample that may end mid-character) a trailing partial sequence
     * is left unconsumed instead of failing the whole decode.
     */
    private fun strictDecode(
        bytes: ByteArray,
        offset: Int,
        length: Int,
        charset: Charset,
        allowIncompleteTail: Boolean,
    ): String? {
        if (length <= 0) return ""
        var capacity = length + 16
        while (true) {
            val decoder = charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            val input = ByteBuffer.wrap(bytes, offset, length)
            val out = CharBuffer.allocate(capacity)
            var result = decoder.decode(input, out, !allowIncompleteTail)
            if (result.isError) return null
            if (result.isOverflow) {
                capacity *= 2
                continue
            }
            if (!allowIncompleteTail) {
                result = decoder.flush(out)
                if (result.isError) return null
                if (result.isOverflow) {
                    capacity *= 2
                    continue
                }
            }
            out.flip()
            return out.toString()
        }
    }

    private fun isCjkIdeograph(c: Char): Boolean =
        c in '\u4E00'..'\u9FFF' || c in '\u3400'..'\u4DBF'

    private fun charSet(chars: String): Set<Char> = chars.toSet()

    /** High-frequency Simplified Chinese characters (GBK/GB18030 plausibility). */
    private val SIMPLIFIED_COMMON: Set<Char> = charSet(
        "的一是不了在人有我他这个们中来上大为和国地到以说时要就出会可也你对生能而子那得于着下自之年过发后作里用道行所然家种事成方多经么去法学如都同现当没动面起看定天分还进好小部其些主样理心她本前开但因只从想实日军者意无力量它与之长把机十民第公此已工使情明性知全三又关点正业外将两高间由问很最重并物手应战向头文体政美相见被利什二等产或新己制身果加西斯月话合回特代内信表化老给世位次度门任常先海通教儿原东声提立及比员解水名真论处走义各入几口认条平系气题活尔更别打女变四神总何电数安少报才结反受目太量再感建务做接必场件计管期市直德资命山金指克许统区保至队形社便空决治展马科司五基眼书非则听白却界达光放强即像难且权思王象完设式色路记南品住告类求据程北边死张该交规万取拉格望觉术领共确传师观清今切院让识候带导争运笑飞风步改收根干造言联持组每济车亲极林服快办议往元英士证近失转夫令准布始怎呢存未远叫台单影具罗字爱击流备兵连调深商算质团集百需价花党华城石级整府离况亚请技际约示复病息究线似官火断精满支视消越器容照须九增研写称企八功吗包片史委乎查轻易早曾除农找装广显吧阿李标谈吃图念六引历首医局突专费号尽另周较注语仅考落青随选列武红响虽推势参希古众构房半节土投某案黑维革划敌致陈律足态护七兴派孩验责营星够章音跟志底站严巴例防族供效续施留讲型料终答紧黄绝奇察母京段依批群项故按河米围江织害斗双境客纪采举杀攻父苏密低朝友诉止细愿千值仍男钱破网热助倒育属坐帝限船脸职速刻乐否刚威毛状率甚独球般普怕弹校苦创假久错承印晚兰试股拿脑预谁益阳若哪微尼继送急血惊伤素药适波夜省初喜卫源食险待述陆习置居劳财环排福纳欢雷警获模充负云停木游龙树疑层冷洲冲射略范竟句室异激汉村哈策演简卡罪判担州静退既衣您宗积余痛检差富灵协角占配征修皮挥胜降阶审沉坚善妈刘读啊超免压银买皇养伊怀执副乱抗犯追帮宣佛岁航优怪香著田铁控税左右份穿艺背阵草脚概恶块顿敢守酒岛托央户烈洋哥索胡款靠评版宝座释景顾弟登货互付伯慢欧换闻危忙核暗姐介坏讨丽",
    )

    /** High-frequency Traditional Chinese characters (Big5 plausibility). */
    private val TRADITIONAL_COMMON: Set<Char> = charSet(
        "的一是不了在人有我他這個們中來上大為和國地到以說時要就出會可也你對生能而子那得於著下自之年過發後作裡用道行所然家種事成方多經麼去法學如都同現當沒動面起看定天分還進好小部其些主樣理心她本前開但因只從想實日軍者意無力量它與長把機十民第公此已工使情明性知全三又關點正業外將兩高間由問很最重並物手應戰向頭文體政美相見被利什二等產或新己制身果加西斯月話合回特代內信表化老給世位次度門任常先海通教兒原東聲提立及比員解水名真論處走義各入幾口認條平系氣題活爾更別打女變四神總何電數安少報才結反受目太量再感建務做接必場件計管期市直德資命山金指克許統區保至隊形社便空決治展馬科司五基眼書非則聽白卻界達光放強即像難且權思王象完設式色路記南品住告類求據程北邊死張該交規萬取拉格望覺術領共確傳師觀清今切院讓識候帶導爭運笑飛風步改收根幹造言聯持組每濟車親極林服快辦議往元英士證近失轉夫令準布始怎呢存未遠叫台單影具羅字愛擊流備兵連調深商算質團集百需價花黨華城石級整府離況亞請技際約示復病息究線似官火斷精滿支視消越器容照須九增研寫稱企八功嗎包片史委乎查輕易早曾除農找裝廣顯吧阿李標談吃圖念六引歷首醫局突專費號盡另周較注語僅考落青隨選列武紅響雖推勢參希古眾構房半節土投某案黑維革劃敵致陳律足態護七興派孩驗責營星夠章音跟志底站嚴巴例防族供效續施留講型料終答緊黃絕奇察母京段依批群項故按河米圍江織害鬥雙境客紀採舉殺攻父蘇密低朝友訴止細願千值仍男錢破網熱助倒育屬坐帝限船臉職速刻樂否剛威毛狀率甚獨球般普怕彈校苦創假久錯承印晚蘭試股拿腦預誰益陽若哪微尼繼送急血驚傷素藥適波夜省初喜衛源食險待述陸習置居勞財環排福納歡雷警獲模充負雲停木遊龍樹疑層冷洲衝射略範竟句室異激漢村哈策演簡卡罪判擔州靜退既衣您宗積餘痛檢差富靈協角佔配徵修皮揮勝降階審沉堅善媽劉讀啊超免壓銀買皇養伊懷執副亂抗犯追幫宣佛歲航優怪香著田鐵控稅左右份穿藝背陣草腳概惡塊頓敢守酒島托央戶烈洋哥索胡款靠評版寶座釋景顧弟登貨互付伯慢歐換聞危忙核暗姐介壞討麗",
    )

    /** High-frequency Japanese kanji (CP932/Shift_JIS plausibility). */
    private val JAPANESE_COMMON_KANJI: Set<Char> = charSet(
        "日一国人年大十二本中長出三時行見月後前生五間上東四今金九入学高円子外八六下気小七山話女北午百書先名川千水半男西電校語土木聞食車何南万毎白天母火右読友左休父雨会同事自社発者地業方新場員立開手力問代明動京目通言理体田主題意不作用度強公持野以思家世多正安院心界教文元重近考画海売知道集別物使品井死病始統一化乗員雑名前無吾輩猫晴明日能力試験漢字鳥犬魚肉野菜果物飲酒茶牛乳卵米麦塩砂糖味料料理店駅町村市県東西北南外内間左右上下中外近遠高低新古多少長短広狭太細重軽明暗強弱早遅速暖寒暑涼良悪美清静賑有無必要特別普通簡単複雑困難正確間違意味形色音声光影風雨雪雲空海山林木花草石土砂水火氷金銀銅鉄読書走吃喝買売",
    )

    /**
     * Plausibility of decoded legacy text for a candidate encoding. Rewards
     * script-appropriate kana, common ideographs and CJK punctuation; penalizes
     * control characters, replacement characters and wrong-script kana decoded
     * out of another legacy encoding's bytes.
     */
    private fun scoreLegacyText(text: String, kind: LegacyKind): Double {
        var score = 0.0
        var hasKana = false
        for (ch in text) {
            when {
                ch == '\n' || ch == '\r' || ch == '\t' -> {}
                ch < ' ' || ch in '\u007F'..'\u009F' -> score -= 8.0
                ch == '\uFFFD' -> score -= 12.0
                ch in '\u3040'..'\u309F' -> {
                    hasKana = true
                    score += if (kind == LegacyKind.JAPANESE) 3.0 else -2.0
                }
                ch in '\u30A0'..'\u30FF' -> {
                    hasKana = true
                    if (kind == LegacyKind.JAPANESE) {
                        score += if (ch == '・' || ch == 'ー' || ch == '〜') 1.0 else 2.5
                    } else {
                        score -= 2.0
                    }
                }
                ch in '\uFF61'..'\uFF9F' -> {
                    score += if (kind == LegacyKind.JAPANESE) 0.3 else -0.8
                }
                isCjkIdeograph(ch) -> {
                    val common = when (kind) {
                        LegacyKind.JAPANESE ->
                            ch in JAPANESE_COMMON_KANJI || ch in SIMPLIFIED_COMMON || ch in TRADITIONAL_COMMON
                        LegacyKind.SIMPLIFIED -> ch in SIMPLIFIED_COMMON
                        LegacyKind.TRADITIONAL -> ch in TRADITIONAL_COMMON
                    }
                    score += if (common) 2.0 else -0.25
                }
                ch in "。、，．！？：；「」『』（）【】《》〈〉〜～・" -> {
                    score += if (kind == LegacyKind.JAPANESE) 1.5 else 1.2
                }
                ch in '\u2010'..'\u203B' -> score += 0.2
                ch.code in 0xE000..0xF8FF -> score -= 3.0
                else -> {}
            }
        }
        if (kind == LegacyKind.JAPANESE && !hasKana) score -= 0.5
        return score
    }

    /**
     * Picks a text encoding: BOM-marked UTF-8/UTF-16 first, then strict valid
     * UTF-8, then the legacy candidate with the best plausibility score.
     * Falls back to UTF-8 replacement when nothing validates.
     */
    private fun detectEncoding(bytes: ByteArray, allowIncompleteTail: Boolean): EncodingChoice {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return EncodingChoice(Charsets.UTF_8, 3)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return EncodingChoice(Charsets.UTF_16LE, 2)
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return EncodingChoice(Charsets.UTF_16BE, 2)
        }
        if (bytes.isEmpty()) return EncodingChoice(Charsets.UTF_8, 0)
        if (strictDecode(bytes, 0, bytes.size, Charsets.UTF_8, allowIncompleteTail) != null) {
            return EncodingChoice(Charsets.UTF_8, 0)
        }
        var best: EncodingChoice? = null
        var bestScore = 0.0
        for (candidate in LEGACY_CANDIDATES) {
            val decoded = strictDecode(bytes, 0, bytes.size, candidate.charset, allowIncompleteTail) ?: continue
            val score = scoreLegacyText(decoded, candidate.kind)
            if (score > 0.0 && (best == null || score > bestScore + 1e-6)) {
                best = EncodingChoice(candidate.charset, 0)
                bestScore = score
            }
        }
        return best ?: EncodingChoice(Charsets.UTF_8, 0)
    }

    /**
     * Decodes text bytes: honours UTF-8, UTF-16LE and UTF-16BE byte order
     * marks and strips any leading BOM. Without a BOM, valid UTF-8 wins;
     * otherwise legacy Japanese (CP932/Shift_JIS) and Chinese (GB18030/GBK,
     * Big5) are validated strictly and ranked by script plausibility. Invalid
     * bytes fall back to UTF-8 replacement rather than throwing.
     */
    fun decodeText(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val choice = detectEncoding(bytes, allowIncompleteTail = false)
        val decoded = if (choice.bomSkip in 1..bytes.size) {
            String(bytes, choice.bomSkip, bytes.size - choice.bomSkip, choice.charset)
        } else {
            String(bytes, choice.charset)
        }
        return decoded.removePrefix("\uFEFF")
    }

    /**
     * UTF-8 decode without BOM for zip entries and markup documents. UTF-16
     * byte-order marks are honoured too: XML/XHTML files may be UTF-16, and
     * decoding those bytes as UTF-8 would produce NUL-laced mojibake.
     */
    fun decodeUtf8(bytes: ByteArray): String {
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE).removePrefix("\uFEFF")
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE).removePrefix("\uFEFF")
        }
        return String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
    }

    // ----------------------------------------------------------- CJK helpers

    /**
     * True for CJK ideographs (all planes), kana, Hangul and CJK/full-width
     * punctuation: the boundary pair where whitespace from pretty-printed
     * HTML/XML markup is formatting noise rather than a word space.
     */
    fun isCjkLikeCodePoint(cp: Int): Boolean {
        if (cp >= 0x2E80 && cp <= 0x303F) return true      // radicals, CJK punctuation, 〇, 々
        if (cp >= 0x3040 && cp <= 0x30FF) return true      // hiragana + katakana
        if (cp >= 0x3130 && cp <= 0x318F) return true      // Hangul compatibility jamo
        if (cp >= 0x3400 && cp <= 0x4DBF) return true      // CJK Extension A
        if (cp >= 0x4E00 && cp <= 0x9FFF) return true      // CJK Unified Ideographs
        if (cp >= 0xAC00 && cp <= 0xD7AF) return true      // Hangul syllables
        if (cp >= 0xF900 && cp <= 0xFAFF) return true      // CJK Compatibility Ideographs
        if (cp >= 0xFE30 && cp <= 0xFE4F) return true      // CJK Compatibility Forms
        if (cp >= 0xFF00 && cp <= 0xFFEF) return true      // full-width forms, half-width kana
        if (cp >= 0x20000 && cp <= 0x2FA1F) return true    // CJK Extension B-F / Compatibility Supplement
        if (cp >= 0x30000 && cp <= 0x323AF) return true    // CJK Extension G-H
        return false
    }

    /**
     * Distinctive characters that exist only in Traditional or only in
     * Simplified Chinese. Shared characters (e.g. 中, 人, 里) are deliberately
     * absent so a Traditional sentence containing 公里 does not look Simplified.
     */
    private val TRADITIONAL_MARKERS: Set<Char> = charSet(
        "這們來為國會時說對過發後經麼學現當沒動開與長機點業將兩間問並戰頭體見從實無關愛親覺讓認識語讀寫書買賣車馬鳥魚門風電氣萬東臺灣華龍歲舊藝術傳師觀處義樂醫藥廣場廠區號碼圖書館筆記練習題謝誰歡聽應該還歷繼紀錄約聯嗎團變邊進遠連運達選錯錢銀鐵鐘樣種總結給紅紙線級細終驗騎媽兒個裡裏臺"
    )

    private val SIMPLIFIED_MARKERS: Set<Char> = charSet(
        "这们来为国会说时对过发后经么学现当没动开与长机点业将两间问并战头体见从实无关爱亲觉让认识语读写书买卖车马鸟鱼门风电气万东湾华龙岁旧艺术传师观处义乐医药广场厂区号码图书馆笔记练习题谢谁欢听应该还历继纪录约联吗团变边进远连运达选错钱银铁钟样种总结给红纸线级细终验骑妈儿个"
    )

    /**
     * Guesses a Chinese script tag for a plain-text book (TXT has no metadata
     * language). Returns "zh-Hant" for Traditional, "zh-CN" for Simplified, or
     * null when the text is not Han-dominant Chinese (Latin, or Japanese with
     * substantial kana). A handful of kana inside Han-dominant text (quoted
     * Japanese words or names) is tolerated so mixed Chinese books still
     * default to a Chinese tokenizer instead of Japanese.
     */
    fun guessChineseLanguage(text: String): String? {
        if (text.isEmpty()) return null
        val limit = minOf(text.length, 64 * 1024)
        var han = 0
        var kana = 0
        var latin = 0
        var i = 0
        while (i < limit) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp in 0x3040..0x30FF || cp in 0x31F0..0x31FF -> kana++
                cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF ||
                    cp in 0xF900..0xFAFF || cp in 0x20000..0x2FA1F -> han++
                cp in 0x0041..0x005A || cp in 0x0061..0x007A -> latin++
            }
        }
        if (han < 16) return null
        // Kana under ~20% of the Han count: a few quoted Japanese words in
        // Chinese text. More than that is a Japanese book, not Chinese.
        if (kana * 5 > han) return null
        if (han * 10 < (han + latin) * 4) return null
        var traditional = 0
        var simplified = 0
        for (index in 0 until limit) {
            val ch = text[index]
            if (ch in TRADITIONAL_MARKERS) traditional++ else if (ch in SIMPLIFIED_MARKERS) simplified++
        }
        return if (traditional > 0 && traditional > simplified) "zh-Hant" else "zh-CN"
    }

    /**
     * Guesses a metadata language tag for a plain-text book (TXT has no
     * dc:language). Thai-dominated text returns "th" so Thai TXT books get
     * the Thai tokenizer, sentence boundaries, dictionary and voice even when
     * the app-wide source language is Japanese or English; everything else
     * falls back to [guessChineseLanguage] (Chinese script guess or null).
     * A minority of quoted Thai inside an English/Japanese book never wins.
     */
    fun guessTextLanguage(text: String): String? {
        if (text.isEmpty()) return null
        val limit = minOf(text.length, 64 * 1024)
        var thai = 0
        var kana = 0
        var han = 0
        var latin = 0
        var i = 0
        while (i < limit) {
            val ch = text[i]
            val code = ch.code
            when {
                code in 0x0E00..0x0E7F -> thai++
                code in 0x3040..0x30FF -> kana++
                code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF -> han++
                code in 0x41..0x5A || code in 0x61..0x7A -> latin++
            }
            i++
        }
        if (thai >= 16 && thai > latin + han + kana) return "th"
        return guessChineseLanguage(text)
    }

    /**
     * Streams a text file into one String. UTF-8 / UTF-16 BOMs pick their
     * encoding directly; without a BOM a bounded head sample runs the same
     * strict UTF-8 + legacy-encoding detection as [decodeText], then the file
     * is decoded through an incremental reader. Never holds the whole raw file
     * in memory; the character count is bounded by [maxBytes] so a mislabelled
     * binary file cannot expand without limit. Reports progress and polls
     * cancellation through [observer] when provided.
     */
    fun readTextFile(file: File, maxBytes: Long, observer: ImportObserver? = null): String {
        val total = file.length()
        if (total > maxBytes) throw IOException("Text file is too large")
        checkCancelled(observer)
        val sampleLimit = minOf(total, DETECT_SAMPLE_BYTES.toLong()).toInt()
        val sample = if (sampleLimit > 0) readHead(file, sampleLimit) else ByteArray(0)
        val partialSample = sample.size.toLong() < total
        val choice = detectEncoding(sample, allowIncompleteTail = partialSample)
        checkCancelled(observer)
        return file.inputStream().buffered(COPY_BUFFER_BYTES).use { input ->
            var toSkip = choice.bomSkip
            while (toSkip > 0) {
                val skipped = input.skip(toSkip.toLong())
                if (skipped > 0L) {
                    toSkip -= skipped.toInt()
                } else {
                    if (input.read() < 0) break
                    toSkip--
                }
            }
            observer?.onProgress(0L, total)
            val decoder = choice.charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE)
            val reader = java.io.InputStreamReader(input, decoder)
            val sb = StringBuilder(if (total in 1L..(4L * 1024 * 1024)) total.toInt() else 64 * 1024)
            val chars = CharArray(16 * 1024)
            var count = 0L
            while (true) {
                checkCancelled(observer)
                val r = reader.read(chars)
                if (r < 0) break
                sb.append(chars, 0, r)
                count += r
                if (count > maxBytes) throw IOException("Text file is too large")
            }
            observer?.onProgress(total, total)
            sb.toString().removePrefix("\uFEFF")
        }
    }

    // ----------------------------------------------------------- image size

    /** Width/height of an image file via a bounds-only decode; (0, 0) on failure. */
    fun readImageDimensions(file: File): Pair<Int, Int> {
        return try {
            val opts = BitmapFactory.Options()
            opts.inJustDecodeBounds = true
            BitmapFactory.decodeFile(file.absolutePath, opts)
            val w = opts.outWidth
            val h = opts.outHeight
            if (w > 0 && h > 0) w to h else 0 to 0
        } catch (t: Throwable) {
            0 to 0
        }
    }
}

// ------------------------------------------------------------ HTML helpers

/** Escapes the five HTML-significant characters for safe text or attribute output. */
internal fun escapeHtml(text: String): String {
    var needs = false
    for (c in text) {
        if (c == '&' || c == '<' || c == '>' || c == '"') {
            needs = true
            break
        }
    }
    if (!needs) return text
    val sb = StringBuilder(text.length + 16)
    for (c in text) {
        when (c) {
            '&' -> sb.append("&amp;")
            '<' -> sb.append("&lt;")
            '>' -> sb.append("&gt;")
            '"' -> sb.append("&quot;")
            else -> sb.append(c)
        }
    }
    return sb.toString()
}

private val NAMED_ENTITIES: Map<String, String> = mapOf(
    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
    "nbsp" to "\u00A0", "ensp" to "\u2002", "emsp" to "\u2003", "thinsp" to "\u2009",
    "mdash" to "\u2014", "ndash" to "\u2013", "hellip" to "\u2026", "middot" to "\u00B7",
    "lsquo" to "\u2018", "rsquo" to "\u2019", "ldquo" to "\u201C", "rdquo" to "\u201D",
    "laquo" to "\u00AB", "raquo" to "\u00BB", "bull" to "\u2022", "copy" to "\u00A9",
    "reg" to "\u00AE", "trade" to "\u2122", "times" to "\u00D7", "divide" to "\u00F7",
    "deg" to "\u00B0", "plusmn" to "\u00B1", "sect" to "\u00A7", "para" to "\u00B6",
    "zwj" to "\u200D", "zwnj" to "\u200C", "shy" to "", "lrm" to "\u200E", "rlm" to "\u200F",
    "eacute" to "\u00E9", "egrave" to "\u00E8", "agrave" to "\u00E0", "ccedil" to "\u00E7",
    "uuml" to "\u00FC", "ouml" to "\u00F6", "auml" to "\u00E4", "ntilde" to "\u00F1",
    "iexcl" to "\u00A1", "iquest" to "\u00BF", "ordf" to "\u00AA", "ordm" to "\u00BA",
)

private fun entityReplacement(body: String): String? {
    if (body.startsWith("#")) {
        val cp: Int = try {
            if (body.length >= 3 && (body[1] == 'x' || body[1] == 'X')) {
                body.substring(2).toInt(16)
            } else {
                body.substring(1).toInt(10)
            }
        } catch (e: NumberFormatException) {
            return null
        }
        if (cp <= 0 || cp > 0x10FFFF) return null
        if (cp in 0xD800..0xDFFF) return null
        return String(Character.toChars(cp))
    }
    return NAMED_ENTITIES[body] ?: NAMED_ENTITIES[body.lowercase(Locale.ROOT)]
}

/**
 * Decodes HTML character references (named common entities and numeric
 * decimal/hex references). Unknown or malformed references are kept as-is.
 */
internal fun decodeHtmlEntities(input: String): String {
    val amp = input.indexOf('&')
    if (amp < 0) return input
    val sb = StringBuilder(input.length)
    var i = 0
    val n = input.length
    while (i < n) {
        val c = input[i]
        if (c == '&') {
            val semi = input.indexOf(';', i + 1)
            if (semi > i + 1 && semi - i <= 12) {
                val rep = entityReplacement(input.substring(i + 1, semi))
                if (rep != null) {
                    sb.append(rep)
                    i = semi + 1
                    continue
                }
            }
        }
        sb.append(c)
        i++
    }
    return sb.toString()
}

/**
 * Tolerant attribute parser for the inside of a start tag (everything after
 * the tag name). Attribute names are lower-cased, values are entity-decoded,
 * and the first occurrence of a name wins.
 */
internal fun parseHtmlAttributes(source: String): Map<String, String> {
    val map = HashMap<String, String>()
    var i = 0
    val n = source.length
    while (i < n) {
        while (i < n && (source[i].isWhitespace() || source[i] == '/')) i++
        if (i >= n) break
        val nameStart = i
        while (i < n && !source[i].isWhitespace() && source[i] != '=' && source[i] != '/') i++
        if (i == nameStart) {
            i++
            continue
        }
        val name = source.substring(nameStart, i).lowercase(Locale.ROOT)
        while (i < n && source[i].isWhitespace()) i++
        var value = ""
        if (i < n && source[i] == '=') {
            i++
            while (i < n && source[i].isWhitespace()) i++
            if (i < n && (source[i] == '"' || source[i] == '\'')) {
                val quote = source[i]
                i++
                val valueStart = i
                while (i < n && source[i] != quote) i++
                value = source.substring(valueStart, i)
                if (i < n) i++
            } else {
                val valueStart = i
                while (i < n && !source[i].isWhitespace()) i++
                value = source.substring(valueStart, i)
            }
        }
        if (!map.containsKey(name)) map[name] = decodeHtmlEntities(value)
    }
    return map
}
