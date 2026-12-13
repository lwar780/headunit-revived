package com.andrerinas.openheadunit.dashcam

import android.content.Context
import java.io.File

/**
 * Ring and event folders on disk. Every keep/delete decision comes from [DashcamPolicy], so this
 * class only moves bytes around. Ring segments are cheap to lose; saved events are copied out of
 * the ring so they survive its rotation.
 */
class DashcamStorage(context: Context) {
    private val root = File(context.filesDir, "dashcam")
    private val ringDir = File(root, "ring")
    private val eventsDir = File(root, "events")

    fun prepare() {
        ringDir.mkdirs()
        eventsDir.mkdirs()
    }

    /** A fresh segment file for the next recording chunk. */
    fun nextSegmentFile(nowMs: Long): File {
        ringDir.mkdirs()
        return File(ringDir, "seg_$nowMs.mp4")
    }

    fun ringClips(): List<StoredClip> = clipsIn(ringDir)

    /** Copies the newest ring segments into a new event folder; the ring keeps recording. */
    fun saveEvent(nowMs: Long, preSeconds: Int): File {
        eventsDir.mkdirs()
        val eventId = "event_$nowMs"
        val target = File(eventsDir, eventId).also { it.mkdirs() }
        val needed = DashcamPolicy.segmentsForWindow(preSeconds)
        val recent = ringClips().sortedBy { it.completedAtMs }.takeLast(needed)
        if (recent.isEmpty()) {
            target.deleteRecursively()
            return target
        }
        recent.forEachIndexed { index, clip ->
            runCatching {
                File(clip.path).copyTo(File(target, "%03d.mp4".format(index)), overwrite = true)
            }
        }
        File(target, MANIFEST).writeText("capturedAtMs=$nowMs\nsegments=${recent.size}\n")
        return target
    }

    /** Keeps the ring to its window and its byte budget. */
    fun pruneRing(windowSeconds: Int) {
        val clips = ringClips().sortedBy { it.completedAtMs }
        val excess = clips.size - DashcamPolicy.segmentsForWindow(windowSeconds)
        if (excess > 0) clips.take(excess).forEach { File(it.path).delete() }
        DashcamPolicy.overBudget(ringClips(), DashcamPolicy.RING_MAX_BYTES).forEach { File(it).delete() }
    }

    /** Copies one finished segment into an event folder (post-roll after a trigger). */
    fun copyInto(dir: File, clip: File) {
        runCatching {
            val index = (dir.listFiles()?.count { it.extension == "mp4" } ?: 0) + 1
            clip.copyTo(File(dir, "%03d.mp4".format(index)), overwrite = true)
        }
    }

    /** Keeps saved events under their own budget, oldest folder first. */
    fun pruneEvents() {
        val files = clipsRecursiveIn(eventsDir)
        val doomed = DashcamPolicy.overBudget(files, DashcamPolicy.EVENTS_MAX_BYTES)
        doomed.forEach { File(it).delete() }
        eventsDir.listFiles()?.filter { dir ->
            dir.isDirectory && dir.listFiles().isNullOrEmpty()
        }?.forEach { it.deleteRecursively() }
    }

    private fun clipsRecursiveIn(dir: File): List<StoredClip> =
        dir.walkTopDown().filter { it.isFile && it.extension == "mp4" }.map {
            StoredClip(it.absolutePath, it.length(), it.lastModified())
        }.toList()

    private fun clipsIn(dir: File): List<StoredClip> =
        dir.listFiles()?.filter { it.isFile && it.extension == "mp4" }?.map {
            StoredClip(it.absolutePath, it.length(), it.lastModified())
        }.orEmpty()

    companion object {
        private const val MANIFEST = "manifest.txt"
    }
}
