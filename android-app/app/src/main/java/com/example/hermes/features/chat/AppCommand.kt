package com.example.hermes.features.chat

import com.example.hermes.core.model.CommandInfo

/** A slash command the app runs itself, as the WebUI does, instead of sending it to the agent as a message. */
sealed interface AppCommand {
    data object Stop : AppCommand
    data object Undo : AppCommand
    data object Retry : AppCommand
    data class Title(val name: String) : AppCommand
    /** A command Hermes knows but the app cannot run: it is refused rather than sent to the agent. */
    data class Unsupported(val name: String) : AppCommand
}

/** Commands handled elsewhere in the app ("/new", "/restart", "/goal") plus the ones [appCommandOf] runs. */
private val RUN_BY_APP = setOf("new", "restart", "goal", "stop", "undo", "retry", "title")

private fun CommandInfo.bareName() = name.trim().removePrefix("/").lowercase()

/**
 * The command [text] asks for, or null when it is ordinary text for the agent. A slash word that is
 * not a known command (a path, a skill name) still goes to the agent, as before.
 */
fun appCommandOf(text: String, known: List<CommandInfo>): AppCommand? {
    val trimmed = text.trim()
    if (!trimmed.startsWith("/")) return null
    val name = trimmed.drop(1).substringBefore(' ').lowercase()
    val args = trimmed.drop(1).substringAfter(' ', "").trim()
    if (known.none { it.bareName() == name }) return null
    return when (name) {
        "stop" -> AppCommand.Stop
        "undo" -> AppCommand.Undo
        "retry" -> AppCommand.Retry
        "title" -> if (args.isEmpty()) AppCommand.Unsupported(name) else AppCommand.Title(args)
        in RUN_BY_APP -> null
        else -> AppCommand.Unsupported(name)
    }
}

/** The suggestions worth offering: only commands the app actually runs, each once and written with its slash. */
fun commandsTheAppRuns(all: List<CommandInfo>): List<CommandInfo> =
    all.filter { it.bareName() in RUN_BY_APP }
        .distinctBy { it.bareName() }
        .map { it.copy(name = "/" + it.bareName()) }
