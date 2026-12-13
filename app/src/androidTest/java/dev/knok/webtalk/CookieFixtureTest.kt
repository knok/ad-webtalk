package dev.knok.webtalk

import android.webkit.CookieManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintStream
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * cookie fixture test（PLAN テスト方針 (b) / E5）。
 *
 * **核心の共有機構**を手動ログインなしで検証する: [CookieManager]（既定・プロセス全体）
 * にcookieを設定→[HeadlessWebViewLoader] のヘッドレス WebView が同じ cookie ストアを
 * 参照してリクエストに [Cookie] ヘッダーを載せることを、リクエストを記録する
 * サーバ付きのローカル fixture で確認する。
 *
 * ADR-0003 の「ログイン後の cookie/localStorage はヘッドレス抽出が自動成功する」の
 * 土台（cookie 経路）を automatable な形で担保する。
 *
 * サーバは framework のみ（`ServerSocket`＋手動 HTTP/1.1 レスポンス）。fixture ページは
 * サブリソース無し（settle 判定が速く、要求も Cookie 付き main frame のみ）。
 */
@RunWith(AndroidJUnit4::class)
class CookieFixtureTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val cookieManager = CookieManager.getInstance()

    private lateinit var server: CookieRecordingServer

    @Before
    fun setUp() {
        server = CookieRecordingServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
        // cookie ストアはプロセス全体で永続のため、テストごとに掃除する
        // （removeCookie(url) は public API に無いため removeAllCookie で全消し。
        //  テスト環境の cookie ストアは本アプリ分のみ）
        cookieManager.removeAllCookies(null)
        cookieManager.flush()
    }

    @Test
    fun headlessLoaderSendsCookieSetViaCookieManager() = runBlocking {
        // 事前準備: 共有 cookie ストアに fixture cookie を設定する
        // （LoginWebViewActivity での手動ログインと同じ経路 — 既定 CookieManager）
        cookieManager.setCookie(server.baseUrl(), "session=fixture-token; Path=/")
        cookieManager.flush()

        val loader = HeadlessWebViewLoader(context)
        val result = loader.load(server.fixtureUrl())
        assertTrue("expected Success, got $result", result is LoadResult.Success)
        val page = (result as LoadResult.Success).page

        try {
            // 検証: fixture への要求に Cookie ヘッダーが載っている
            val cookieHeaders = server.cookieHeaders()
            assertTrue(
                "Cookie header missing; requests=$cookieHeaders",
                cookieHeaders.any { it.contains("session=fixture-token") },
            )
        } finally {
            withContext(Dispatchers.Main) { loader.destroy(page) }
        }
    }

    @Test
    fun headlessLoaderSendsNoCookieWhenStoreEmpty() = runBlocking {
        // 対照: cookie を設定しない同じ fixture。ヘッダーが**載らない**ことを確認して
        // 上のテストが「常に載る」のではなく「ストア経由で載る」ことを担保する。
        val loader = HeadlessWebViewLoader(context)
        val result = loader.load(server.fixtureUrl())
        assertTrue("expected Success, got $result", result is LoadResult.Success)
        val page = (result as LoadResult.Success).page

        try {
            val cookieHeaders = server.cookieHeaders()
            assertTrue(
                "unexpected Cookie header; requests=$cookieHeaders",
                cookieHeaders.none { it.contains("session=") },
            )
        } finally {
            withContext(Dispatchers.Main) { loader.destroy(page) }
        }
    }
}

/**
 * cookie ヘッダーを記録する最小 HTTP サーバ（framework のみ・Eミュレ/実機 localhost）。
 *
 * main frame の fixture 1ページのみを返す（サブリソース無し）。Connection: close で
 * 接続を閉じ、accept ループは [stop] まで回す。ヘッダーは ConcurrentHashMap に蓄積する。
 */
private class CookieRecordingServer {

    private var serverSocket: ServerSocket? = null
    private val headers = ConcurrentHashMap.newKeySet<String>()
    private val served = CountDownLatch(1)

    fun start() {
        val socket = ServerSocket(0) // ephemeral port
        serverSocket = socket
        Thread {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    break // stop() で閉じた
                }
                Thread { handle(client) }.start()
            }
        }.start()
    }

    fun stop() {
        serverSocket?.close()
    }

    private fun handle(client: Socket) {
        client.use { sock ->
            val reader = BufferedReader(InputStreamReader(sock.inputStream))
            val requestLine = reader.readLine() ?: return
            var contentLength = 0
            var cookieHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.length >= 7 && line.substring(0, 7).equals("Cookie:", true)) {
                    cookieHeader = line.substring(7).trim()
                }
                if (line.length >= 15 && line.substring(0, 15).equals("Content-Length:", true)) {
                    contentLength = line.substring(15).trim().toIntOrNull() ?: 0
                }
            }
            // POST 等の body を読み切ってから返す（Content-Length がある場合のみ）
            if (contentLength > 0) {
                val buf = CharArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = reader.read(buf, read, contentLength - read)
                    if (n <= 0) break
                    read += n
                }
            }
            cookieHeader?.let { headers.add(it) }
            served.countDown()
            val body = FIXTURE_HTML.toByteArray()
            val response = PrintStream(sock.outputStream, true, "ISO-8859-1")
            response.print(
                "HTTP/1.1 200 OK\r\n" +
                    "Content-Type: text/html; charset=utf-8\r\n" +
                    "Content-Length: ${body.size}\r\n" +
                    "Connection: close\r\n" +
                    "\r\n",
            )
            sock.outputStream.write(body)
            sock.outputStream.flush()
        }
    }

    fun baseUrl(): String = "http://127.0.0.1:${serverSocket?.localPort ?: 0}/"

    fun fixtureUrl(): String = baseUrl() + "fixture.html"

    fun cookieHeaders(): Set<String> = headers.toSet()

    private companion object {
        /** サブリソース無しの fixture（settle 判定を速く・要求を Cookie 付き main frame のみ）。 */
        val FIXTURE_HTML: String =
            "<html><head><title>Cookie fixture</title></head>" +
                "<body><p>Cookie fixture page.</p></body></html>"
    }
}