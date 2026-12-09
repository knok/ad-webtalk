package dev.knok.webtalk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlValidatorTest {
    private fun valid(input: String) {
        val result = UrlValidator.validate(input)
        assertTrue("expected Valid for <$input>, got $result", result is UrlValidation.Valid)
        assertEquals(input.trim(), (result as UrlValidation.Valid).url)
    }

    private fun invalid(input: String, reason: InvalidUrlReason) {
        val result = UrlValidator.validate(input)
        assertTrue("expected Invalid for <$input>, got $result", result is UrlValidation.Invalid)
        assertEquals(reason, (result as UrlValidation.Invalid).reason)
    }

    @Test
    fun acceptsHttpAndHttps() {
        valid("http://example.com/")
        valid("https://example.com/article?q=1#section")
        valid("HTTPS://EXAMPLE.COM/Path") // スキーム大文字でも受け付ける
        valid("  https://example.com/  ") // 前後空白は trimming
    }

    @Test
    fun acceptsUnicodePathAndQuery() {
        valid("https://example.com/記事?qid=日本語&lang=ja")
        valid("https://例え.jp/") // IDN 文字も host として受け付ける
    }

    @Test
    fun acceptsUserinfoAndPort() {
        valid("https://user@example.com/path")
        valid("https://example.com:8443/path")
    }

    @Test
    fun rejectsEmptyInput() {
        invalid("", InvalidUrlReason.EMPTY)
        invalid("   \n  ", InvalidUrlReason.EMPTY)
    }

    @Test
    fun rejectsNonHttpSchemes() {
        invalid("ftp://example.com/file", InvalidUrlReason.NOT_HTTP)
        invalid("file:///etc/passwd", InvalidUrlReason.NOT_HTTP)
        invalid("javascript:alert(1)", InvalidUrlReason.NOT_HTTP)
        invalid("chrome-extension://abc/page", InvalidUrlReason.NOT_HTTP)
    }

    @Test
    fun rejectsFreeTextContainingUrl() {
        // v1 厳格モード: 文字列全体が URL でない場合は reject（抽出は v2 候補）
        invalid("チェックして: https://example.com", InvalidUrlReason.NOT_HTTP)
        invalid("example.com", InvalidUrlReason.NOT_HTTP) // スキームなし
    }

    @Test
    fun rejectsWhitespaceAndControlCharsInWholeUrl() {
        // 空白・制御文字は host 以外の位置でも reject（パス/クエリへの改行混入によるログ偽化を防ぐ）
        invalid("https://example.com/a b", InvalidUrlReason.MALFORMED) // パス内空白
        invalid("https://example.com/\u000aPATH", InvalidUrlReason.MALFORMED) // パス内改行
        invalid("https://example.com/?q=\u0000", InvalidUrlReason.MALFORMED) // クエリ内 NUL
    }

    @Test
    fun reportsNotHttpBeforeTooLong() {
        // 長い非 http スキームは TOO_LONG ではなく NOT_HTTP として報告する（エラー精度）
        invalid("ftp://example.com/" + "a".repeat(UrlValidator.MAX_URL_LENGTH), InvalidUrlReason.NOT_HTTP)
        invalid("これ読んで" + "あ".repeat(UrlValidator.MAX_URL_LENGTH), InvalidUrlReason.NOT_HTTP)
    }

    @Test
    fun exposesHostNameOnValid() {
        fun host(input: String) =
            (UrlValidator.validate(input) as UrlValidation.Valid).host
        assertEquals("example.com", host("https://example.com/"))
        assertEquals("example.com", host("https://user@example.com:8443/p?q=1"))
        assertEquals("例え.jp", host("https://例え.jp/"))
    }

    @Test
    fun rejectsTooLongUrlAtBoundary() {
        val base = "https://example.com/"
        val exactMax = base + "a".repeat(UrlValidator.MAX_URL_LENGTH - base.length)
        assertEquals(UrlValidator.MAX_URL_LENGTH, exactMax.length)
        valid(exactMax) // 上限ちょうどは有効
        invalid(exactMax + "a", InvalidUrlReason.TOO_LONG) // 1字超過で reject
    }

    @Test
    fun rejectsMalformedHosts() {
        invalid("https://", InvalidUrlReason.MALFORMED) // host 空
        invalid("https:///path", InvalidUrlReason.MALFORMED)
        invalid("https://exa mple.com/", InvalidUrlReason.MALFORMED) // host 内空白
        invalid("https://ex\nample.com/", InvalidUrlReason.MALFORMED) // host 内改行
    }
}
