package com.example.hermes.core.notice

private const val RESPONSE = "\n## Response\n"

/** The part of a job's result file meant for the user: the agent's answer, or a script's output, without the prompt. */
fun jobResultText(content: String): String {
    // The prompt comes first and may contain the same heading: its size line marks the real one.
    val from = content.indexOf("**Response Characters:**").coerceAtLeast(0)
    val response = content.indexOf(RESPONSE, from)
    if (response >= 0) return content.substring(response + RESPONSE.length).trim()
    if ("**Mode:** no_agent" in content) content.indexOf("\n---\n").let { if (it >= 0) return content.substring(it + 5).trim() }
    return content.trim()
}
