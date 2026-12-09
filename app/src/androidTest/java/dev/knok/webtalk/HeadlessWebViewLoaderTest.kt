package dev.knok.webtalk

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HeadlessWebViewLoaderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun fixtureHtml(): String =
        "<html><head><title>Fixture</title></head><body>" +
            "<p>Hello world. This is a loader fixture page.</p></body></html>"

    @Test
    fun loadsDataUriFixture() = runBlocking {
        val loader = HeadlessWebViewLoader(context)
        val dataUrl = "data:text/html;charset=utf-8," + Uri.encode(fixtureHtml())
        val result = loader.load(dataUrl)
        assertTrue("expected Success, got $result", result is LoadResult.Success)
        val page = (result as LoadResult.Success).page
        assertTrue(page.finalUrl.startsWith("data:"))
        withContext(Dispatchers.Main) { loader.destroy(page) }
    }

    @Test
    fun destroyMustRunOnMainThread() = runBlocking {
        val loader = HeadlessWebViewLoader(context)
        val dataUrl = "data:text/html;charset=utf-8," + Uri.encode(fixtureHtml())
        val result = loader.load(dataUrl)
        val page = (result as LoadResult.Success).page
        // テストスレッド（main 以外）からの destroy は拒否される（決定 #12）
        assertThrows(IllegalStateException::class.java) { loader.destroy(page) }
        // main thread からの destroy は成功する
        withContext(Dispatchers.Main) { loader.destroy(page) }
    }

    @Test
    fun connectionRefusedYieldsIoFailure() = runBlocking {
        val loader = HeadlessWebViewLoader(context)
        // 閉じたローカルポート: 即時接続拒否 → IO_ERROR
        val result = loader.load("http://127.0.0.1:1/")
        assertTrue("expected Failure, got $result", result is LoadResult.Failure)
        assertEquals(LoadFailureReason.IO_ERROR, (result as LoadResult.Failure).reason)
    }
}
