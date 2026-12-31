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
    /** How many scenes the plan aims at, once chosen. */
    val target: Int? = null,
    /** How far the story is, in one line, in the list of stories only. */
    @SerialName("progress_line") val progressLine: String? = null,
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
    val opening: String = "",
    val trigger: String = "",
    val shifts: String = "",
    val mood: String = "",
    val setting: String = "",
    val play: String = "",
    val outfits: String = "",
    val props: String = "",
    val weapons: String = "",
    val sounds: String = "",
    /** In a proposal: only the description is proposed, the rest of the scene stays. */
    @SerialName("details_only") val detailsOnly: Boolean = false,
)

/** What a place or a character looks like, for all its scenes. [names]: the others it has there; [boxes]: only the filled ones. */
@Serializable
data class Sheet(
    val id: String = "",
    val kind: String,
    val title: String,
    val names: List<String> = emptyList(),
    val boxes: Map<String, String> = emptyMap(),
    val origin: String = "person",
    /** Ids of its scenes, and keys of the boxes still needed; counted by the relay. */
    val scenes: List<String> = emptyList(),
    val missing: List<String> = emptyList(),
    /** In a proposal: titles of the sheets that join this one. */
    val merged: List<String> = emptyList(),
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
    val sheet: Sheet? = null,
    val before: Before? = null,
    /** Kept or thrown away as it is. */
    val fixed: Boolean = false,
    @SerialName("turn_id") val turnId: String? = null,
)

@Serializable
data class Advice(
    val format: String,
    val why: String = "",
    val second: String? = null,
    @SerialName("why_second") val whySecond: String? = null,
    val size: Int? = null,
    @SerialName("size_second") val sizeSecond: Int? = null,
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
    /** What was written in the scenes from the person's words, ready to show. */
    @SerialName("noted_details") val notedDetails: List<String> = emptyList(),
    @SerialName("noted_group") val notedGroup: String? = null,
    @SerialName("created_at") val createdAt: String = "",
)

@Serializable
data class CorePoint(val name: String, val text: String, val known: Boolean = false)

/** One thing left before the plan is complete. [to]: the title of a missing scene that paths of a game lead to. */
@Serializable
data class Left(val kind: String, val text: String, @SerialName("scene_id") val sceneId: String? = null, val to: String? = null)

/** Sheets of one kind that serve several scenes. */
@Serializable
data class Family(val done: Int = 0, val total: Int = 0)

/** A sheet to finish, or to open when [sheetId] is null. */
@Serializable
data class SheetLeft(val text: String, val name: String, @SerialName("sheet_kind") val sheetKind: String, @SerialName("sheet_id") val sheetId: String? = null)

/** How far the story is; counted by the relay (story/progress.py). */
@Serializable
data class Progress(
    val stage: String,
    val complete: Boolean = false,
    val line: String,
    val core: List<CorePoint> = emptyList(),
    val scenes: Int = 0,
    val target: Int? = null,
    val paths: Int = 0,
    @SerialName("paths_closed") val pathsClosed: Int = 0,
    val left: List<Left> = emptyList(),
    /** Scenes whose description is whole, and the others. */
    val described: Int = 0,
    @SerialName("to_describe") val toDescribe: List<Left> = emptyList(),
    val sheets: Map<String, Family> = emptyMap(),
    @SerialName("sheets_left") val sheetsLeft: List<SheetLeft> = emptyList(),
)

/** One box a change would rewrite, ready to show. */
@Serializable
data class RevisionField(val label: String, val before: String = "", val after: String = "")

/** A scene, a sheet or an element of the notebook that a change would rewrite or take away. */
@Serializable
data class RevisionChange(val id: String, val title: String, val remove: Boolean = false, val fields: List<RevisionField> = emptyList())

/** A change through the whole story (`pending`, `ready`, `failed`): nothing of it is written before the person applies it. */
@Serializable
data class Revision(
    val id: String,
    val request: String,
    val status: String,
    @SerialName("error_code") val errorCode: String? = null,
    val summary: String = "",
    /** How much of the story the agent has read. */
    val done: Int = 0,
    val total: Int = 0,
    val changes: List<RevisionChange> = emptyList(),
)

@Serializable
data class Notebook(
    val story: Story,
    val entries: List<Entry> = emptyList(),
    val scenes: List<Scene> = emptyList(),
    val sheets: List<Sheet> = emptyList(),
    /** Names of the scenes that no sheet holds, for each kind. */
    @SerialName("names_left") val namesLeft: Map<String, List<String>> = emptyMap(),
    val proposals: List<Proposal> = emptyList(),
    val turns: List<Turn> = emptyList(),
    val ideas: List<Idea> = emptyList(),
    /** Null in a copy kept from an older version. */
    val progress: Progress? = null,
    val revision: Revision? = null,
)

/** What a write answers: the change to undo, and the row or story it made. */
@Serializable
data class Done(
    @SerialName("change_group") val changeGroup: String? = null,
    val id: String? = null,
    @SerialName("story_id") val storyId: String? = null,
    /** Changes of a revision left alone, because what they change was edited since. */
    val skipped: Int = 0,
)
