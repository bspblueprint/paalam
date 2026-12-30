package com.bspblueprint.paalam.core

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** One folder the person chose to show on the TV. */
data class Shared(val title: String, val folder: File)

data class MediaNode(
    val id: String,
    val parentId: String,
    val title: String,
    val file: File?,
    val isFolder: Boolean,
)

/**
 * What the TV can see: only the chosen folders, and only videos and music (photos when asked).
 * The TV asks for things by number, never by path, so it can't reach anything that wasn't listed to it.
 */
class MediaLibrary(private val shares: List<Shared>, private val includePhotos: Boolean = false) {
    private val idByPath = ConcurrentHashMap<String, String>()
    private val nodes = ConcurrentHashMap<String, MediaNode>()
    private val next = AtomicInteger(1)

    private val root = MediaNode("0", "-1", "root", null, true)

    fun node(id: String): MediaNode? {
        if (id == "0") return root
        return nodes[id]?.takeIf { it.file?.exists() == true }
    }

    fun children(id: String): List<MediaNode> {
        if (id == "0") {
            return shares.filter { it.folder.isDirectory }.map { register(it.folder, "0", it.title) }
        }
        val parent = node(id)?.takeIf { it.isFolder } ?: return emptyList()
        val files = parent.file?.listFiles() ?: return emptyList()
        return files
            .filter { !it.name.startsWith(".") && inside(it) && (if (it.isDirectory) holdsMedia(it, 0) else wanted(it)) }
            .sortedWith(compareBy<File> { !it.isDirectory }.then { a, b -> naturalCompare(a.name, b.name) })
            .map { register(it, id, it.name) }
    }

    /** A subtitle file with the same name as a video, if there is one. */
    fun subtitleFor(node: MediaNode): MediaNode? {
        val f = node.file ?: return null
        if (kindOf(f.name) != Kind.VIDEO) return null
        val sub = File(f.parentFile, f.nameWithoutExtension + ".srt")
        return if (sub.isFile && inside(sub)) register(sub, node.parentId, sub.name) else null
    }

    private fun wanted(f: File): Boolean = when (kindOf(f.name)) {
        Kind.VIDEO, Kind.AUDIO -> true
        Kind.IMAGE -> includePhotos
        else -> false
    }

    private fun holdsMedia(dir: File, depth: Int): Boolean {
        if (depth > 6) return true
        val files = dir.listFiles() ?: return false
        return files.any { !it.name.startsWith(".") && it.isFile && wanted(it) } ||
            files.any { !it.name.startsWith(".") && it.isDirectory && inside(it) && holdsMedia(it, depth + 1) }
    }

    /** A link that leads out of the shared folders is not followed. */
    private fun inside(f: File): Boolean {
        val real = f.canonicalPath
        return shares.any { real == it.folder.canonicalPath || real.startsWith(it.folder.canonicalPath + File.separator) }
    }

    private fun register(f: File, parent: String, title: String): MediaNode {
        val id = idByPath.getOrPut(f.absolutePath) { next.getAndIncrement().toString() }
        return nodes.getOrPut(id) { MediaNode(id, parent, title, f, f.isDirectory) }
    }
}
