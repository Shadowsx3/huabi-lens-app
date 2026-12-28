package com.huabi.lens.ankiexport

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * End-to-end checks for [AnkiExportWriter]: writes real `.apkg` files with
 * Android's SQLite, unzips them, opens `collection.anki2` and verifies the
 * schema-11 tables, deck/model JSON, notes, cards, media manifest and error
 * handling.
 */
@RunWith(RobolectricTestRunner::class)
class AnkiApkgWriterTest {

    private lateinit var root: File
    private lateinit var scratch: File
    private val now = 1_700_000_000_000L
    private val dayMs = 86_400_000L

    @Before
    fun setUp() {
        root = Files.createTempDirectory("apkg-test").toFile()
        scratch = File(root, "scratch").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    // ── Fixtures & helpers ───────────────────────────────────────────────

    private fun note(
        word: String = "食べる",
        reading: String = "たべる",
        meaning: String = "to eat",
        sentence: String = "ご飯を食べる。",
        language: String = "Japanese",
        source: String = "reader",
        tags: List<String> = listOf("huabi-lens", "lang::ja", "source::reader"),
        guidSeed: String? = "ja\u0000$word",
        schedule: AnkiExportSchedule? = null,
    ) = AnkiExportNote(
        fields = listOf(word, reading, meaning, sentence, language, source),
        tags = tags,
        guidSeed = guidSeed,
        schedule = schedule,
    )

    private fun readZip(file: File): LinkedHashMap<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        ZipInputStream(file.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                out[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }
        return out
    }

    private fun withCollection(bytes: ByteArray, block: (SQLiteDatabase) -> Unit) {
        val dbFile = File(root, "read-${UUID.randomUUID()}.anki2")
        dbFile.writeBytes(bytes)
        val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
        try {
            block(db)
        } finally {
            db.close()
        }
    }

    private fun SQLiteDatabase.each(sql: String, mapper: (Cursor) -> Unit) {
        rawQuery(sql, null).use { c ->
            while (c.moveToNext()) mapper(c)
        }
    }

    private fun SQLiteDatabase.count(table: String): Int =
        rawQuery("SELECT COUNT(*) FROM $table", null).use { c ->
            assertTrue(c.moveToFirst())
            c.getInt(0)
        }

    private fun SQLiteDatabase.colText(column: String): String =
        rawQuery("SELECT $column FROM col WHERE id = 1", null).use { c ->
            assertTrue(c.moveToFirst())
            c.getString(0)
        }

    private data class NoteRow(
        val id: Long,
        val guid: String,
        val mid: Long,
        val mod: Long,
        val usn: Int,
        val tags: String,
        val flds: List<String>,
        val sfld: String,
        val csum: Long,
        val flags: Int,
        val data: String,
    )

    private data class CardRow(
        val id: Long,
        val nid: Long,
        val did: Long,
        val ord: Int,
        val mod: Long,
        val usn: Int,
        val type: Int,
        val queue: Int,
        val due: Int,
        val ivl: Int,
        val factor: Int,
        val reps: Int,
        val lapses: Int,
        val left: Int,
        val odue: Int,
        val odid: Long,
        val flags: Int,
        val data: String,
    )

    private fun SQLiteDatabase.notes(): List<NoteRow> {
        val out = ArrayList<NoteRow>()
        each(
            "SELECT id, guid, mid, mod, usn, tags, flds, sfld, csum, flags, data FROM notes ORDER BY id",
        ) { c ->
            out += NoteRow(
                id = c.getLong(0),
                guid = c.getString(1),
                mid = c.getLong(2),
                mod = c.getLong(3),
                usn = c.getInt(4),
                tags = c.getString(5),
                flds = c.getString(6).split("\u001f"),
                sfld = c.getString(7),
                csum = c.getLong(8),
                flags = c.getInt(9),
                data = c.getString(10),
            )
        }
        return out
    }

    private fun SQLiteDatabase.cards(): List<CardRow> {
        val out = ArrayList<CardRow>()
        each(
            "SELECT id, nid, did, ord, mod, usn, type, queue, due, ivl, factor, reps, lapses, " +
                "left, odue, odid, flags, data FROM cards ORDER BY id",
        ) { c ->
            out += CardRow(
                id = c.getLong(0),
                nid = c.getLong(1),
                did = c.getLong(2),
                ord = c.getInt(3),
                mod = c.getLong(4),
                usn = c.getInt(5),
                type = c.getInt(6),
                queue = c.getInt(7),
                due = c.getInt(8),
                ivl = c.getInt(9),
                factor = c.getInt(10),
                reps = c.getInt(11),
                lapses = c.getInt(12),
                left = c.getInt(13),
                odue = c.getInt(14),
                odid = c.getLong(15),
                flags = c.getInt(16),
                data = c.getString(17),
            )
        }
        return out
    }

    private fun strings(array: JSONArray): List<String> =
        (0 until array.length()).map { array.getString(it) }

    private fun crtFor(nowMs: Long): Long {
        val zone = ZoneId.systemDefault()
        return Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate().atStartOfDay(zone).toEpochSecond()
    }

    // ── Schema, deck, model, notes, cards ────────────────────────────────

    @Test
    fun `writes a valid package with schema col deck model notes and cards`() {
        val out = File(root, "core.apkg")
        val request = AnkiExportRequest(
            deckName = "Japanese::Core",
            notes = listOf(
                note(),
                note(
                    word = "猫",
                    reading = "ねこ",
                    meaning = "cat",
                    sentence = "猫がいる。",
                    source = "emulator",
                    tags = listOf("huabi-lens", "lang::ja", "source::emulator"),
                ),
            ),
            nowMs = now,
        )
        val result = AnkiExportWriter.write(request, out, scratch)

        assertTrue(out.isFile)
        assertEquals(out, result.file)
        assertEquals(out.length(), result.sizeBytes)
        assertEquals("Japanese::Core", result.deckName)
        assertEquals("Huabi Lens", result.modelName)
        assertEquals(2, result.noteCount)
        assertEquals(2, result.cardCount)
        assertEquals(0, result.mediaCount)
        assertEquals(0, result.skippedNotes)
        assertTrue("no temp files left behind", scratch.listFiles().isNullOrEmpty())

        val entries = readZip(out)
        assertEquals(listOf("collection.anki2", "media"), entries.keys.toList())
        assertEquals(0, JSONObject(String(entries.getValue("media"), Charsets.UTF_8)).length())

        withCollection(entries.getValue("collection.anki2")) { db ->
            // Only Anki's tables survive; Android's android_metadata is gone.
            val tables = ArrayList<String>()
            db.each("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name") { c ->
                tables += c.getString(0)
            }
            assertEquals(listOf("cards", "col", "graves", "notes", "revlog"), tables)
            assertEquals(1, db.count("col"))
            assertEquals(0, db.count("revlog"))
            assertEquals(0, db.count("graves"))

            val conf = JSONObject(db.colText("conf"))
            val models = JSONObject(db.colText("models"))
            val decks = JSONObject(db.colText("decks"))
            val dconf = JSONObject(db.colText("dconf"))
            assertEquals("{}", db.colText("tags"))

            // ── col row ──
            db.rawQuery("SELECT ver, dty, usn, ls, crt, mod, scm FROM col WHERE id = 1", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(11, c.getInt(0))
                assertEquals(0, c.getInt(1))
                assertEquals(0, c.getInt(2))
                assertEquals(0, c.getInt(3))
                assertEquals(crtFor(now), c.getLong(4))
                assertEquals(now, c.getLong(5))
                assertEquals(now, c.getLong(6))
            }

            // ── model ──
            assertEquals(1, models.length())
            val modelId = models.keys().next().toLong()
            val model = models.getJSONObject(modelId.toString())
            assertEquals("Huabi Lens", model.getString("name"))
            assertEquals(0, model.getInt("type"))
            assertEquals(0, model.getInt("sortf"))
            assertEquals(now / 1000, model.getLong("mod"))
            val fields = model.getJSONArray("flds")
            assertEquals(6, fields.length())
            assertEquals(
                listOf("Word", "Reading", "Meaning", "Sentence", "Language", "Source"),
                (0 until fields.length()).map { fields.getJSONObject(it).getString("name") },
            )
            (0 until fields.length()).forEach { i ->
                assertEquals(i, fields.getJSONObject(i).getInt("ord"))
            }
            val templates = model.getJSONArray("tmpls")
            assertEquals(1, templates.length())
            val template = templates.getJSONObject(0)
            assertEquals(0, template.getInt("ord"))
            assertTrue(template.getString("qfmt").contains("{{Word}}"))
            assertTrue(template.getString("qfmt").contains("{{Reading}}"))
            assertTrue(template.getString("afmt").contains("{{Meaning}}"))
            assertTrue(template.getString("afmt").contains("{{Sentence}}"))
            assertTrue(template.getString("afmt").contains("id=\"answer\""))
            val css = model.getString("css")
            assertTrue(css.contains(".card"))
            assertTrue(css.contains(".hl-word"))
            assertTrue(css.contains("nightMode"))
            assertFalse("no em dash in card CSS", css.contains('\u2014'))
            assertEquals(1, model.getJSONArray("req").length())

            // ── decks ──
            assertEquals("Default", decks.getJSONObject("1").getString("name"))
            val deckId = decks.keys().asSequence().map { it.toLong() }.first { it != 1L }
            val deck = decks.getJSONObject(deckId.toString())
            assertEquals("Japanese::Core", deck.getString("name"))
            assertEquals(1, deck.getInt("conf"))
            assertEquals(0, deck.getInt("dyn"))
            assertEquals("Default", dconf.getJSONObject("1").getString("name"))
            assertEquals(2500, dconf.getJSONObject("1").getJSONObject("new").getInt("initialFactor"))

            // ── conf ──
            assertEquals(deckId, conf.getLong("curDeck"))
            assertEquals(modelId, conf.getLong("curModel"))
            assertEquals(3, conf.getInt("nextPos"))
            assertEquals(listOf("1"), conf.getJSONArray("activeDecks").let { strings(it) })

            // ── notes ──
            val notes = db.notes()
            assertEquals(2, notes.size)
            val first = notes[0]
            assertEquals(
                listOf("食べる", "たべる", "to eat", "ご飯を食べる。", "Japanese", "reader"),
                first.flds,
            )
            assertEquals(" huabi-lens lang::ja source::reader ", first.tags)
            assertEquals("食べる", first.sfld)
            assertEquals(AnkiExportFormat.fieldChecksum("食べる"), first.csum)
            assertEquals(modelId, first.mid)
            assertEquals(now / 1000, first.mod)
            assertEquals(-1, first.usn)
            assertEquals(0, first.flags)
            assertEquals("", first.data)
            assertEquals("猫", notes[1].sfld)
            assertEquals(" huabi-lens lang::ja source::emulator ", notes[1].tags)
            assertTrue(first.guid.isNotEmpty())
            assertNotEquals(first.guid, notes[1].guid)

            // ── cards ──
            val cards = db.cards()
            assertEquals(2, cards.size)
            assertEquals(setOf(first.id, notes[1].id), cards.map { it.nid }.toSet())
            cards.sortedBy { it.due }.forEachIndexed { index, card ->
                assertEquals(deckId, card.did)
                assertEquals(0, card.ord)
                assertEquals(now / 1000, card.mod)
                assertEquals(-1, card.usn)
                assertEquals(0, card.type)
                assertEquals(0, card.queue)
                assertEquals(index + 1, card.due)
                assertEquals(0, card.ivl)
                assertEquals(0, card.factor)
                assertEquals(0, card.reps)
                assertEquals(0, card.lapses)
                assertEquals(0, card.left)
                assertEquals(0, card.odue)
                assertEquals(0L, card.odid)
                assertEquals(0, card.flags)
                assertEquals("", card.data)
            }
        }
    }

    @Test
    fun `deck named Default uses the existing default deck row`() {
        val out = File(root, "default.apkg")
        val result = AnkiExportWriter.write(
            AnkiExportRequest(deckName = "default", notes = listOf(note()), nowMs = now),
            out,
            scratch,
        )
        assertEquals("Default", result.deckName)
        val entries = readZip(out)
        withCollection(entries.getValue("collection.anki2")) { db ->
            val decks = JSONObject(db.colText("decks"))
            assertEquals(1, decks.length())
            assertEquals("Default", decks.getJSONObject("1").getString("name"))
            assertEquals(1L, db.cards().single().did)
        }
    }

    @Test
    fun `blank deck names fall back to Huabi Lens and unsafe names are cleaned`() {
        val out = File(root, "fallback.apkg")
        val result = AnkiExportWriter.write(
            AnkiExportRequest(deckName = "   ", notes = listOf(note()), nowMs = now),
            out,
            scratch,
        )
        assertEquals("Huabi Lens", result.deckName)
        val entries = readZip(out)
        withCollection(entries.getValue("collection.anki2")) { db ->
            val decks = JSONObject(db.colText("decks"))
            val names = decks.keys().asSequence().map { decks.getJSONObject(it).getString("name") }.toList()
            assertTrue("Huabi Lens" in names)
        }

        val out2 = File(root, "clean.apkg")
        val cleaned = AnkiExportWriter.write(
            AnkiExportRequest(deckName = "  My<Deck>/?  ", notes = listOf(note()), nowMs = now),
            out2,
            scratch,
        )
        assertEquals("My Deck", cleaned.deckName)
    }

    // ── Fields, escaping, media ──────────────────────────────────────────

    @Test
    fun `escapes field HTML and bundles media with a numbered manifest`() {
        val imageBytes = ByteArray(64) { it.toByte() }
        val audioBytes = ByteArray(128) { (it * 3).toByte() }
        val thirdBytes = "third".toByteArray()
        val request = AnkiExportRequest(
            deckName = "Media Deck",
            notes = listOf(
                AnkiExportNote(
                    fields = listOf(
                        "a<b>&\"'",
                        "x\ny",
                        "see {{img:cat pic.png}}",
                        "Listen {{sound:meow 1.mp3}} and [sound:meow 1.mp3]",
                        "Japanese",
                        "word log",
                    ),
                    tags = listOf("huabi-lens"),
                    guidSeed = "media-test",
                ),
            ),
            media = listOf(
                AnkiExportMedia("cat pic.png", imageBytes),
                AnkiExportMedia("meow 1.mp3", audioBytes),
                AnkiExportMedia("meow 1.mp3", audioBytes), // exact duplicate: dropped
                AnkiExportMedia("dir/evil?.png", thirdBytes),
            ),
            nowMs = now,
        )
        val out = File(root, "media.apkg")
        val result = AnkiExportWriter.write(request, out, scratch)

        assertEquals(3, result.mediaCount)
        assertEquals(1, result.noteCount)
        assertEquals(1, result.cardCount)

        val entries = readZip(out)
        assertEquals(listOf("collection.anki2", "media", "0", "1", "2"), entries.keys.toList())
        val manifest = JSONObject(String(entries.getValue("media"), Charsets.UTF_8))
        assertEquals(
            mapOf("0" to "cat_pic.png", "1" to "meow_1.mp3", "2" to "evil_.png"),
            manifest.keys().asSequence().associateWith { manifest.getString(it) },
        )
        assertTrue(entries.getValue("0").contentEquals(imageBytes))
        assertTrue(entries.getValue("1").contentEquals(audioBytes))
        assertTrue(entries.getValue("2").contentEquals(thirdBytes))
        assertFalse("no entry uses the raw directory path", entries.containsKey("dir/evil?.png"))

        withCollection(entries.getValue("collection.anki2")) { db ->
            val fields = db.notes().single().flds
            assertEquals(6, fields.size)
            assertEquals("a&lt;b&gt;&amp;&quot;&#39;", fields[0])
            assertEquals("x<br>y", fields[1])
            assertEquals("see <img src=\"cat_pic.png\">", fields[2])
            assertEquals("Listen [sound:meow_1.mp3] and [sound:meow_1.mp3]", fields[3])
            assertEquals("Japanese", fields[4])
            assertEquals("word log", fields[5])
            val note = db.notes().single()
            assertEquals("a<b>&\"'", note.sfld)
            assertEquals(AnkiExportFormat.fieldChecksum("a<b>&\"'"), note.csum)
        }
    }

    @Test
    fun `same-named media with different bytes get a numbered suffix`() {
        val firstBytes = byteArrayOf(1, 2, 3, 4)
        val secondBytes = byteArrayOf(9, 8, 7)
        val out = File(root, "collide.apkg")
        val result = AnkiExportWriter.write(
            AnkiExportRequest(
                deckName = "Collision",
                notes = listOf(note(meaning = "{{img:pic.png}}")),
                media = listOf(
                    AnkiExportMedia("pic.png", firstBytes),
                    AnkiExportMedia("pic.png", secondBytes),
                ),
                nowMs = now,
            ),
            out,
            scratch,
        )
        assertEquals(2, result.mediaCount)
        val entries = readZip(out)
        val manifest = JSONObject(String(entries.getValue("media"), Charsets.UTF_8))
        assertEquals("pic.png", manifest.getString("0"))
        assertEquals("pic-2.png", manifest.getString("1"))
        assertTrue(entries.getValue("0").contentEquals(firstBytes))
        assertTrue(entries.getValue("1").contentEquals(secondBytes))
        withCollection(entries.getValue("collection.anki2")) { db ->
            assertEquals("<img src=\"pic.png\">", db.notes().single().flds[2])
        }
    }

    // ── GUIDs ────────────────────────────────────────────────────────────

    @Test
    fun `guids are unique within a package and stable across identical exports`() {
        val request = AnkiExportRequest(
            deckName = "Stable",
            notes = listOf(
                note(word = "同じ", guidSeed = "dup"),
                note(word = "同じ", guidSeed = "dup"),
                note(word = "同じ", guidSeed = null),
                note(word = "同じ", guidSeed = null),
            ),
            nowMs = now,
        )
        val first = File(root, "first.apkg")
        val second = File(root, "second.apkg")
        AnkiExportWriter.write(request, first, scratch)
        AnkiExportWriter.write(request, second, scratch)

        fun guids(file: File): List<String> {
            val entries = readZip(file)
            var out: List<String> = emptyList()
            withCollection(entries.getValue("collection.anki2")) { db -> out = db.notes().map { it.guid } }
            return out
        }

        val guidsA = guids(first)
        val guidsB = guids(second)
        assertEquals(4, guidsA.size)
        assertEquals("all GUIDs unique", 4, guidsA.toSet().size)
        assertEquals("same request, same GUIDs", guidsA, guidsB)
        assertTrue(guidsA.all { it.isNotBlank() })
    }

    // ── Scheduling ───────────────────────────────────────────────────────

    @Test
    fun `maps schedules to Anki card columns and can drop or flatten scheduling`() {
        val dueReview = now + 3 * dayMs
        val learningDue = now + 600_000L
        val notes = listOf(
            note(word = "new"),
            note(
                word = "review",
                schedule = AnkiExportSchedule(
                    state = AnkiExportCardState.REVIEW,
                    dueAtMs = dueReview,
                    intervalDays = 5.6f,
                    ease = 2.36f,
                    repetitions = 4,
                    lapses = 1,
                ),
            ),
            note(
                word = "review-suspended",
                schedule = AnkiExportSchedule(
                    state = AnkiExportCardState.REVIEW,
                    dueAtMs = dueReview,
                    intervalDays = 10f,
                    ease = 2.5f,
                    repetitions = 2,
                    suspended = true,
                ),
            ),
            note(
                word = "new-suspended",
                schedule = AnkiExportSchedule(state = AnkiExportCardState.NEW, suspended = true),
            ),
            note(
                word = "learning",
                schedule = AnkiExportSchedule(
                    state = AnkiExportCardState.LEARNING,
                    dueAtMs = learningDue,
                    ease = 2.3f,
                ),
            ),
            note(
                word = "relearning-suspended",
                schedule = AnkiExportSchedule(
                    state = AnkiExportCardState.RELEARNING,
                    dueAtMs = learningDue,
                    ease = 1.8f,
                    lapses = 2,
                    suspended = true,
                ),
            ),
        )

        // 1. Keep everything.
        val keepFile = File(root, "keep.apkg")
        val keep = AnkiExportWriter.write(
            AnkiExportRequest(deckName = "Sched", notes = notes, nowMs = now),
            keepFile,
            scratch,
        )
        assertEquals(6, keep.noteCount)
        assertEquals(6, keep.cardCount)
        withCollection(readZip(keepFile).getValue("collection.anki2")) { db ->
            val cards = db.cards()
            assertEquals(6, cards.size)
            val byId = db.notes().associate { it.flds[0] to it.id }
            fun card(word: String) = cards.single { it.nid == byId.getValue(word) }

            val new = card("new")
            assertEquals(0, new.type)
            assertEquals(0, new.queue)
            assertEquals(1, new.due)
            assertEquals(0, new.factor)
            assertEquals(0, new.ivl)

            val review = card("review")
            assertEquals(2, review.type)
            assertEquals(2, review.queue)
            assertEquals(3, review.due)
            assertEquals(6, review.ivl)
            assertEquals(2360, review.factor)
            assertEquals(4, review.reps)
            assertEquals(1, review.lapses)

            val suspendedReview = card("review-suspended")
            assertEquals(2, suspendedReview.type)
            assertEquals(-1, suspendedReview.queue)
            assertEquals(3, suspendedReview.due)
            assertEquals(10, suspendedReview.ivl)
            assertEquals(2500, suspendedReview.factor)
            assertEquals(2, suspendedReview.reps)

            val suspendedNew = card("new-suspended")
            assertEquals(0, suspendedNew.type)
            assertEquals(-1, suspendedNew.queue)
            assertEquals(2, suspendedNew.due)

            val learning = card("learning")
            assertEquals(1, learning.type)
            assertEquals(1, learning.queue)
            assertEquals((learningDue / 1000L).toInt(), learning.due)
            assertEquals(0, learning.ivl)
            assertEquals(2300, learning.factor)

            val relearning = card("relearning-suspended")
            assertEquals(3, relearning.type)
            assertEquals(-1, relearning.queue)
            assertEquals((learningDue / 1000L).toInt(), relearning.due)
            assertEquals(1800, relearning.factor)
            assertEquals(2, relearning.lapses)

            val conf = JSONObject(db.colText("conf"))
            assertEquals(3, conf.getInt("nextPos"))
        }

        // 2. Suspended notes are skipped when excluded.
        val noSuspendedFile = File(root, "nosusp.apkg")
        val noSuspended = AnkiExportWriter.write(
            AnkiExportRequest(deckName = "Sched", notes = notes, includeSuspended = false, nowMs = now),
            noSuspendedFile,
            scratch,
        )
        assertEquals(3, noSuspended.noteCount)
        assertEquals(3, noSuspended.cardCount)
        assertEquals(3, noSuspended.skippedNotes)
        withCollection(readZip(noSuspendedFile).getValue("collection.anki2")) { db ->
            val words = db.notes().map { it.flds[0] }
            assertEquals(listOf("new", "review", "learning"), words)
            assertEquals(2, JSONObject(db.colText("conf")).getInt("nextPos"))
        }

        // 3. Scheduling off: every card is new, but suspended cards stay suspended.
        val flatFile = File(root, "flat.apkg")
        AnkiExportWriter.write(
            AnkiExportRequest(deckName = "Sched", notes = notes, preserveScheduling = false, nowMs = now),
            flatFile,
            scratch,
        )
        withCollection(readZip(flatFile).getValue("collection.anki2")) { db ->
            val cards = db.cards().sortedBy { it.due }
            assertEquals(6, cards.size)
            assertEquals((1..6).toList(), cards.map { it.due })
            assertTrue(cards.all { it.type == 0 && it.ivl == 0 && it.factor == 0 })
            assertEquals(3, cards.count { it.queue == -1 })
            assertEquals(7, JSONObject(db.colText("conf")).getInt("nextPos"))
        }
    }

    // ── Reverse cards ────────────────────────────────────────────────────

    @Test
    fun `reverse cards are only created for notes that have a meaning`() {
        val notes = listOf(
            note(word = "食べる", meaning = "to eat"),
            note(word = "猫", meaning = "", sentence = "猫がいる。"),
            AnkiExportNote(
                fields = listOf("犬", "いぬ"),
                tags = listOf("huabi-lens"),
                guidSeed = "ja\u0000犬",
            ),
        )
        assertEquals(4, AnkiExportWriter.plannedCardCount(notes, reverseCards = true))
        assertEquals(3, AnkiExportWriter.plannedCardCount(notes, reverseCards = false))

        val out = File(root, "reverse.apkg")
        val result = AnkiExportWriter.write(
            AnkiExportRequest(
                deckName = "Two Way",
                notes = notes,
                reverseCards = true,
                nowMs = now,
            ),
            out,
            scratch,
        )
        assertEquals(3, result.noteCount)
        assertEquals(4, result.cardCount)
        assertEquals("Huabi Lens (Reversed)", result.modelName)
        withCollection(readZip(out).getValue("collection.anki2")) { db ->
            val model = JSONObject(db.colText("models")).getJSONObject(
                JSONObject(db.colText("models")).keys().next(),
            )
            val templates = model.getJSONArray("tmpls")
            assertEquals(2, templates.length())
            assertEquals(1, templates.getJSONObject(1).getInt("ord"))
            assertTrue(templates.getJSONObject(1).getString("qfmt").contains("{{Meaning}}"))
            assertTrue(templates.getJSONObject(1).getString("afmt").contains("{{Word}}"))
            assertEquals(2, model.getJSONArray("req").length())
            assertEquals(6, model.getJSONArray("flds").length())

            val byWord = db.notes().associate { it.flds[0] to it.id }
            val cards = db.cards()
            assertEquals(4, cards.size)
            assertEquals(listOf(0, 1), cards.filter { it.nid == byWord.getValue("食べる") }.map { it.ord }.sorted())
            assertEquals(listOf(0), cards.filter { it.nid == byWord.getValue("猫") }.map { it.ord })
            assertEquals(listOf(0), cards.filter { it.nid == byWord.getValue("犬") }.map { it.ord })
            // Every new card still gets its own position.
            assertEquals(listOf(1, 2, 3, 4), cards.map { it.due }.sorted())
            // The two-card note shares one note GUID across both cards.
            assertEquals(3, db.notes().size)
        }
    }

    @Test
    fun `custom model name is honored and padded fields produce six columns`() {
        val out = File(root, "custom.apkg")
        val result = AnkiExportWriter.write(
            AnkiExportRequest(
                deckName = "Custom",
                modelName = "My <Model>",
                notes = listOf(AnkiExportNote(fields = listOf("only word"), guidSeed = "s")),
                nowMs = now,
            ),
            out,
            scratch,
        )
        assertEquals("My Model", result.modelName)
        withCollection(readZip(out).getValue("collection.anki2")) { db ->
            val notes = db.notes()
            assertEquals(6, notes.single().flds.size)
            assertEquals("only word", notes.single().flds[0])
            assertEquals(listOf("", "", "", "", ""), notes.single().flds.drop(1))
            assertEquals("only word", notes.single().sfld)
        }
    }

    // ── Empty, blank, large inputs ───────────────────────────────────────

    @Test
    fun `empty requests fail cleanly without leaving files`() {
        val out = File(root, "empty.apkg")
        val error = assertThrows(AnkiExportException::class.java) {
            AnkiExportWriter.write(AnkiExportRequest(deckName = "Empty", notes = emptyList(), nowMs = now), out, scratch)
        }
        assertEquals(AnkiExportErrorKind.EMPTY, error.kind)
        assertFalse(out.exists())
        assertTrue(scratch.listFiles().isNullOrEmpty())

        val blankError = assertThrows(AnkiExportException::class.java) {
            AnkiExportWriter.write(
                AnkiExportRequest(deckName = "Empty", notes = listOf(AnkiExportNote(fields = listOf(" ", "\n", "")))),
                out,
                scratch,
            )
        }
        assertEquals(AnkiExportErrorKind.EMPTY, blankError.kind)
        assertFalse(out.exists())
        assertTrue(scratch.listFiles().isNullOrEmpty())

        val streamError = assertThrows(AnkiExportException::class.java) {
            AnkiExportWriter.writeToStream(
                AnkiExportRequest(deckName = "Empty", notes = emptyList(), nowMs = now),
                ByteArrayOutputStream(),
                scratch,
            )
        }
        assertEquals(AnkiExportErrorKind.EMPTY, streamError.kind)
    }

    @Test
    fun `blank notes are skipped and reported`() {
        val out = File(root, "mixed.apkg")
        val result = AnkiExportWriter.write(
            AnkiExportRequest(
                deckName = "Mixed",
                notes = listOf(
                    note(word = "残る"),
                    AnkiExportNote(fields = emptyList()),
                    AnkiExportNote(fields = listOf("  ", "")),
                ),
                nowMs = now,
            ),
            out,
            scratch,
        )
        assertEquals(1, result.noteCount)
        assertEquals(1, result.cardCount)
        assertEquals(2, result.skippedNotes)
        withCollection(readZip(out).getValue("collection.anki2")) { db ->
            assertEquals(1, db.notes().size)
            assertEquals("残る", db.notes().single().flds[0])
        }
    }

    @Test
    fun `large input keeps counts guids and database integrity`() {
        val total = 1000
        val notes = (0 until total).map { i ->
            note(
                word = "語$i",
                reading = "ご$i",
                meaning = "word number $i",
                sentence = "これは語${i}です。",
                guidSeed = "ja\u0000語$i",
            )
        }
        val out = File(root, "large.apkg")
        val result = AnkiExportWriter.write(
            AnkiExportRequest(deckName = "Large", notes = notes, nowMs = now),
            out,
            scratch,
        )
        assertEquals(total, result.noteCount)
        assertEquals(total, result.cardCount)
        assertTrue(out.length() > 10_000)
        assertTrue(scratch.listFiles().isNullOrEmpty())
        withCollection(readZip(out).getValue("collection.anki2")) { db ->
            assertEquals(total, db.count("notes"))
            assertEquals(total, db.count("cards"))
            val noteRows = db.notes()
            assertEquals(total, noteRows.map { it.guid }.toSet().size)
            assertEquals(total, noteRows.map { it.id }.toSet().size)
            val cards = db.cards()
            assertEquals(total, cards.map { it.due }.toSet().size)
            assertEquals(1, cards.minOf { it.due })
            assertEquals(total, cards.maxOf { it.due })
            db.rawQuery("PRAGMA integrity_check", null).use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("ok", c.getString(0))
            }
        }
    }

