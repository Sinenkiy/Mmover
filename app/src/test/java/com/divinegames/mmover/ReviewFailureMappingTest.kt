package com.divinegames.mmover

import org.junit.Assert.*
import org.junit.Test
import ru.rustore.sdk.review.errors.RuStoreRequestLimitReached
import ru.rustore.sdk.review.errors.RuStoreReviewExists
import ru.rustore.sdk.core.exception.RuStoreNotInstalledException
import ru.rustore.sdk.core.exception.RuStoreOutdatedException
import ru.rustore.sdk.core.exception.RuStoreUserUnauthorizedException

class ReviewFailureMappingTest {
    private val cases = listOf(
        RuStoreRequestLimitReached() to ReviewFailure.RATE_LIMITED,
        RuStoreReviewExists() to ReviewFailure.ALREADY_REVIEWED,
        RuStoreNotInstalledException() to ReviewFailure.STORE_MISSING,
        RuStoreUserUnauthorizedException() to ReviewFailure.LOGIN_REQUIRED,
        RuStoreOutdatedException() to ReviewFailure.STORE_OUTDATED
    )

    @Test fun manualErrorsDistinguishActualSdkTypesIncludingWrappedCauses() {
        for ((error, expected) in cases) {
            assertEquals(expected, RuStoreReviewGateway.classifyFailure(error, detailed = true))
            assertEquals(expected, RuStoreReviewGateway.classifyFailure(IllegalStateException(error), detailed = true))
        }
    }

    @Test fun automaticFlowKeepsItsExistingClassification() {
        for ((error, _) in cases) assertEquals(
            if (error is RuStoreReviewExists) ReviewFailure.ALREADY_REVIEWED else ReviewFailure.UNAVAILABLE,
            RuStoreReviewGateway.classifyFailure(error))
    }

    @Test fun unknownAndCyclicCausesRemainUnavailable() {
        val a = Exception("a"); val b = Exception("b", a); a.initCause(b)
        assertEquals(ReviewFailure.UNAVAILABLE, RuStoreReviewGateway.classifyFailure(a, detailed = true))
    }
}
