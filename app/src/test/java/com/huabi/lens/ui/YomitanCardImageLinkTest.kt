package com.huabi.lens.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression: on an Anki card a dictionary image inside a link must keep its
 * anchor. Stripping the anchor left a bare `<img>`, which Anki add-ons that
 * read Yomitan cards mistake for a glossary picture and auto-display beside
 * the definition. The app's own definitions page still follows the link as a
 * reference action and carries no href.
 */
class YomitanCardImageLinkTest {

    private fun cardFor(path: String) =
        YomitanContentHtml.Images.Card(
            CardDictImages.stored(mapOf(DictImage("pixiv", path) to "ptdict_abc.png")),
        )

    private fun linkedImage(href: String) =
        """[{"type":"structured-content","content":
           {"tag":"a","href":"$href","content":
             {"tag":"img","path":"img/banner.png","width":320,"height":60}}}]
        """.trimIndent()

    @Test fun cardKeepsAnchorAroundLinkedDictionaryImage() {
        val html = YomitanContentHtml.glossaryHtml(
            linkedImage("?query=%E6%98%A0%E7%94%BB"), "pixiv", cardFor("img/banner.png"),
        )!!
        assertTrue(html, html.contains("<a class=\"gloss-link\" href=\"?query=%E6%98%A0%E7%94%BB\"><img class=\"gloss-image\" src=\"ptdict_abc.png\""))
        assertTrue(html, html.contains("</a>"))
        assertFalse("cards have no tap bridge", html.contains("data-act"))
    }

    @Test fun cardKeepsExternalAnchorAroundLinkedImageUnchanged() {
        val html = YomitanContentHtml.glossaryHtml(
            linkedImage("https://www.pixiv.net/artworks/1"), "pixiv", cardFor("img/banner.png"),
        )!!
        assertTrue(html, html.contains("<a class=\"gloss-link\" href=\"https://www.pixiv.net/artworks/1\"><img"))
    }

    @Test fun cardDoesNotEmitUnsafeImageAnchorSchemes() {
        val html = YomitanContentHtml.glossaryHtml(
            linkedImage("javascript:alert(1)"), "pixiv", cardFor("img/banner.png"),
        )!!
        assertFalse(html, html.contains("javascript:"))
        assertTrue(html, html.contains("<img class=\"gloss-image\" src=\"ptdict_abc.png\""))
    }

    @Test fun cardStillUnwrapsTextOnlyInternalLinks() {
        val html = YomitanContentHtml.glossaryHtml(
            """[{"type":"structured-content","content":
               {"tag":"a","href":"?query=%E7%8C%AB","content":"猫"}}]""",
            "d1", cardFor("img/banner.png"),
        )!!
        assertTrue(html, html.contains("猫"))
        assertFalse("a text cross-reference is not a link on a card", html.contains("gloss-link"))
    }

    @Test fun appPageStillCarriesReferenceActionInsteadOfHref() {
        val refs = YomitanContentHtml.References()
        val html = YomitanContentHtml.glossaryHtml(
            linkedImage("?query=%E6%98%A0%E7%94%BB"), "pixiv",
            images = YomitanContentHtml.Images.Page, references = refs,
        )!!
        assertTrue(html, html.contains("data-act=\"ref:"))
        assertFalse(html, html.contains("href="))
    }
}
