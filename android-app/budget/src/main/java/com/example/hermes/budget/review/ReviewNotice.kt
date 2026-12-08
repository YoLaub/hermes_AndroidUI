package com.example.hermes.budget.review

/** When the background check announces a review: a new one, not yet opened in the app, not already announced. */
object ReviewNotice {
    fun shouldNotify(latestId: String?, seenId: String?, notifiedId: String?): Boolean =
        latestId != null && latestId != seenId && latestId != notifiedId
}
