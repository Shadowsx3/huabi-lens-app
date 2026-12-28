package com.huabi.lens.ui.review

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.huabi.lens.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Robolectric checks that the deck studio strings resolve in all five supported locales. */
@RunWith(RobolectricTestRunner::class)
class ReviewDeckStudioLocalizationTest {

    private val ctx: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun englishStringsResolveAndFormat() {
        assertEquals("New deck", ctx.getString(R.string.deck_studio_new_deck))
        assertEquals("Default deck", ctx.getString(R.string.deck_studio_default_deck))
        assertEquals("Add cloze", ctx.getString(R.string.deck_studio_add_cloze))
        assertEquals("Deck · 2/5", ctx.getString(R.string.deck_studio_deck_chip, "Deck", 2, 5))
        assertEquals("Cards deleted: 3.", ctx.getString(R.string.deck_studio_undo_cards, 3))
        assertEquals(
            "Delete the deck Kanji and its 4 cards? You can undo right after.",
            ctx.getString(R.string.deck_studio_delete_deck_message, "Kanji", 4),
        )
        assertFalse(ctx.getString(R.string.deck_studio_cloze_help).contains("—"))
        assertTrue(ctx.getString(R.string.deck_studio_cloze_help).contains("{{c1::word::hint}}"))
    }

    @Test
    @Config(qualifiers = "es")
    fun spanishStringsResolve() {
        assertEquals("Nuevo mazo", ctx.getString(R.string.deck_studio_new_deck))
        assertEquals("Mazo predeterminado", ctx.getString(R.string.deck_studio_default_deck))
        assertEquals("Agregar cloze", ctx.getString(R.string.deck_studio_add_cloze))
        assertEquals("Mazo · 1/3", ctx.getString(R.string.deck_studio_deck_chip, "Mazo", 1, 3))
        assertEquals(
            "¿Eliminar el mazo Kanji y sus 4 tarjetas? Puedes deshacerlo enseguida.",
            ctx.getString(R.string.deck_studio_delete_deck_message, "Kanji", 4),
        )
        assertEquals("Tarjetas eliminadas: 2.", ctx.getString(R.string.deck_studio_undo_cards, 2))
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun simplifiedChineseStringsResolve() {
        assertEquals("新建牌组", ctx.getString(R.string.deck_studio_new_deck))
        assertEquals("默认牌组", ctx.getString(R.string.deck_studio_default_deck))
        assertEquals("添加填空卡", ctx.getString(R.string.deck_studio_add_cloze))
        assertEquals("已删除卡片：2 张。", ctx.getString(R.string.deck_studio_undo_cards, 2))
        assertTrue(ctx.getString(R.string.deck_studio_cloze_help).contains("{{c1::单词::提示}}"))
    }

    @Test
    @Config(qualifiers = "zh-rHK")
    fun traditionalChineseStringsResolve() {
        assertEquals("新增牌組", ctx.getString(R.string.deck_studio_new_deck))
        assertEquals("預設牌組", ctx.getString(R.string.deck_studio_default_deck))
        assertEquals("新增填空卡", ctx.getString(R.string.deck_studio_add_cloze))
        assertEquals("已刪除卡片：2 張。", ctx.getString(R.string.deck_studio_undo_cards, 2))
    }

    @Test
    @Config(qualifiers = "th")
    fun thaiStringsResolve() {
        assertEquals("สร้างสำรับ", ctx.getString(R.string.deck_studio_new_deck))
        assertEquals("สำรับเริ่มต้น", ctx.getString(R.string.deck_studio_default_deck))
        assertEquals("เพิ่มการ์ดเติมคำ", ctx.getString(R.string.deck_studio_add_cloze))
        assertEquals("ลบการ์ดแล้ว 2 ใบ", ctx.getString(R.string.deck_studio_undo_cards, 2))
    }
}
