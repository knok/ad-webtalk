package dev.knok.webtalk

/** URL 検証の失敗理由。 */
enum class InvalidUrlReason { EMPTY, NOT_HTTP, TOO_LONG, MALFORMED }

/** URL 検証結果。 */
sealed interface UrlValidation {
    /** [host] はポート・userinfo を除いた host 名（ログや後段の表示用。非空）。 */
    data class Valid(val url: String, val host: String) : UrlValidation
    data class Invalid(val reason: InvalidUrlReason) : UrlValidation
}

/**
 * 共有されてきたテキストが読み上げ対象の URL かどうかを検証する（T2 / Q11）。
 *
 * 純粋 Kotlin（android.net.Uri 非依存）のため JVM unit test で検証できる（決定 #11）。
 * v1 は厳格モード: trimming した文字列全体が http/https URL であることのみ受け付ける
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
        // スキーム判定を長さ判定より先に行う: 長い ftp:// 等を TOO_LONG ではなく
        // NOT_HTTP として報告する（エラーメッセージの精度）。startsWith(ignoreCase) は
        // allocation せず先頭のみを比較するので、長い入力でも安全。
        val isHttp = url.startsWith(HTTP_PREFIX, ignoreCase = true) ||
            url.startsWith(HTTPS_PREFIX, ignoreCase = true)
        if (!isHttp) return UrlValidation.Invalid(InvalidUrlReason.NOT_HTTP)
        if (url.length > MAX_URL_LENGTH) {
            return UrlValidation.Invalid(InvalidUrlReason.TOO_LONG)
        }
        // 空白・制御文字は host だけでなく URL 全体で拒否する
        // （パス/クエリへの改行混入によるログ偽造を防ぐ。ブラウザは正規化しますが v1 は厳格）。
        if (url.any { it.isWhitespace() || it.isISOControl() }) {
            return UrlValidation.Invalid(InvalidUrlReason.MALFORMED)
        }
        val hostName = hostOf(url)
        if (hostName.isEmpty()) return UrlValidation.Invalid(InvalidUrlReason.MALFORMED)
        return UrlValidation.Valid(url, hostName)
    }

    /**
     * 検証済み URL から host 名（ポート・userinfo・path を除く）を取り出す。
     * 空 host は [validate] が MALFORMED で弾いているため、Valid には非空の host が伴う。
     */
    fun hostOf(url: String): String {
        // scheme:// 以降から host 部分を取り出す（userinfo は @ の後を host とみなす）
        val afterScheme = url.substring(url.indexOf("://") + 3)
        val hostAndPort = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        return hostAndPort.substringAfterLast('@').substringBefore(':')
    }
}
