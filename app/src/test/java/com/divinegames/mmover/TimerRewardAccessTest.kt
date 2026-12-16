package com.divinegames.mmover

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class TimerRewardAccessTest {
    private class Store : RewardAccessStore {
        var record = RewardAccessRecord()
        var writes = 0
        override fun read() = record
        override fun write(record: RewardAccessRecord) { this.record = record; writes++ }
    }
    private var now = ZonedDateTime.parse("2026-10-30T23:59:59+01:00[Europe/Berlin]")

    @Test fun timerAndStealthRewardsAreIndependent() {
        val timer = RewardAccess(Store()) { now }
        val stealth = RewardAccess(Store()) { now }
        RewardSession(timer::grant).reward()
        assertTrue(timer.hasAccess())
        assertFalse(stealth.hasAccess())
        assertFalse(stealth.isEnabled())
        now = now.plusDays(1)
        RewardSession(stealth::grant).reward()
        assertTrue(stealth.isEnabled())
        assertFalse(timer.hasAccess())
    }

    @Test fun disablingFeatureKeepsTodaysEntitlementButNotNextDays() {
        val access = RewardAccess(Store()) { now }
        access.grant()
        access.setEnabled(false)
        assertFalse(access.isEnabled())
        assertTrue(access.hasAccess())
        now = now.plusSeconds(1)
        assertFalse(access.hasAccess())
        assertFalse(access.setEnabled(true))
    }

    @Test fun verifiedPurchaseAllowsAccessWithoutForgingRewardOrEnablingStealth() {
        val store = Store()
        val access = RewardAccess(store, permanentAccess = { true }) { now }
        assertTrue(access.hasAccess())
        assertFalse(access.isEnabled())
        assertEquals(0, store.writes)
        assertTrue(access.setEnabled(true))
        assertEquals("", store.record.date)
        now = now.plusYears(1)
        val restored = RewardAccess(store, permanentAccess = { true }) { now }
        assertTrue(restored.hasAccess())
        assertTrue(restored.isEnabled())
    }

    @Test fun revokedPurchaseDoesNotLeavePermanentAccessBehind() {
        val store = Store()
        var purchased = true
        val access = RewardAccess(store, permanentAccess = { purchased }) { now }
        assertTrue(access.setEnabled(true))
        purchased = false
        assertFalse(access.hasAccess())
        assertFalse(access.isEnabled())
        assertEquals(RewardAccessRecord(), store.record)
    }

    @Test fun earnedDailyAccessStillWorksIfPermanentAccessIsRevoked() {
        var purchased = true
        val access = RewardAccess(Store(), permanentAccess = { purchased }) { now }
        access.grant()
        purchased = false
        assertTrue(access.hasAccess())
        now = now.plusSeconds(1)
        assertFalse(access.hasAccess())
    }

    @Test fun dismissedPresentationCannotRewardAnotherFeatureOrRewardTwice() {
        val timerStore = Store()
        val stealthStore = Store()
        val timer = RewardAccess(timerStore) { now }
        val stealth = RewardAccess(stealthStore) { now }
        val oldStealthPresentation = RewardSession(stealth::grant)
        oldStealthPresentation.close()
        val timerPresentation = RewardSession(timer::grant)
        oldStealthPresentation.reward()
        timerPresentation.reward()
        timerPresentation.reward()
        timerPresentation.close()
        timerPresentation.reward()
        assertEquals(0, stealthStore.writes)
        assertEquals(1, timerStore.writes)
    }

    @Test fun disposedScreenCannotGrantOrAdvertiseAccess() {
        val access = RewardAccess(Store(), permanentAccess = { true }) { now }
        val scheduler = object : TaskScheduler {
            override val nowMs = 0L
            override fun schedule(delayMs: Long, action: () -> Unit): () -> Unit = {}
        }
        val controller = RewardAccessController(access, scheduler) {}
        assertTrue(controller.hasAccess())
        controller.close()
        controller.grant()
        assertFalse(controller.hasAccess())
    }
}
