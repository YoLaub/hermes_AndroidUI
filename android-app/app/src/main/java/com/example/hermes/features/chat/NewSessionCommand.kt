package com.example.hermes.features.chat

/** True when the text is the "/new" command, which opens a fresh conversation instead of reaching the agent. */
fun isNewSessionCommand(text: String): Boolean = text.trim().equals("/new", ignoreCase = true)
