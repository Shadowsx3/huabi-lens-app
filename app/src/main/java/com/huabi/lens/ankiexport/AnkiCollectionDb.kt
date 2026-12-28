package com.huabi.lens.ankiexport

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.io.File

/** One normalised note row ready for the `notes` table. */
internal data class PreparedNote(
    val id: Long,
    val guid: String,
    val mid: Long,
    val modSec: Long,
    val usn: Int,
    val tags: String,
    val flds: String,
    val sfld: String,
    val csum: Long,
)

/** One normalised card row ready for the `cards` table. */
internal data class PreparedCard(
    val id: Long,
    val nid: Long,
    val did: Long,
    val ord: Int,
    val modSec: Long,
    val usn: Int,
    val type: Int,
    val queue: Int,
    val due: Int,
    val ivl: Int,
    val factor: Int,
    val reps: Int,
    val lapses: Int,
    val left: Int = 0,
    val odue: Int = 0,
    val odid: Long = 0L,
    val flags: Int = 0,
    val data: String = "",
)

/** Everything the `col` row needs besides the generated JSON blobs. */
internal data class CollectionMeta(
    val crtSec: Long,
    val modMs: Long,
    val scmMs: Long,
    val confJson: String,
    val modelsJson: String,
    val decksJson: String,
    val dconfJson: String,
    val tagsJson: String = "{}",
)

/**
 * Writes the schema-11 `collection.anki2` SQLite database with Android's
 * `SQLiteDatabase`. The schema is what Anki 2.1.x itself creates for a new
 * collection, minus `android_metadata` (dropped before closing so the
 * package contains only Anki's tables and indexes).
 */
internal object AnkiCollectionDb {

    private val SCHEMA = listOf(
        "CREATE TABLE col (id integer primary key, crt integer not null, mod integer not null, " +
            "scm integer not null, ver integer not null, dty integer not null, usn integer not null, " +
            "ls integer not null, conf text not null, models text not null, decks text not null, " +
            "dconf text not null, tags text not null)",
        "CREATE TABLE notes (id integer primary key, guid text not null, mid integer not null, " +
            "mod integer not null, usn integer not null, tags text not null, flds text not null, " +
            "sfld integer not null, csum integer not null, flags integer not null, data text not null)",
        "CREATE TABLE cards (id integer primary key, nid integer not null, did integer not null, " +
            "ord integer not null, mod integer not null, usn integer not null, type integer not null, " +
            "queue integer not null, due integer not null, ivl integer not null, factor integer not null, " +
            "reps integer not null, lapses integer not null, left integer not null, odue integer not null, " +
            "odid integer not null, flags integer not null, data text not null)",
        "CREATE TABLE revlog (id integer primary key, cid integer not null, usn integer not null, " +
            "ease integer not null, ivl integer not null, lastIvl integer not null, factor integer not null, " +
            "time integer not null, type integer not null)",
        "CREATE TABLE graves (usn integer not null, oid integer not null, type integer not null)",
    )

    private val INDEXES = listOf(
        "CREATE INDEX ix_notes_usn ON notes (usn)",
        "CREATE INDEX ix_cards_usn ON cards (usn)",
        "CREATE INDEX ix_revlog_usn ON revlog (usn)",
        "CREATE INDEX ix_cards_nid ON cards (nid)",
        "CREATE INDEX ix_cards_sched ON cards (did, queue, due)",
        "CREATE INDEX ix_revlog_cid ON revlog (cid)",
        "CREATE INDEX ix_notes_csum ON notes (csum)",
    )

    fun write(
        dbFile: File,
        meta: CollectionMeta,
        notes: List<PreparedNote>,
        cards: List<PreparedCard>,
    ) {
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()
        for (suffix in listOf("-journal", "-wal", "-shm")) {
            File(dbFile.path + suffix).delete()
        }
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            db.beginTransaction()
            try {
                for (sql in SCHEMA) db.execSQL(sql)
                for (sql in INDEXES) db.execSQL(sql)

                db.insertOrThrow(
                    "col", null,
                    ContentValues().apply {
                        put("id", 1L)
                        put("crt", meta.crtSec)
                        put("mod", meta.modMs)
                        put("scm", meta.scmMs)
                        put("ver", AnkiExportModel.SCHEMA_VERSION)
                        put("dty", 0)
                        put("usn", 0)
                        put("ls", 0)
                        put("conf", meta.confJson)
                        put("models", meta.modelsJson)
                        put("decks", meta.decksJson)
                        put("dconf", meta.dconfJson)
                        put("tags", meta.tagsJson)
                    },
                )

                for (note in notes) {
                    db.insertOrThrow(
                        "notes", null,
                        ContentValues().apply {
                            put("id", note.id)
                            put("guid", note.guid)
                            put("mid", note.mid)
                            put("mod", note.modSec)
                            put("usn", note.usn)
                            put("tags", note.tags)
                            put("flds", note.flds)
                            put("sfld", note.sfld)
                            put("csum", note.csum)
                            put("flags", 0)
                            put("data", "")
                        },
                    )
                }

                for (card in cards) {
                    db.insertOrThrow(
                        "cards", null,
                        ContentValues().apply {
                            put("id", card.id)
                            put("nid", card.nid)
                            put("did", card.did)
                            put("ord", card.ord)
                            put("mod", card.modSec)
                            put("usn", card.usn)
                            put("type", card.type)
                            put("queue", card.queue)
                            put("due", card.due)
                            put("ivl", card.ivl)
                            put("factor", card.factor)
                            put("reps", card.reps)
                            put("lapses", card.lapses)
                            put("left", card.left)
                            put("odue", card.odue)
                            put("odid", card.odid)
                            put("flags", card.flags)
                            put("data", card.data)
                        },
                    )
                }

                // Android's helper adds a locale table to every database it
                // creates; Anki has no use for it, so leave only Anki's tables.
                db.execSQL("DROP TABLE IF EXISTS android_metadata")
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        } finally {
            runCatching { db.close() }
        }
        for (suffix in listOf("-journal", "-wal", "-shm")) {
            File(dbFile.path + suffix).delete()
        }
    }
}
