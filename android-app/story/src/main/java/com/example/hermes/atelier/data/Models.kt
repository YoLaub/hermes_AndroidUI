package com.example.hermes.atelier.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What the relay answers under /api/story (story/service.py). Unknown fields are ignored. */
@Serializable
data class Idea(val id: String, val text: String, @SerialName("created_at") val createdAt: String = "")

@Serializable
data class Story(
    val id: String,
    val title: String,
    val pitch: String = "",
    val state: String = "reserve",
    val format: String? = null,
    @SerialName("core_ready") val coreReady: Boolean = false,
    val mark: Int = 0,
    @SerialName("created_at") val createdAt: String = "",
    /** The agent's last question, in the list of stories only. */
    val question: String? = null,
)

/** One element of the notebook; [quote] holds the person's own words when they said it. */
@Serializable
data class Entry(
    val id: String,
    val kind: String,
    val title: String = "",
    val content: String,
    val certainty: String = "sure",
    val origin: String = "person",
    val quote: String = "",
)

@Serializable
data class Scene(
    val id: String = "",
    val title: String,
    val summary: String = "",
    val place: String = "",
    val who: List<String> = emptyList(),
    val wants: String = "",
    val changes: String = "",
    val act: Int? = null,
    val sequence: String? = null,
    val notes: String = "",
    val origin: String = "person",
)

/** What a proposal would replace: a scene has a summary, an element has a content. */
@Serializable
data class Before(val title: String = "", val content: String = "", val summary: String = "")

@Serializable
data class Proposal(
    val id: String,
    val kind: String,
    val title: String = "",
    val content: String,
    val scene: Scene? = null,
    val before: Before? = null,
    @SerialName("turn_id") val turnId: String? = null,
)

@Serializable
data class Advice(
    val format: String,
    val why: String = "",
    val second: String? = null,
    @SerialName("why_second") val whySecond: String? = null,
)

/** A message of the person (`pending`, `answered`, `failed`) or an answer of the agent. */
@Serializable
data class Turn(
    val id: String,
    val author: String,
    val text: String = "",
    val status: String,
    @SerialName("error_code") val errorCode: String? = null,
    val question: String = "",
    val leads: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val advice: Advice? = null,
    /** Ids of the elements noted from the person's words, and the change that undoes them together. */
    val noted: List<String> = emptyList(),
    @SerialName("noted_group") val notedGroup: String? = null,
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class Notebook(
    val story: Story,
    val entries: List<Entry> = emptyList(),
    val scenes: List<Scene> = emptyList(),
    val proposals: List<Proposal> = emptyList(),
    val turns: List<Turn> = emptyList(),
    val ideas: List<Idea> = emptyList(),
)

/** What a write answers: the change to undo, and the row or story it made. */
@Serializable
data class Done(
    @SerialName("change_group") val changeGroup: String? = null,
    val id: String? = null,
    @SerialName("story_id") val storyId: String? = null,
)
