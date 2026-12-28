package dev.knok.webtalk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChunkerTest {
    @Test
    fun emptyTextReturnsEmptyList() {
        assertEquals(emptyList<String>(), Chunker.chunk(""))
        assertEquals(emptyList<String>(), Chunker.chunk("   \n  "))
    }

    @Test
    fun singleSentenceStaysOneChunk() {
        val text = "これは一文です。"
        assertEquals(listOf(text), Chunker.chunk(text))
    }

    @Test
    fun eachSentenceIsItsOwnChunk() {
        val text = "一文目です。二文目です。三文目です。"
        assertEquals(listOf("一文目です。", "二文目です。", "三文目です。"), Chunker.chunk(text))
    }

    @Test
    fun longTextSplitsIntoSentences() {
        val sentence = "あ" + "い" + "う" // 3字
        val text = List(1000) { "$sentence。" }.joinToString("") // 4000字
        val chunks = Chunker.chunk(text)
        assertEquals(1000, chunks.size) // 文 1 チャンク（パッキングしない）
        chunks.forEach { assertTrue(it.length <= Chunker.MAX_CHUNK_CHARS) }
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun sentenceLongerThanMaxIsHardSplit() {
        val text = "a".repeat(Chunker.MAX_CHUNK_CHARS * 2 + 10)
        val chunks = Chunker.chunk(text)
        assertTrue(chunks.size >= 3)
        chunks.forEach { assertTrue(it.length <= Chunker.MAX_CHUNK_CHARS) }
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun newlineEndsSentence() {
        val text = "一行目\n二行目。三行目！"
        val chunks = Chunker.chunk(text)
        assertEquals(text, chunks.joinToString(""))
        assertTrue(chunks.all { it.length <= Chunker.MAX_CHUNK_CHARS })
    }

    @Test
    fun noChunkExceedsMax() {
        val text = List(5000) { "文。" }.joinToString("")
        val chunks = Chunker.chunk(text)
        assertTrue(chunks.isNotEmpty())
        chunks.forEach { assertTrue("chunk over max: ${it.length}", it.length <= Chunker.MAX_CHUNK_CHARS) }
        assertEquals(text, chunks.joinToString(""))
    }

    @Test
    fun blankLinesPreserveRoundTrip() {
        val text = "段落1\n\n段落2\n\n\n段落3"
        val chunks = Chunker.chunk(text)
        assertEquals(text, chunks.joinToString(""))
        chunks.forEach { assertTrue(it.length <= Chunker.MAX_CHUNK_CHARS) }
    }
}
