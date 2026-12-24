package com.example.hermes.core.notice

import org.junit.Assert.assertEquals
import org.junit.Test

/** The layout of the files the deployed agent writes in cron/output. */
class JobResultTest {
    @Test
    fun onlyTheAnswerOfTheAgentIsShown() = assertEquals("Trois nouveautés.\n\n## Response rates\nok",
        jobResultText("# Cron Job: veille\n\n**Job ID:** 1\n\n## Prompt\n\nFais la veille\n\n**Response Characters:** 17\n## Response\n\nTrois nouveautés.\n\n## Response rates\nok\n"))

    @Test
    fun aScriptShowsItsOutput() = assertEquals("== done",
        jobResultText("# Cron Job: cleanup\n\n**Mode:** no_agent (script)\n\n---\n\n== done\n"))

    @Test
    fun anUnknownLayoutIsShownWhole() = assertEquals("just text", jobResultText("just text"))
}
