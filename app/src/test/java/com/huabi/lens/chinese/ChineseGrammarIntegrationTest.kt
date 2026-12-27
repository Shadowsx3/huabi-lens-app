package com.huabi.lens.chinese

import android.app.Activity
import android.content.Context
import android.os.Bundle
import com.huabi.lens.grammar.GrammarDatabase
import com.huabi.lens.language.SourceLangId
import com.huabi.lens.ui.WordPopupContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** Chinese grammar points reach the popup/word-card grammar API and never fall back to Japanese. */
@RunWith(RobolectricTestRunner::class)
class ChineseGrammarIntegrationTest {

    class Host : Activity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(com.huabi.lens.R.style.Theme_Huabi)
            super.onCreate(savedInstanceState)
        }
    }

    private lateinit var ctx: Activity

    @Before fun setUp() {
        ctx = Robolectric.buildActivity(Host::class.java).setup().get()
        ctx.getSharedPreferences("huabi_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun `popup grammar points use Chinese parser for both variants`() {
        val simplified = WordPopupContent.grammarPointsFor(
            ctx, "因为下雨了，所以我没有去公园。", 8, SourceLangId.ZH,
        )
        assertTrue(simplified.any { it.id == "zh-yinwei-suoyi" })
        assertTrue(simplified.all { it.language == "zh" && it.langTag == "zh-Hans" })
        val traditional = WordPopupContent.grammarPointsFor(
            ctx, "因為下雨了，所以我沒有去公園。", 8, SourceLangId.ZH_HANT,
        )
        assertTrue(traditional.any { it.id == "zh-yinwei-suoyi" })
        assertTrue(traditional.all { it.language == "zh" && it.langTag == "zh-Hant" })
        traditional.forEach { point ->
            assertTrue("anchor ${point.anchor} not in selection", "因為下雨了，所以我沒有去公園。".contains(point.anchor))
        }
    }

    @Test fun `language aware grammar matcher keeps libraries separate`() {
        val zh = GrammarDatabase.matchForLanguage(ctx, "我把书放在桌子上了。", 8, SourceLangId.ZH)
        assertTrue(zh.any { it.id == "zh-ba-construction" })
        assertFalse(zh.any { it.id == "wa" })
        // Non-Japanese/Chinese languages return nothing rather than Japanese patterns.
        assertTrue(GrammarDatabase.matchForLanguage(ctx, "Je suis ici.", 8, SourceLangId.FR).isEmpty())
    }
}
