package gr.thrylos.news.sources.extract

import gr.thrylos.news.model.ContentBlock
import gr.thrylos.news.sources.plugin.ArticleSelectors
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SpanParagraphTest {

    private fun paragraphs(html: String) =
        HtmlToBlocks.convert(Jsoup.parse(html).body(), ArticleSelectors(title = "h1"), "https://example.gr/a")
            .map { (it as ContentBlock.Paragraph).text }

    @Test
    fun `a sentence built out of spans and bold names stays one paragraph`() {
        val html = "<p><span>Πρόταση στην </span><strong><span>Εσπανιόλ</span></strong><span> για τον </span>" +
            "<span><a href='/x'>Ινόχο</a></span><span>.</span></p>"

        assertEquals(listOf("Πρόταση στην Εσπανιόλ για τον Ινόχο."), paragraphs(html))
    }

    @Test
    fun `a span holding block content is still walked into`() {
        val html = "<span><p>Πρώτη παράγραφος.</p><p>Δεύτερη παράγραφος.</p></span>"

        assertEquals(listOf("Πρώτη παράγραφος.", "Δεύτερη παράγραφος."), paragraphs(html))
    }

    @Test
    fun `read-also cross-links are dropped but a sentence opening with the same words is kept`() {
        val html = "<p>Διαβάστε επίσης: Άλλη είδηση</p><h3>Δείτε Επίσης</h3><p>Δείτε ακόμη πιο προσεκτικά τη φάση.</p>"

        assertEquals(listOf("Δείτε ακόμη πιο προσεκτικά τη φάση."), paragraphs(html))
    }
}
