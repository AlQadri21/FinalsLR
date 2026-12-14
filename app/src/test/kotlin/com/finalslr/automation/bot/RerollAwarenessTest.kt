package com.finals.lr.automation.bot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RerollAwarenessTest {

    @Test
    fun claimableFromGlowAndBadge() {
        assertEquals(
            SevenDayTicketStatus.BISA_DI_CLAIM,
            SevenDayTicketChecklist.classify(SevenDayEvidence(claimGlowVisible = true)),
        )
        assertEquals(
            SevenDayTicketStatus.BISA_DI_CLAIM,
            SevenDayTicketChecklist.classify(
                SevenDayEvidence(home7dVisible = true, newBadgeVisible = true),
            ),
        )
        assertFalse(SevenDayTicketStatus.BISA_DI_CLAIM.terverifikasi)
    }

    @Test
    fun claimedFromRewardsOrBadgeGoneAfterClaimTap() {
        assertEquals(
            SevenDayTicketStatus.SUDAH_DI_CLAIM,
            SevenDayTicketChecklist.classify(SevenDayEvidence(rewardsObtainedVisible = true)),
        )
        assertEquals(
            SevenDayTicketStatus.SUDAH_DI_CLAIM,
            SevenDayTicketChecklist.classify(
                SevenDayEvidence(
                    home7dVisible = true,
                    claimTapDone = true,
                    returnedHomeAfterClaimTap = true,
                ),
            ),
        )
    }

    @Test
    fun badgeStillThereAfterClaimTapIsNotVerified() {
        val status = SevenDayTicketChecklist.classify(
            SevenDayEvidence(
                home7dVisible = true,
                newBadgeVisible = true,
                claimTapDone = true,
                returnedHomeAfterClaimTap = true,
            ),
        )
        assertEquals(SevenDayTicketStatus.BISA_DI_CLAIM, status)
        assertFalse(SevenDayTicketChecklist.canProceedToGiftBox(status))
    }

    @Test
    fun lockedAndClaimedFromOcrText() {
        assertEquals(
            SevenDayTicketStatus.BELUM_BISA_DI_CLAIM,
            SevenDayTicketChecklist.classifyOcrText("Day 2 Locked Unlock tomorrow"),
        )
        assertEquals(
            SevenDayTicketStatus.SUDAH_DI_CLAIM,
            SevenDayTicketChecklist.classifyOcrText("Already claimed"),
        )
        assertEquals(
            SevenDayTicketStatus.BISA_DI_CLAIM,
            SevenDayTicketChecklist.classifyOcrText("Claim"),
        )
        assertNull(SevenDayTicketChecklist.classifyOcrText("7 Day Event"))
        assertNull(SevenDayTicketChecklist.classifyOcrText(""))
        assertNull(SevenDayTicketChecklist.classifyOcrText(null))
    }

    @Test
    fun unreadableAndNotFoundBlockGiftBoxAndGacha() {
        assertEquals(
            SevenDayTicketStatus.TIDAK_TERBACA,
            SevenDayTicketChecklist.classify(SevenDayEvidence(home7dVisible = true)),
        )
        assertEquals(
            SevenDayTicketStatus.TIDAK_DITEMUKAN,
            SevenDayTicketChecklist.classify(SevenDayEvidence()),
        )
        for (status in listOf(
            SevenDayTicketStatus.BELUM_DICEK,
            SevenDayTicketStatus.BISA_DI_CLAIM,
            SevenDayTicketStatus.TIDAK_DITEMUKAN,
            SevenDayTicketStatus.TIDAK_TERBACA,
        )) {
            assertFalse(SevenDayTicketChecklist.canProceedToGiftBox(status))
            assertFalse(
                SevenDayTicketChecklist.canProceedToTicketGacha(
                    status, giftBoxChecked = true, ticketsClaimed = true,
                ),
            )
        }
    }

    @Test
    fun verifiedStatusesProceedOnlyAfterGiftBoxChecked() {
        assertTrue(
            SevenDayTicketChecklist.canProceedToGiftBox(SevenDayTicketStatus.SUDAH_DI_CLAIM),
        )
        assertTrue(
            SevenDayTicketChecklist.canProceedToGiftBox(
                SevenDayTicketStatus.BELUM_BISA_DI_CLAIM,
            ),
        )
        assertFalse(
            SevenDayTicketChecklist.canProceedToTicketGacha(
                SevenDayTicketStatus.SUDAH_DI_CLAIM,
                giftBoxChecked = false,
                ticketsClaimed = false,
            ),
        )
        assertTrue(
            SevenDayTicketChecklist.canProceedToTicketGacha(
                SevenDayTicketStatus.SUDAH_DI_CLAIM,
                giftBoxChecked = true,
                ticketsClaimed = false,
            ),
        )
        assertEquals(
            SevenDayTicketStatus.TIKET_SUDAH_ADA,
            SevenDayTicketChecklist.classify(SevenDayEvidence(ticketPullVisible = true)),
        )
    }

    @Test
    fun emptyTicketRechecksSevenDayBounded() {
        assertTrue(SevenDayTicketChecklist.shouldRecheckSevenDay(0))
        assertTrue(SevenDayTicketChecklist.shouldRecheckSevenDay(1))
        assertFalse(SevenDayTicketChecklist.shouldRecheckSevenDay(2))
        assertTrue(
            SevenDayTicketChecklist.shouldCheckSevenDayAgain(
                2, SevenDayTicketStatus.TIDAK_TERBACA,
            ),
        )
        assertFalse(
            SevenDayTicketChecklist.shouldCheckSevenDayAgain(
                3, SevenDayTicketStatus.TIDAK_TERBACA,
            ),
        )
        assertFalse(
            SevenDayTicketChecklist.shouldCheckSevenDayAgain(
                0, SevenDayTicketStatus.SUDAH_DI_CLAIM,
            ),
        )
    }

    @Test
    fun awarenessKnowsGoalPendingAndMissedStages() {
        val awareness = RerollAwareness()
        awareness.markVerified(RerollStage.RESET)
        awareness.markVerified(RerollStage.LOGIN)
        awareness.markVerified(RerollStage.TUTORIAL)
        awareness.markVerified(RerollStage.STAGE)
        assertEquals(RerollStage.EVENT_7D, awareness.currentGoal())
        assertFalse(awareness.canEnter(RerollStage.GIFT_BOX))

        // Bot menemukan dirinya di Gift Box padahal 7D/tiket belum beres.
        val missed = awareness.detectMissedBefore(RerollStage.GIFT_BOX)
        assertEquals(listOf(RerollStage.EVENT_7D, RerollStage.TIKET), missed)
        assertEquals(
            RerollStageStatus.TERLEWAT_BELUM_BERES,
            awareness.status(RerollStage.EVENT_7D),
        )

        awareness.markVerified(RerollStage.EVENT_7D)
        awareness.markVerified(RerollStage.TIKET)
        assertTrue(awareness.canEnter(RerollStage.GIFT_BOX))
        assertEquals(RerollStage.GIFT_BOX, awareness.currentGoal())
    }

    @Test
    fun awarenessReopenAndScreenClassification() {
        val awareness = RerollAwareness()
        RerollStage.entries.forEach { awareness.markVerified(it) }
        assertNull(awareness.currentGoal())
        awareness.reopen(RerollStage.EVENT_7D)
        awareness.reopen(RerollStage.TIKET)
        awareness.reopen(RerollStage.GIFT_BOX)
        assertEquals(RerollStage.EVENT_7D, awareness.currentGoal())
        assertFalse(awareness.canEnter(RerollStage.GACHA))

        assertEquals(
            RerollScreenState.HOME_LOBBY,
            RerollAwareness.classifyScreen("home_7d"),
        )
        assertEquals(
            RerollScreenState.EVENT_7D,
            RerollAwareness.classifyScreen("new_players_glow"),
        )
        assertEquals(
            RerollScreenState.GIFT_BOX,
            RerollAwareness.classifyScreen("giftbox_header"),
        )
        assertEquals(
            RerollScreenState.GACHA,
            RerollAwareness.classifyScreen("gacha_header"),
        )
        assertEquals(
            RerollScreenState.UNKNOWN,
            RerollAwareness.classifyScreen("tidak_dikenal"),
        )
        awareness.observeScreen(RerollScreenState.HOME_LOBBY)
        val log = awareness.decisionLog("buka-7D", "cek ke-1")
        // v0.7.19: output utama format rapi, evt ringkas menempel di belakang.
        assertTrue(log.startsWith("7D | Buka 7D | Cek ke 1"))
        assertTrue(log.contains("[evt=decision mode=REROLL goal=7D screen=HOME_LOBBY action=buka-7D]"))
        assertFalse(log.contains("pending=["))
    }
}