    // ── Stream writing ───────────────────────────────────────────────────

    @Test
    fun `writeToStream emits a complete package and fails cleanly on a closed stream`() {
        val request = AnkiExportRequest(deckName = "Stream", notes = listOf(note()), nowMs = now)
        val buffer = ByteArrayOutputStream()
        val summary = AnkiExportWriter.writeToStream(request, buffer, scratch)
        assertEquals(1, summary.noteCount)
        assertEquals(1, summary.cardCount)
        assertEquals(buffer.size().toLong(), summary.sizeBytes)
        assertTrue(scratch.listFiles().isNullOrEmpty())

        val streamedFile = File(root, "streamed.apkg").apply { writeBytes(buffer.toByteArray()) }
        val entries = readZip(streamedFile)
        assertEquals(listOf("collection.anki2", "media"), entries.keys.toList())
        withCollection(entries.getValue("collection.anki2")) { db ->
            assertEquals(1, db.count("notes"))
            assertEquals(1, db.count("cards"))
        }

        val closedTarget = File(root, "closed.apkg")
        val closedStream = FileOutputStream(closedTarget).apply { close() }
        val error = assertThrows(AnkiExportException::class.java) {
            AnkiExportWriter.writeToStream(request, closedStream, scratch)
        }
        assertEquals(AnkiExportErrorKind.WRITE_FAILED, error.kind)
        assertTrue("temporary package cleaned up after stream failure", scratch.listFiles().isNullOrEmpty())
    }

