package dev.knok.webtalk

/** URL 検証の失敗理由。 */
enum class InvalidUrlReason { EMPTY, NOT_HTTP, TOO_LONG, MALFORMED }

/** URL 検証結果。 */
sealed interface UrlValidation {
    data class Valid(val url: String) : UrlValidation
    data class Invalid(val reason: InvalidUrlReason) : UrlValidation
}

/**
 * 共有されてきたテキストが読み上げ対象の URL かどうかを検証する（T2 / Q11）。
 *
 * 純粋 Kotlin（android.net.Uri 非依存）のため JVM unit test で検証できる（決定 #11）。
 * v1 は厳格モード:  trimming した文字列全体が http/https URL であることのみ受け付ける
 * （自由記述からの URL 抽出は v2 候補、TODOS.md）。
 */
object UrlValidator {
    /** 実用上限[estimated]（ブラウザの慣行 ~2000 字。実機調整は TODOS）。 */
    const val MAX_URL_LENGTH = 2_000

    private const val HTTP_PREFIX = "http://"
    private const val HTTPS_PREFIX = "https://"

    fun validate(input: String): UrlValidation {
        val url = input.trim()
        if (url.isEmpty()) return UrlValidation.Invalid(InvalidUrlReason.EMPTY)
        if (url.length > MAX_URL_LENGTH) {
            return UrlValidation.Invalid(InvalidUrlReason.TOO_LONG)
        }
        val lower = url.lowercase()
        if (!lower.startsWith(HTTP_PREFIX) && !lower.startsWith(HTTPS_PREFIX)) {
            return UrlValidation.Invalid(InvalidUrlReason.NOT_HTTP)
        }
        // scheme:// 以降から host 部分を取り出す（userinfo は @ の後を host とみなす）
        val afterScheme = url.substring(url.indexOf("://") + 3)
        val hostAndPort = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val host = hostAndPort.substringAfterLast('@')
        val hostName = host.substringBefore(':')
        if (hostName.isEmpty()) return UrlValidation.Invalid(InvalidUrlReason.MALFORMED)
        if (hostName.any { it.isWhitespace() || it.isISOControl() }) {
            return UrlValidation.Invalid(InvalidUrlReason.MALFORMED)
        }
        return UrlValidation.Valid(url)
    }
}
