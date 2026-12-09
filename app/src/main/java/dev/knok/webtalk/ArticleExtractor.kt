package dev.knok.webtalk

/** 抽出失敗理由。失敗時呼び出し側（T6）は NanoFallbackExtractor へフォールバックする（ADR 0002）。 */
enum class ExtractFailureReason { EMPTY, SCRIPT_ERROR, TIMEOUT }

/**
 * 抽出結果。text は見出し＋本文ブロックを文書順に連結したもの（Q8）。
 * 空結果はエラー（EMPTY）として扱う。
 */
sealed interface ExtractResult {
    data class Success(val title: String?, val text: String) : ExtractResult
    data class Failure(val reason: ExtractFailureReason) : ExtractResult
}

/**
 * 読み込み済み記事ページから本文を抽出する（ADR 0001）。
 *
 * [extract] は内部で main thread へ切り替えるため、任意のスレッドから呼べる。
 * ページ（WebView）の破棄は呼び出し側の責務（T6 が抽出完了後に main thread で破棄、決定 #12）。
 */
interface ArticleExtractor {
    suspend fun extract(page: LoadedArticle): ExtractResult
}
