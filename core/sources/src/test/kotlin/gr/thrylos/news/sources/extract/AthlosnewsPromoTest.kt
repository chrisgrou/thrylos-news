package gr.thrylos.news.sources.extract

import gr.thrylos.news.model.ArticleStub
import gr.thrylos.news.model.ContentBlock
import gr.thrylos.news.sources.http.HttpFetcher
import gr.thrylos.news.sources.plugin.PluginParseResult
import gr.thrylos.news.sources.plugin.PluginParser
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File

/** Runs against the plugin that actually ships, not a copy of it. */
class AthlosnewsPromoTest {

    private val first = "Η πρώτη παράγραφος του άρθρου, αρκετά μεγάλη ώστε να μοιάζει με πραγματικό κείμενο είδησης και όχι με σύντομη λεζάντα."
    private val second = "Η δεύτερη παράγραφος συνεχίζει το ρεπορτάζ με περισσότερες λεπτομέρειες για την πρόταση και την απάντηση του συλλόγου."

    @Test
    fun `the follow-us-on-Google promo inside the article body is not extracted`() {
        val pluginJson = File("../../app/src/main/assets/plugins/athlosnews.json").readText()
        val plugin = (PluginParser.parse(pluginJson) as PluginParseResult.Success).plugin
        val html = """
            <html><body><h1 class="tdb-title-text">Τίτλος</h1>
            <div class="td-post-content"><p>$first</p>
            <section class="athlos-ps"><div class="athlos-ps__copy"><strong>Σου αρέσει να διαβάζεις τον ΑΘΛΟ;</strong>
            <span>Βλέπε συχνότερα τις ειδήσεις μας.</span></div><a href="https://www.google.com/preferences/source">Πρόσθεσε τον ΑΘΛΟ στη Google</a></section>
            <p>$second</p></div></body></html>
        """.trimIndent()

        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody(html).addHeader("Content-Type", "text/html; charset=utf-8"))
            val article = ArticleExtractor(HttpFetcher())
                .extract(plugin, ArticleStub(plugin.id, server.url("/a").toString(), "Τίτλος"))

            assertEquals(listOf(first, second), article.content.map { (it as ContentBlock.Paragraph).text })
        } finally {
            server.shutdown()
        }
    }
}
