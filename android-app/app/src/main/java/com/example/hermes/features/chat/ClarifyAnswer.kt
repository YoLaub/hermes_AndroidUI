package com.example.hermes.features.chat

/** The answer to send for a typed clarify reply, or null when there is nothing to send. */
fun clarifyFreeTextAnswer(text: String): String? = text.trim().ifEmpty { null }
