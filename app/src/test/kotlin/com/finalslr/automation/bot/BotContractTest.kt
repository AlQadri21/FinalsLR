package com.finals.lr.automation.bot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BotContractTest {
    @Test
    fun giftBoxEmptyPendingConfirmClaimedAreDistinct() {
        assertEquals(
            GiftBoxState.EMPTY_NO_PENDING,
            GiftBoxClassifier.classify(true, true, false, false, false, false, 0),
        )
        assertEquals(
            GiftBoxState.PENDING,
            GiftBoxClassifier.classify(true, true, true, false, false, false, 0),
        )
        assertEquals(
            GiftBoxState.CONFIRM_DIALOG,
            GiftBoxClassifier.classify(true, true, true, true, false, false, 1),
        )
        assertEquals(
            GiftBoxState.CLAIMED_VERIFIED,
            GiftBoxClassifier.classify(true, true, false, false, true, true, 1),
        )
        // Header terbuka, Accept All tidak ada = kosong/sudah claim.
        assertEquals(
            GiftBoxState.EMPTY_NO_PENDING,
            GiftBoxClassifier.classify(true, false, false, false, false, false, 0),
        )
        // Sisa isi sesudah Accept All + OK = claim manual, terminal.
        assertEquals(
            GiftBoxState.LEFTOVER_MANUAL_CLAIM,
            GiftBoxClassifier.classify(
                headerUsable = true,
                acceptAllUsable = true,
                acceptAllActive = true,
                okUsable = false,
                rewardsUsable = false,
                claimEvidence = false,
                acceptTaps = 1,
                confirmedOk = true,
            ),
        )
        assertEquals(
            GiftBoxState.UNKNOWN,
            GiftBoxClassifier.classify(false, false, false, false, false, false, 0),
        )
    }

    @Test
    fun unreadableRerollIsUnknownNotFail() {
        assertEquals(
            RerollVerdict.PASS,
            RerollVerdictPolicy.verdict(true, false, listOf("Izuku")),
        )
        assertEquals(
            RerollVerdict.FAIL_CONFIRMED,
            RerollVerdictPolicy.verdict(false, true, listOf("Cony")),
        )
        // Teks OCR ada tapi kartu pertama tidak konsisten: bukan vonis jelek.
        assertEquals(
            RerollVerdict.UNKNOWN_NEEDS_REVIEW,
            RerollVerdictPolicy.verdict(false, false, listOf("SampahOcr")),
        )
        assertEquals(
            RerollVerdict.UNKNOWN_NEEDS_REVIEW,
            RerollVerdictPolicy.verdict(false, false, emptyList()),
        )
        assertTrue(RerollVerdictPolicy.mustQuarantine(RerollVerdict.UNKNOWN_NEEDS_REVIEW))
    }

    @Test
    fun transitionLogCarriesEvidence() {
        val line = BotContract.transitionLog(
            mode = "NEW",
            from = "GIFT_BOX_PENDING",
            to = "GIFT_BOX_CLAIMED_VERIFIED",
            action = "accept-all-ok",
            evidence = "popup_ok:0.889",
            result = "verified",
        )
        assertTrue(line.contains("evt=transition"))
        assertTrue(line.contains("from=GIFT_BOX_PENDING"))
        assertTrue(line.contains("evidence=popup_ok:0.889"))
    }
}
