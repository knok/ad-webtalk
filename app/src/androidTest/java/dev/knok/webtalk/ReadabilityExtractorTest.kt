package dev.knok.webtalk

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadabilityExtractorTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun articleHtml(): String =
        "<html><head><title>Understanding Webtalk</title></head><body>" +
            "<nav>Home About Contact</nav>" +
            "<article>" +
            "<h1>Understanding Webtalk</h1>" +
            "<p>Webtalk is a tool that reads articles aloud. This is the first paragraph " +
            "of the article body and it contains enough text for the extraction to work.</p>" +
            "<p>The second paragraph continues with more details about how the article is " +
            "processed. Readability.js extracts the main content from the page and ignores " +
            "navigation and other boilerplate markup.</p>" +
            "<p>A third paragraph adds even more content so that the extraction scoring has " +
            "enough material to work with. The article contains several sentences of " +
            "meaningful prose here.</p>" +
            "<p>This fourth paragraph rounds out the article with additional sentences. " +
            "Each paragraph contributes to the overall length and readability score.</p>" +
            "</article>" +
            "<footer>Copyright 2026</footer>" +
            "</body></html>"

    @Test
    fun extractsArticleText() = runBlocking {
        val loader = HeadlessWebViewLoader(context)
        val url = "data:text/html;charset=utf-8," + Uri.encode(articleHtml())
        val page = (loader.load(url) as LoadResult.Success).page
        val result = ReadabilityExtractor(context).extract(page)
        assertTrue("expected Success, got $result", result is ExtractResult.Success)
        val success = result as ExtractResult.Success
        assertEquals("Understanding Webtalk", success.title)
        assertTrue(success.text.contains("Webtalk is a tool"))
        assertTrue(success.text.contains("fourth paragraph"))
        withContext(Dispatchers.Main) { loader.destroy(page) }
    }

    @Test
    fun emptyPageYieldsEmptyFailure() = runBlocking {
        val loader = HeadlessWebViewLoader(context)
        val url = "data:text/html;charset=utf-8," +
            Uri.encode("<html><head><title>x</title></head><body></body></html>")
        val page = (loader.load(url) as LoadResult.Success).page
        val result = ReadabilityExtractor(context).extract(page)
        assertTrue("expected Failure, got $result", result is ExtractResult.Failure)
        assertEquals(ExtractFailureReason.EMPTY, (result as ExtractResult.Failure).reason)
        withContext(Dispatchers.Main) { loader.destroy(page) }
    }
}
