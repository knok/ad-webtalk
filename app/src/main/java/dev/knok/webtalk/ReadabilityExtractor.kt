package dev.knok.webtalk

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.ValueCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import kotlin.coroutines.resume

/**
 * Readability.js による本文抽出（ADR 0001 / Q8）。
 *
 * vendor 済み Readability.js（assets/readability.js）をページ WebView に注入し、
 * parse() で title と textContent（見出し＋本文ブロック、Q8）を取得する。
 * 空結果はエラー（EMPTY）とし、呼び出し側は NanoFallbackExtractor へフォールバックする（ADR 0002）。
 *
 * JS 実行・evaluateJavascript コールバック・タイムアウト判定はすべて main thread（決定 #12）。
 */
class ReadabilityExtractor(private val context: Context) : ArticleExtractor {

    private val script: String by lazy {
        context.assets.open(ASSET).bufferedReader().use { it.readText() } + EPILOGUE
    }

    override suspend fun extract(page: LoadedArticle): ExtractResult =
        withContext(Dispatchers.Main) {
            val handler = Handler(Looper.getMainLooper())
            suspendCancellableCoroutine { cont ->
                var finished = false
                fun complete(result: ExtractResult) {
                    if (!finished && cont.isActive) {
                        finished = true
                        cont.resume(result)
                    }
                }

                val timeout = Runnable {
                    complete(ExtractResult.Failure(ExtractFailureReason.TIMEOUT))
                }
                // removeCallbacks はスレッドセーフなため、キャンセルスレッドから直呼びでよい
                cont.invokeOnCancellation { handler.removeCallbacks(timeout) }
                handler.postDelayed(timeout, TIMEOUT_MS)

                page.webView.evaluateJavascript(script, object : ValueCallback<String?> {
                    override fun onReceiveValue(value: String?) {
                        if (value == null) {
                            // 注入失敗（スクリプトのコンパイルエラー等）: タイムアウトを待たず即時失敗
                            handler.removeCallbacks(timeout)
                            complete(
                                ExtractResult.Failure(ExtractFailureReason.SCRIPT_ERROR)
                            )
                            return
                        }
                        page.webView.evaluateJavascript(
                            PARSE_SCRIPT,
                            object : ValueCallback<String?> {
                                override fun onReceiveValue(raw: String?) {
                                    handler.removeCallbacks(timeout)
                                    complete(parse(raw))
                                }
                            },
                        )
                    }
                })
            }
        }

    private fun parse(raw: String?): ExtractResult {
        if (raw == null || raw == "null") {
            return ExtractResult.Failure(ExtractFailureReason.EMPTY)
        }
        if (raw == "\"ERR\"") {
            return ExtractResult.Failure(ExtractFailureReason.SCRIPT_ERROR)
        }
        return try {
            // evaluateJavascript は JS 文字列を JSON エンコード済み（クォート＋エスケープ）で返す
            val json = JSONObject("{v:" + raw + "}").getString("v")
            val article = JSONObject(json)
            val text = article.optString("text", "")
            if (text.isBlank()) {
                ExtractResult.Failure(ExtractFailureReason.EMPTY)
            } else {
                ExtractResult.Success(
                    title = article.optString("title", "").ifBlank { null },
                    text = text,
                )
            }
        } catch (e: JSONException) {
            ExtractResult.Failure(ExtractFailureReason.SCRIPT_ERROR)
        }
    }

    companion object {
        private const val ASSET = "readability.js"

        /** 抽出全体タイムアウト[estimated]（実機調整は TODOS）。 */
        private const val TIMEOUT_MS = 10_000L

        /** ライブラリのトップレベル function Readability を global として明示（eval 形式への耐性）。 */
        private const val EPILOGUE = "\nwindow.Readability = window.Readability || Readability;\n"

        private val PARSE_SCRIPT = """
            (function () {
              try {
                var doc = document.cloneNode(true);
                // progressive disclosure（hidden="until-found"）の解除。
                // Readability.js は hidden 属性付きノードを本文から除外するため、
                // 初回アクセスで節が畳み込まれているページ（例: Wikipedia の
                // collapsible sections）では lead 以外を抽出できない。
                // "until-found" は「見つかるまで隠す」最適化であり本文なので除去する。
                doc.querySelectorAll('[hidden="until-found"]').forEach(function (el) {
                  el.removeAttribute("hidden");
                });
                var article = new Readability(doc).parse();
                if (!article || !article.textContent || article.textContent.trim().length === 0) {
                  return null;
                }
                return JSON.stringify({ title: article.title || "", text: article.textContent });
              } catch (e) {
                return "ERR";
              }
            })()
        """.trimIndent()
    }
}