    @Test
    fun `writing over an existing output replaces it`() {
        val out = File(root, "replace.apkg")
        AnkiExportWriter.write(AnkiExportRequest(deckName = "One", notes = listOf(note()), nowMs = now), out, scratch)
        val firstSize = out.length()
        val second = AnkiExportWriter.write(
            AnkiExportRequest(
                deckName = "Two",
                notes = (0 until 40).map { note(word = "語$it", guidSeed = "g$it") },
                nowMs = now,
            ),
            out,
            scratch,
        )
        assertEquals(40, second.noteCount)
        assertEquals(out.length(), second.sizeBytes)
        assertTrue(out.length() > firstSize)
        withCollection(readZip(out).getValue("collection.anki2")) { db ->
            assertEquals(40, db.count("notes"))
            assertNotNull(db.colText("decks"))
        }
        assertNull(scratch.listFiles()?.firstOrNull())
    }

    // ── Cloze notes and named decks ──────────────────────────────────────

    private fun clozeNote(
        word: String = "東京",
        reading: String = "とうきょう",
        meaning: String = "Tokyo",
        sentence: String = "",
        language: String = "Japanese",
        source: String = "manual",
        clozeText: String = "{{c1::東京}}は日本の首都です。",
        tags: List<String> = listOf("huabi-lens", "lang::ja", "source::manual", "kind::cloze"),
        guidSeed: String? = "ja\u0000cloze\u0000東京",
        deckName: String? = null,
        schedule: AnkiExportSchedule? = null,
    ) = AnkiExportNote(
        fields = listOf(word, reading, meaning, sentence, language, source),
        tags = tags,
        guidSeed = guidSeed,
        schedule = schedule,
        kind = AnkiExportNoteKind.CLOZE,
        clozeText = clozeText,
        deckName = deckName,
    )

