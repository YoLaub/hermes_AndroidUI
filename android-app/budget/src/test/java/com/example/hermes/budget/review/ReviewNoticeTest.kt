package com.example.hermes.budget.review

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewNoticeTest {
    @Test
    fun aNewReviewIsAnnouncedOnce() {
        assertTrue(ReviewNotice.shouldNotify(latestId = "r2", seenId = "r1", notifiedId = "r1"))
        assertFalse(ReviewNotice.shouldNotify(latestId = "r2", seenId = "r1", notifiedId = "r2"))
    }

    @Test
    fun aReviewAlreadyOpenedInTheAppIsNotAnnounced() {
        assertFalse(ReviewNotice.shouldNotify(latestId = "r2", seenId = "r2", notifiedId = null))
    }

    @Test
    fun noReviewNoNotice() {
        assertFalse(ReviewNotice.shouldNotify(latestId = null, seenId = null, notifiedId = null))
    }

    @Test
    fun theFirstReviewEverIsAnnounced() {
        assertTrue(ReviewNotice.shouldNotify(latestId = "r1", seenId = null, notifiedId = null))
    }
}
