package com.huabi.lens.imageimport

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import java.util.Locale

/**
 * A folder of images picked through the system folder picker (SAF tree
 * URI), reviewed as one document in natural page order. Subfolders are
 * included, so a manga volume split into chapter folders or a comic series
 * root works in one pick. Reads stay transient: the picker grant lives with
 * the activity, nothing is copied or retained.
 */
class FolderPageSource private constructor(
    private val context: Context,
    private val treeUri: Uri,
    private val entries: List<Entry>,
) : PageSource {

    private data class Entry(val name: String, val uri: Uri)

    override val pageCount: Int get() = entries.size

    override fun renderPage(index: Int): Bitmap? = decodeAt(index, UprightImageDecoder.MAX_DIMENSION_PX)

    override fun renderThumb(index: Int, maxDim: Int): Bitmap? = decodeAt(index, maxDim)

    private fun decodeAt(index: Int, cap: Int): Bitmap? {
        val entry = entries.getOrNull(index) ?: return null
        return when (val r = UprightImageDecoder.decode(context, entry.uri, cap)) {
            is UprightImageDecoder.Result.Success -> r.bitmap
            is UprightImageDecoder.Result.Failure -> null
        }
    }

    override fun close() = Unit

    companion object {
        private const val MAX_PAGES = 2000
        private val IMAGE_EXTENSIONS =
            setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif", "avif")

        fun open(context: Context, treeUri: Uri): OpenResult {
            val app = context.applicationContext
            val found = ArrayList<Pair<String, String>>() // relative path -> document id
            val rootId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }
                .getOrElse { return OpenResult.Failure(OpenResult.FailureReason.CORRUPT) }
            val visited = HashSet<String>()
            val folderBudget = intArrayOf(4000)
            try {
                collect(app, treeUri, rootId, "", 0, found, visited, folderBudget)
            } catch (e: SecurityException) {
                return OpenResult.Failure(OpenResult.FailureReason.UNSUPPORTED)
            } catch (e: Exception) {
                return OpenResult.Failure(OpenResult.FailureReason.CORRUPT)
            }
            if (found.isEmpty()) return OpenResult.Failure(OpenResult.FailureReason.EMPTY)
            val sorted = found.sortedWith { a, b -> naturalCompare(a.first, b.first) }.take(MAX_PAGES)
            val entries = sorted.map { (name, docId) ->
                Entry(name, DocumentsContract.buildDocumentUriUsingTree(treeUri, docId))
            }
            return OpenResult.Ready(FolderPageSource(app, treeUri, entries))
        }

        private fun collect(
            context: Context,
            treeUri: Uri,
            parentDocId: String,
            prefix: String,
            depth: Int,
            out: MutableList<Pair<String, String>>,
            visited: MutableSet<String>,
            folderBudget: IntArray,
        ) {
            if (depth > 4 || out.size >= MAX_PAGES || folderBudget[0] <= 0) return
            if (!visited.add(parentDocId)) return
            val resolver = context.contentResolver
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            )
            val folders = ArrayList<Pair<String, String>>()
            runCatching {
                resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    if (idCol < 0 || nameCol < 0 || mimeCol < 0) return@use
                    while (cursor.moveToNext() && out.size < MAX_PAGES) {
                        val id = cursor.getString(idCol) ?: continue
                        val name = cursor.getString(nameCol) ?: continue
                        // macOS resource forks and hidden metadata folders are
                        // not pages; importing them interleaves blank failures.
                        if (name.startsWith(".") || name.equals("__MACOSX", ignoreCase = true)) continue
                        val mime = cursor.getString(mimeCol).orEmpty()
                        val path = if (prefix.isEmpty()) name else "$prefix/$name"
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            folders.add(path to id)
                        } else if (mime.startsWith("image/") ||
                            name.substringAfterLast('.', "").lowercase(Locale.ROOT) in IMAGE_EXTENSIONS
                        ) {
                            out.add(path to id)
                        }
                    }
                }
            }
            // Cursor closed before recursing, so a provider with limited
            // concurrent cursors is not nested depth-deep.
            for ((path, id) in folders) {
                if (out.size >= MAX_PAGES || folderBudget[0] <= 0) break
                folderBudget[0]--
                runCatching { collect(context, treeUri, id, path, depth + 1, out, visited, folderBudget) }
            }
        }

        /** "page2" before "page10", case-insensitive, with numeric runs compared
         *  as numbers; path prefixes keep chapter folders together. */
        private fun naturalCompare(a: String, b: String): Int {
            val x = a.lowercase(Locale.ROOT)
            val y = b.lowercase(Locale.ROOT)
            var i = 0
            var j = 0
            while (i < x.length && j < y.length) {
                val cx = x[i]
                val cy = y[j]
                if (cx.isDigit() && cy.isDigit()) {
                    var si = i
                    var sj = j
                    while (si < x.length && x[si].isDigit()) si++
                    while (sj < y.length && y[sj].isDigit()) sj++
                    val nx = x.substring(i, si).trimStart('0').ifEmpty { "0" }
                    val ny = y.substring(j, sj).trimStart('0').ifEmpty { "0" }
                    if (nx.length != ny.length) return nx.length.compareTo(ny.length)
                    val cmp = nx.compareTo(ny)
                    if (cmp != 0) return cmp
                    i = si
                    j = sj
                } else {
                    if (cx != cy) return cx.compareTo(cy)
                    i++
                    j++
                }
            }
            val rest = x.length - i compareTo (y.length - j)
            return if (rest != 0) rest else a.compareTo(b)
        }
    }
}