    private fun SQLiteDatabase.modelRows(): List<JSONObject> {
        val models = JSONObject(colText("models"))
        return models.keys().asSequence().map { models.getJSONObject(it) }.toList()
    }

    private fun SQLiteDatabase.assertIntegrity() {
        rawQuery("PRAGMA integrity_check", null).use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("ok", c.getString(0))
        }
    }

    @Test
    fun `cloze notes use a real Anki cloze model and emit one card per cloze number`() {
        val out = File(root, "cloze.apkg")
        val request = AnkiExportRequest(
            deckName = "Cloze Deck",
            notes = listOf(
                clozeNote(
                    word = "東京",
                    clozeText = "{{c1::東京}}は日本の首都です。",
                    sentence = "Capital of Japan",
                ),
                clozeNote(
                    word = "食べる",
                    reading = "たべる",
                    meaning = "to eat",
                    clozeText = "ご飯を{{c1::食べる}}。{{c2::毎日}}{{c1::食べる::たべる}}。",
                    guidSeed = "ja\u0000cloze\u0000食べる",
                ),
            ),
            nowMs = now,
        )
        val result = AnkiExportWriter.write(request, out, scratch)
        assertEquals(2, result.noteCount)
        assertEquals(3, result.cardCount)
        assertEquals(1, result.deckCount)
        assertEquals("Huabi Lens Cloze", result.modelName)
        assertEquals("Cloze Deck", result.deckName)
        assertTrue(scratch.listFiles().isNullOrEmpty())

        val entries = readZip(out)
        assertEquals(listOf("collection.anki2", "media"), entries.keys.toList())
        withCollection(entries.getValue("collection.anki2")) { db ->
            db.assertIntegrity()
            val clozeModelId = AnkiExportFormat.stableId(
                "model",
                AnkiExportFormat.CLOZE_MODEL_NAME + "\u0000cloze",
            )
            val models = db.modelRows()
            assertEquals("cloze-only export ships just the cloze model", 1, models.size)
            val model = models.single()
            assertEquals(clozeModelId, model.getLong("id"))
            assertEquals("Huabi Lens Cloze", model.getString("name"))
            assertEquals(1, model.getInt("type"))
            assertEquals(0, model.getInt("sortf"))
            val fields = model.getJSONArray("flds")
            assertEquals(2, fields.length())
            assertEquals(listOf("Text", "Back Extra"), (0 until fields.length()).map { fields.getJSONObject(it).getString("name") })
            assertEquals(listOf(0, 1), (0 until fields.length()).map { fields.getJSONObject(it).getInt("ord") })
            val templates = model.getJSONArray("tmpls")
            assertEquals(1, templates.length())
            val template = templates.getJSONObject(0)
            assertEquals(0, template.getInt("ord"))
            assertTrue(template.getString("qfmt").contains("{{cloze:Text}}"))
            assertTrue(template.getString("afmt").contains("{{cloze:Text}}"))
            assertTrue(template.getString("afmt").contains("{{Back Extra}}"))
            val req = model.getJSONArray("req")
            assertEquals(1, req.length())
            assertEquals("any", req.getJSONArray(0).getString(1))
            assertEquals(0, req.getJSONArray(0).getJSONArray(2).getInt(0))
            assertTrue(model.getString("css").contains(".cloze"))
            assertFalse("no em dash in cloze CSS", model.getString("css").contains('\u2014'))

            val conf = JSONObject(db.colText("conf"))
            assertEquals(clozeModelId, conf.getLong("curModel"))
            val deckId = AnkiExportFormat.stableId("deck", "Cloze Deck")
            assertEquals(deckId, conf.getLong("curDeck"))
            val decks = JSONObject(db.colText("decks"))
            assertEquals("Default", decks.getJSONObject("1").getString("name"))
            assertEquals("Cloze Deck", decks.getJSONObject(deckId.toString()).getString("name"))

            val notes = db.notes()
            assertEquals(2, notes.size)
            val first = notes[0]
            assertEquals(clozeModelId, first.mid)
            assertEquals(2, first.flds.size)
            assertEquals("{{c1::東京}}は日本の首都です。", first.flds[0])
            assertTrue(first.flds[1].contains("<div class=\"hl-reading\">とうきょう</div>"))
            assertTrue(first.flds[1].contains("<div class=\"hl-meaning\">Tokyo</div>"))
            assertTrue(first.flds[1].contains("<div class=\"hl-sentence\">Capital of Japan</div>"))
            assertTrue(first.flds[1].contains("<div class=\"hl-source\">manual</div>"))
            assertEquals(" huabi-lens lang::ja source::manual kind::cloze ", first.tags)
            assertEquals("東京は日本の首都です。", first.sfld)
            assertEquals(AnkiExportFormat.fieldChecksum("東京は日本の首都です。"), first.csum)

            val second = notes[1]
            assertEquals(
                "ご飯を{{c1::食べる}}。{{c2::毎日}}{{c1::食べる::たべる}}。",
                second.flds[0],
            )
            assertEquals("ご飯を食べる。毎日食べる。", second.sfld)

            val cards = db.cards()
            assertEquals(3, cards.size)
            val firstCards = cards.filter { it.nid == first.id }
            assertEquals(listOf(0), firstCards.map { it.ord })
            val multiCards = cards.filter { it.nid == second.id }.sortedBy { it.ord }
            assertEquals("c1/c2 produce ords 0 and 1, repeated c1 stays one card", listOf(0, 1), multiCards.map { it.ord })
            assertEquals(listOf(1, 2, 3), cards.map { it.due }.sorted())
            assertTrue(cards.all { it.did == deckId && it.type == 0 && it.queue == 0 && it.ivl == 0 })
            assertTrue(cards.all { it.factor == 0 && it.reps == 0 && it.lapses == 0 })
        }
    }

    @Test
    fun `cloze text escapes HTML while preserving cloze syntax and non-latin script`() {
        val out = File(root, "cloze-escape.apkg")
        val raw = "5 < 10 & \"ฉัน{{c1::กิน}}ข้าว\" {{c2::東京::hint <x>}} {{c0::ignored}}"
        val request = AnkiExportRequest(
            deckName = "Escapes",
            notes = listOf(
                AnkiExportNote(
                    fields = listOf("กิน", "kin", "to eat <food>", "note with <tag> & stuff", "Thai", "reader"),
                    tags = listOf("huabi-lens", "lang::th", "source::reader", "kind::cloze"),
                    guidSeed = "cloze-escape",
                    kind = AnkiExportNoteKind.CLOZE,
                    clozeText = raw,
                ),
            ),
            nowMs = now,
        )
        val result = AnkiExportWriter.write(request, out, scratch)
        assertEquals(1, result.noteCount)
        assertEquals(2, result.cardCount)
        withCollection(readZip(out).getValue("collection.anki2")) { db ->
            db.assertIntegrity()
            val note = db.notes().single()
            assertEquals(
                "5 &lt; 10 &amp; &quot;ฉัน{{c1::กิน}}ข้าว&quot; " +
                    "{{c2::東京::hint &lt;x&gt;}} &#123;{c0::ignored}&#125;",
                note.flds[0],
            )
            assertTrue(note.flds[1].contains("<div class=\"hl-reading\">kin</div>"))
            assertTrue(note.flds[1].contains("to eat &lt;food&gt;"))
            assertTrue(note.flds[1].contains("note with &lt;tag&gt; &amp; stuff"))
            assertTrue(note.flds[1].contains("<div class=\"hl-source\">reader</div>"))
            // c0 never produces a card; c1 -> ord 0, c2 -> ord 1.
            val cards = db.cards().sortedBy { it.ord }
            assertEquals(listOf(0, 1), cards.map { it.ord })
            assertEquals(listOf(1, 2), cards.map { it.due })
            val stripped = "5 < 10 & \"ฉันกินข้าว\" 東京 ignored"
            assertEquals(AnkiExportFormat.plainText(stripped), note.sfld)
        }
    }

    @Test
    fun `cloze note without a valid deletion degrades to a basic note`() {
        val out = File(root, "degrade.apkg")
        val request = AnkiExportRequest(
            deckName = "Degrade",
            notes = listOf(
                AnkiExportNote(
                    fields = listOf("猫", "ねこ", "cat", "猫がいる。", "Japanese", "reader"),
                    tags = listOf("huabi-lens", "lang::ja"),
                    guidSeed = "degrade",
                    kind = AnkiExportNoteKind.CLOZE,
                    clozeText = "plain sentence with {{c0::no}} deletion and {{c999::none}}",
                ),
            ),
            nowMs = now,
        )
        // Preview/count API agrees with the writer: the degraded note is basic.
        assertEquals(1, AnkiExportWriter.plannedCardCount(request.notes, reverseCards = false))
        assertEquals(2, AnkiExportWriter.plannedCardCount(request.notes, reverseCards = true))
        val result = AnkiExportWriter.write(request, out, scratch)
        assertEquals(1, result.noteCount)
        assertEquals(1, result.cardCount)
        assertEquals("Huabi Lens", result.modelName)
        withCollection(readZip(out).getValue("collection.anki2")) { db ->
            val model = db.modelRows().single()
            assertEquals(0, model.getInt("type"))
            assertEquals(6, model.getJSONArray("flds").length())
            val note = db.notes().single()
            assertEquals(6, note.flds.size)
            assertEquals(listOf("猫", "ねこ", "cat", "猫がいる。", "Japanese", "reader"), note.flds)
            val card = db.cards().single()
            assertEquals(0, card.ord)
        }
    }

    @Test
    fun `mixed basic cloze and multiple named decks share one archive deterministically`() {
        val notes = listOf(
            note(word = "食べる", meaning = "to eat", guidSeed = "s-basic"),
            note(word = "猫", meaning = "cat", guidSeed = "s-core", tags = listOf("huabi-lens")).copy(deckName = "Core::Vocabulary"),
            clozeNote(
                word = "東京",
                meaning = "Tokyo",
                clozeText = "{{c1::東京}}は{{c3::首都}}です。",
                guidSeed = "s-core-cloze",
                deckName = "Core::Vocabulary",
            ),
            clozeNote(
                word = "犬",
                reading = "いぬ",
                meaning = "dog",
                clozeText = "{{c1::犬}}がいる。",
                guidSeed = "s-reading-cloze",
                deckName = "Reading",
            ),
            note(word = "水", meaning = "water", guidSeed = "s-default", tags = listOf("huabi-lens")).copy(deckName = "Default"),
        )
        val request = AnkiExportRequest(deckName = "My Deck", notes = notes, nowMs = now)
        val out = File(root, "mixed-decks.apkg")
        val result = AnkiExportWriter.write(request, out, scratch)
        assertEquals(5, result.noteCount)
        assertEquals("c1/c3 cloze gives 2 cards, others 1", 1 + 1 + 2 + 1 + 1, result.cardCount)
        assertEquals(4, result.deckCount)
        assertEquals("My Deck", result.deckName)
        assertEquals("Huabi Lens", result.modelName)
        assertEquals(6, AnkiExportWriter.plannedCardCount(notes, reverseCards = false))
        assertEquals(4, AnkiExportWriter.plannedDeckCount(notes, "My Deck"))

        val first = readZip(out).getValue("collection.anki2")
        withCollection(first) { db ->
            db.assertIntegrity()
            val models = db.modelRows()
            assertEquals(2, models.size)
            val basicModel = models.single { it.getInt("type") == 0 }
            val clozeModel = models.single { it.getInt("type") == 1 }
            assertEquals(6, basicModel.getJSONArray("flds").length())
            assertEquals(2, clozeModel.getJSONArray("flds").length())

            val decks = JSONObject(db.colText("decks"))
            assertEquals(4, decks.length())
            val namesById = decks.keys().asSequence().associate { key ->
                key.toLong() to decks.getJSONObject(key).getString("name")
            }
            assertEquals(
                setOf("Default", "My Deck", "Core::Vocabulary", "Reading"),
                namesById.values.toSet(),
            )
            val myDeckId = AnkiExportFormat.stableId("deck", "My Deck")
            val coreDeckId = AnkiExportFormat.stableId("deck", "Core::Vocabulary")
            val readingDeckId = AnkiExportFormat.stableId("deck", "Reading")
            assertEquals("My Deck", namesById[myDeckId])
            assertEquals("Core::Vocabulary", namesById[coreDeckId])
            assertEquals("Reading", namesById[readingDeckId])
            assertEquals("Default", namesById[1L])

            val conf = JSONObject(db.colText("conf"))
            assertEquals(myDeckId, conf.getLong("curDeck"))
            assertEquals(basicModel.getLong("id"), conf.getLong("curModel"))
            assertEquals(listOf("1"), strings(conf.getJSONArray("activeDecks")))
            val dconf = JSONObject(db.colText("dconf"))
            assertEquals("Default", dconf.getJSONObject("1").getString("name"))
            for (key in decks.keys()) {
                val deck = decks.getJSONObject(key)
                assertEquals("deck $key uses the valid default config", 1, deck.getInt("conf"))
                assertNotNull(dconf.getJSONObject(deck.getInt("conf").toString()))
                assertEquals(0, deck.getInt("dyn"))
            }

            val noteRows = db.notes()
            assertEquals(5, noteRows.size)
            assertEquals(5, noteRows.map { it.guid }.toSet().size)
            assertEquals(5, noteRows.map { it.id }.toSet().size)
            // Notes are stored in request order (ids ascend with index).
            // Basic notes keep the six-field model; cloze notes use the cloze model.
            assertEquals(basicModel.getLong("id"), noteRows[0].mid)
            assertEquals(6, noteRows[0].flds.size)
            assertEquals(clozeModel.getLong("id"), noteRows[2].mid)
            assertEquals(2, noteRows[2].flds.size)
            assertEquals("{{c1::東京}}は{{c3::首都}}です。", noteRows[2].flds[0])
            assertEquals("東京は首都です。", noteRows[2].sfld)
            assertEquals(clozeModel.getLong("id"), noteRows[3].mid)

            val cards = db.cards()
            assertEquals(6, cards.size)
            fun didAt(index: Int): Long = cards.first { it.nid == noteRows[index].id }.did
            assertEquals(myDeckId, didAt(0))
            assertEquals(coreDeckId, didAt(1))
            assertEquals(coreDeckId, didAt(2))
            assertEquals(readingDeckId, didAt(3))
            assertEquals("raw Default maps to deck 1", 1L, didAt(4))
            val clozeTokyoCards = cards.filter { it.nid == noteRows[2].id }.sortedBy { it.ord }
            assertEquals("c1/c3 map to ords 0 and 2", listOf(0, 2), clozeTokyoCards.map { it.ord })
            assertEquals(listOf(1, 2, 3, 4, 5, 6), cards.map { it.due }.sorted())
            assertEquals(7, conf.getInt("nextPos"))
        }

        // Same request written twice yields identical GUIDs, deck rows and card mapping.
        val secondFile = File(root, "mixed-decks-2.apkg")
        AnkiExportWriter.write(request, secondFile, scratch)
        fun snapshot(file: File): String {
            var out = ""
            withCollection(readZip(file).getValue("collection.anki2")) { db ->
                val guids = db.notes().map { it.guid to it.sfld }
                val cards = db.cards().map { it.did to it.ord to it.due }
                out = guids.toString() + "|" + cards.toString() + "|" + db.colText("decks")
            }
            return out
        }
        assertEquals(snapshot(out), snapshot(secondFile))
    }

    @Test
    fun `deck name collisions after sanitizing get stable suffixes and keep hierarchy`() {
        val notes = listOf(
            note(word = "a", guidSeed = "a").copy(deckName = "Study: A"),
            note(word = "b", guidSeed = "b").copy(deckName = "Study A"),
            note(word = "c", guidSeed = "c").copy(deckName = "Parent::Child?"),
            note(word = "d", guidSeed = "d").copy(deckName = "Parent::Child"),
            note(word = "e", guidSeed = "e").copy(deckName = "   "),
            note(word = "f", guidSeed = "f").copy(deckName = "Parent: Child"),
        )
        val request = AnkiExportRequest(deckName = "Base Deck", notes = notes, nowMs = now)
        val out = File(root, "collisions.apkg")
        val result = AnkiExportWriter.write(request, out, scratch)
        assertEquals(6, result.noteCount)
        // Base Deck, Study A, Study A (2), Parent::Child, Parent::Child (2), Parent Child
        assertEquals(6, result.deckCount)

        withCollection(readZip(out).getValue("collection.anki2")) { db ->
            db.assertIntegrity()
            val decks = JSONObject(db.colText("decks"))
            val names = decks.keys().asSequence().map { decks.getJSONObject(it).getString("name") }.toList()
            assertTrue(names.toSet().size == names.size)
            assertEquals(names.map { it.lowercase() }.toSet().size, names.size)
            assertTrue("Study A" in names)
            assertTrue("Study A (2)" in names)
            assertTrue("Parent::Child" in names)
            assertTrue("Parent::Child (2)" in names)
            assertTrue("Parent Child" in names)
            assertTrue("Base Deck" in names)
            assertTrue("Default" in names)
            assertEquals(7, decks.length())

            val cardByWord = db.cards().associate { card ->
                val nid = card.nid
                val word = db.notes().single { it.id == nid }.flds[0]
                word to card
            }
            fun deckName(word: String): String {
                val did = cardByWord.getValue(word).did
                return decks.getJSONObject(did.toString()).getString("name")
            }
            assertEquals("Study A", deckName("a"))
            assertEquals("Study A (2)", deckName("b"))
            assertEquals("Parent::Child", deckName("c"))
            assertEquals("Parent::Child (2)", deckName("d"))
            assertEquals("Base Deck", deckName("e"))
            assertEquals("Parent Child", deckName("f"))
        }

        // Stable suffix and ids across repeated exports.
        val second = File(root, "collisions-2.apkg")
        AnkiExportWriter.write(request, second, scratch)
        var decksA = ""
        var decksB = ""
        withCollection(readZip(out).getValue("collection.anki2")) { db -> decksA = db.colText("decks") }
        withCollection(readZip(second).getValue("collection.anki2")) { db -> decksB = db.colText("decks") }
        assertEquals(decksA, decksB)
    }

    @Test
    fun `requested Default deck stays the default row and curDeck with extra named decks`() {
        val notes = listOf(
            note(word = "a", guidSeed = "a"),
            note(word = "b", guidSeed = "b").copy(deckName = "Extra"),
        )
        val out = File(root, "default-multi.apkg")
        val result = AnkiExportWriter.write(
            AnkiExportRequest(deckName = "default", notes = notes, deckDescription = "Desc", nowMs = now),
            out,
            scratch,
        )
        assertEquals("Default", result.deckName)
        assertEquals(2, result.deckCount)
        withCollection(readZip(out).getValue("collection.anki2")) { db ->
            val decks = JSONObject(db.colText("decks"))
            assertEquals(2, decks.length())
            val defaultDeck = decks.getJSONObject("1")
            assertEquals("Default", defaultDeck.getString("name"))
            assertEquals("Desc", defaultDeck.getString("desc"))
            val extraId = AnkiExportFormat.stableId("deck", "Extra")
            assertEquals("Extra", decks.getJSONObject(extraId.toString()).getString("name"))
            val conf = JSONObject(db.colText("conf"))
            assertEquals(1L, conf.getLong("curDeck"))
            val cards = db.cards()
            assertEquals(listOf(1L, extraId), cards.map { it.did }.sorted())
        }
    }

    @Test
    fun `reverse cards apply only to basic notes and cloze counts match the database`() {
        val notes = listOf(
            note(word = "食べる", meaning = "to eat", guidSeed = "r-basic"),
            clozeNote(
                word = "東京",
                clozeText = "{{c1::東京}}と{{c2::大阪}}。",
                guidSeed = "r-cloze",
            ),
            note(word = "猫", meaning = "", guidSeed = "r-nomeaning"),
        )
        assertEquals(5, AnkiExportWriter.plannedCardCount(notes, reverseCards = true))
        assertEquals(4, AnkiExportWriter.plannedCardCount(notes, reverseCards = false))
        val out = File(root, "reverse-cloze.apkg")
        val result = AnkiExportWriter.write(
            AnkiExportRequest(deckName = "Reverse", notes = notes, reverseCards = true, nowMs = now),
            out,
            scratch,
        )
        assertEquals(3, result.noteCount)
        assertEquals(5, result.cardCount)
        withCollection(readZip(out).getValue("collection.anki2")) { db ->
            val models = db.modelRows()
            val basicId = models.single { it.getInt("type") == 0 }.getLong("id")
            val clozeId = models.single { it.getInt("type") == 1 }.getLong("id")
            val rows = db.notes()
            val eat = rows.single { it.flds[0] == "食べる" }
            val clozeTokyo = rows.single { it.flds[0].startsWith("{{c1::") }
            val cat = rows.single { it.flds[0] == "猫" }
            val cards = db.cards()
            assertEquals(5, cards.size)
            assertEquals(
                listOf(0, 1),
                cards.filter { it.nid == eat.id }.map { it.ord }.sorted(),
            )
            assertEquals(
                listOf(0),
                cards.filter { it.nid == cat.id }.map { it.ord }.sorted(),
            )
            assertEquals(
                "cloze note still gets both cloze cards and no reverse card",
                listOf(0, 1),
                cards.filter { it.nid == clozeTokyo.id }.map { it.ord }.sorted(),
            )
            assertEquals(basicId, eat.mid)
            assertEquals(clozeId, clozeTokyo.mid)
            assertEquals(6, JSONObject(db.colText("conf")).getInt("nextPos"))
        }
    }

    @Test
    fun `writer derived guids stay collision free across decks and note kinds`() {
        val fields = listOf("run", "", "to run", "", "English", "word log")
        val notes = listOf(
            AnkiExportNote(fields = fields),
            AnkiExportNote(fields = fields, deckName = "Deck A"),
            AnkiExportNote(fields = fields, deckName = "Deck B"),
            AnkiExportNote(
                fields = fields,
                kind = AnkiExportNoteKind.CLOZE,
                clozeText = "{{c1::run}}",
            ),
            AnkiExportNote(
                fields = fields,
                kind = AnkiExportNoteKind.CLOZE,
                clozeText = "{{c1::run}}",
                deckName = "Deck A",
            ),
        )
        val request = AnkiExportRequest(deckName = "Seed Deck", notes = notes, nowMs = now)
        val first = File(root, "seed-1.apkg")
        val second = File(root, "seed-2.apkg")
        AnkiExportWriter.write(request, first, scratch)
        AnkiExportWriter.write(request, second, scratch)
        // (guids, dids, didByNoteIndex)
        fun read(file: File): Triple<List<String>, List<Long>, Map<Int, Long>> {
            var snapshot = Triple<List<String>, List<Long>, Map<Int, Long>>(emptyList(), emptyList(), emptyMap())
            withCollection(readZip(file).getValue("collection.anki2")) { db ->
                val rows = db.notes()
                val cards = db.cards()
                snapshot = Triple(
                    rows.map { it.guid },
                    cards.map { it.did },
                    cards.associate { card ->
                        rows.indexOfFirst { it.id == card.nid } to card.did
                    },
                )
            }
            return snapshot
        }
        val a = read(first)
        val b = read(second)
        assertEquals(5, a.first.size)
        assertEquals(5, a.first.toSet().size)
        assertEquals(a.first, b.first)
        assertEquals(a.second, b.second)
        assertEquals(a.third, b.third)
        // Same requested deck for basic and cloze notes; named decks stay distinct even with identical fields.
        assertEquals(a.third[0], a.third[3])
        assertNotEquals(a.third[0], a.third[1])
        assertEquals(a.third[1], a.third[4])
        assertNotEquals(a.third[1], a.third[2])
        assertEquals(3, a.second.toSet().size)
    }
}
