package dev.knok.webtalk

import android.webkit.WebView

/** 記事ページ読み込みの失敗理由。 */
enum class LoadFailureReason { TIMEOUT, HTTP_ERROR, IO_ERROR }

/**
 * 読み込み成功した記事ページ。
 * 呼び出し側（T6 サービス）は抽出完了後、main thread で [ArticleLoader.destroy] すること（決定 #12）。
 */
class LoadedArticle(val webView: WebView, val finalUrl: String)

/** 読み込み結果。失敗時は WebView は既に破棄済み。 */
sealed interface LoadResult {
    data class Success(val page: LoadedArticle) : LoadResult

    /** [statusCode] は HTTP_ERROR 時の HTTP ステータス（他は null。失敗通知の文言用に保持）。 */
    data class Failure(val reason: LoadFailureReason, val statusCode: Int? = null) : LoadResult
}

/**
 * 記事ページのソースを取得する（ADR 0001）。
 * interface 化により、将来のログイン対応 WebView 実装への差し替えを可能にする。
 *
 * [load] は内部で main thread へ切り替えるため、任意のスレッドから呼べる。
 * [destroy] は main thread からの呼び出しが必須（WebView スレッド制約、決定 #12）。
 */
interface ArticleLoader {
    /**
     * [url] を読み込み、成功時 [LoadResult.Success]、タイムアウト/エラー時 [LoadResult.Failure]。
     * 呼び出しコルーチンのキャンセル時は WebView を破棄して終了する（連続共有時の世代断）。
     */
    suspend fun load(url: String): LoadResult

    /** 読み込み済みページを破棄する。main thread のみ。 */
    fun destroy(page: LoadedArticle)
}
