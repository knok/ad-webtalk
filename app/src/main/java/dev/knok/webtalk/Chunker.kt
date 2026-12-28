package dev.knok.webtalk

/**
 * 読み上げテキストを TTS が処理できるサイズに分割する。
 *
 * 文境界（。！？!\n）でまず文に分割し、[maxChars] まで貪欲に詰める。
 * 単文が maxChars を超える場合のみ文末強制的に分割する。
 *
 * maxChars は TTS エンジン制限（speak 1 回 ~4000 字）だけでなく、**再開/seek の粒度**
 * としても選ぶ（ADR-0004）。旧 4000 字では通常記事がチャンク 1 個になり、
 * 一時停止後の再開＝最初からだった。500 字（文パッキング）で文頭粒度の再開と
 * slider seek を成立させる。
 */
object Chunker {
    const val MAX_CHUNK_CHARS = 500

    private val sentenceEnders = charArrayOf('。', '！', '？', '!', '?', '\n')

    fun chunk(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        for (sentence in splitSentences(text)) {
            if (sentence.length > MAX_CHUNK_CHARS) {
                flush(current, chunks)
                chunks += hardSplit(sentence)
                continue
            }
            if (current.length + sentence.length > MAX_CHUNK_CHARS) {
                flush(current, chunks)
            }
            current.append(sentence)
        }
        flush(current, chunks)
        return chunks
    }

    private fun flush(sb: StringBuilder, out: MutableList<String>) {
        if (sb.isNotEmpty()) {
            out += sb.toString()
            sb.setLength(0)
        }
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
