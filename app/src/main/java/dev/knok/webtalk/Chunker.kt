package dev.knok.webtalk

/**
 * 読み上げテキストを TTS が処理できるサイズに分割する。
 *
 * 文境界（。！？!\n）で文に分割し、**文 1 つ = チャンク 1 つ**とする。
 * 単文が [MAX_CHUNK_CHARS] を超える場合のみ文末強制的に分割する。
 *
 * 粒度は TTS エンジン制限（speak 1 回 ~4000 字）だけでなく、**再開/seek の粒度**
 * として選ぶ（ADR-0004）。文 1 チャンクなので一時停止後の再開＝文頭から
 * （ドリフト ≤ 1 文）、slider seek も文粒度で効く。
 *
 * 経緯: 旧 4000 字では通常記事がチャンク 1 個で再開＝最初からだった。500 字への
 * 縮小＋文パッキングで改善したが、パッキングのため再開は pack 境界（最大 500 字奥）
 * となり 1 チャンク ≈ 85 秒。chunk 0 途中での再開＝実質「最初から」で、116 字の
 * 短いページは 1 チャンク止まりで slider が動かなかった（実機検証で検出）。
 * 文 1 チャンクにより ADR-0004 が言う「文頭粒度の再開」を真実現する。
 */
object Chunker {
    const val MAX_CHUNK_CHARS = 500

    private val sentenceEnders = charArrayOf('。', '！', '？', '!', '?', '\n')

    fun chunk(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val chunks = mutableListOf<String>()
        for (sentence in splitSentences(text)) {
            // 文 1 つ = チャンク 1 つ（文頭粒度の再開／slider seek — ADR-0004）。
            // 超長文のみ文末強制分割する。
            if (sentence.length > MAX_CHUNK_CHARS) {
                chunks += hardSplit(sentence)
            } else {
                chunks += sentence
            }
        }
        return chunks
    }

    private fun splitSentences(text: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        for (ch in text) {
            cur.append(ch)
            if (ch in sentenceEnders) {
                // 改行等の空白は保持する（ラウンドトリップを維持、TTS 区切りにも有用）
                out += cur.toString()
                cur.setLength(0)
            }
        }
        if (cur.isNotEmpty()) out += cur.toString()
        // 空白のみのセグメント（空行など）は原文の一部なので除外しない（ラウンドトリップ維持）。
        // 全体が空白の入力は chunk() の isBlank() ガードで既に処理済み。
        return out
    }

    private fun hardSplit(sentence: String): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < sentence.length) {
            var end = minOf(i + MAX_CHUNK_CHARS, sentence.length)
            if (end < sentence.length) {
                // 境界の直前（後半側）の空白を優先して区切る
                val space = sentence.lastIndexOf(' ', end)
                if (space > i + MAX_CHUNK_CHARS / 2) end = space
            }
            out += sentence.substring(i, end)
            i = end
        }
        return out
    }
}
