package com.example.hermes.tdah.offline

import com.example.hermes.tdah.data.Item
import java.io.File

/**
 * The snapshots as two small JSON files in the app's private folder, so they survive a restart. Blocking I/O: call
 * it off the main thread. Each write goes to a temporary file first, so a cut write never leaves half a file.
 */
class SnapshotStore(private val dir: File) {
    private val nowFile = File(dir, "tdah_now.json")
    private val overviewFile = File(dir, "tdah_overview.json")

    fun now(): Snapshot<NowData>? = Snapshot.decodeNow(read(nowFile))
    fun overview(): Snapshot<List<Item>>? = Snapshot.decodeOverview(read(overviewFile))
    fun saveNow(snapshot: Snapshot<NowData>) = write(nowFile, Snapshot.encodeNow(snapshot))
    fun saveOverview(snapshot: Snapshot<List<Item>>) = write(overviewFile, Snapshot.encodeOverview(snapshot))

    /** Another relay or account: what was kept belongs to the old one. */
    fun clear() {
        nowFile.delete()
        overviewFile.delete()
    }

    private fun read(file: File): String? = runCatching { file.takeIf { it.exists() }?.readText() }.getOrNull()

    @Synchronized
    private fun write(file: File, text: String) {
        dir.mkdirs()
        val tmp = File(dir, "${file.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
