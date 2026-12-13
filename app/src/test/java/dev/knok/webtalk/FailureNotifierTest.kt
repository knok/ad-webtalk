package dev.knok.webtalk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** FailureNotifier の純粋部分（種別マッピング・メッセージ）の検証。 */
class FailureNotifierTest {

    @Test
    fun mapsLoadReasonsToRegistryKinds() {
        assertEquals(FailureKind.TIMEOUT, FailureMessages.fromLoad(LoadFailureReason.TIMEOUT))
        assertEquals(FailureKind.HTTP_ERROR, FailureMessages.fromLoad(LoadFailureReason.HTTP_ERROR))
        assertEquals(FailureKind.IO_ERROR, FailureMessages.fromLoad(LoadFailureReason.IO_ERROR))
    }

    @Test
    fun mapsExtractReasonsToRegistryKinds() {
        assertEquals(
            FailureKind.EXTRACTION_EMPTY,
            FailureMessages.fromExtract(ExtractFailureReason.EMPTY),
        )
        assertEquals(
            FailureKind.EXTRACTION_ERROR,
            FailureMessages.fromExtract(ExtractFailureReason.SCRIPT_ERROR),
        )
        assertEquals(
            FailureKind.EXTRACTION_ERROR,
            FailureMessages.fromExtract(ExtractFailureReason.TIMEOUT),
        )
    }

    @Test
    fun httpErrorMessageIncludesStatusCode() {
        assertEquals("ページが開けません（404）", FailureMessages.messageFor(FailureKind.HTTP_ERROR, 404))
        assertEquals("ページが開けません", FailureMessages.messageFor(FailureKind.HTTP_ERROR))
    }

    @Test
    fun everyKindHasNonBlankMessage() {
        for (kind in FailureKind.entries) {
            assertTrue("message blank for $kind", FailureMessages.messageFor(kind).isNotBlank())
        }
    }

    @Test
    fun onlyExtractionEmptySuggestsLogin() {
        for (kind in FailureKind.entries) {
            assertEquals(
                "suggestsLogin mismatch for $kind",
                kind == FailureKind.EXTRACTION_EMPTY,
                FailureMessages.suggestsLogin(kind),
            )
        }
    }
}