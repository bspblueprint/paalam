package com.bspblueprint.paalam.media

import android.content.Context
import android.content.Intent

/** Opens the built-in video player. */
object Player {
    const val PATHS = "paths"
    const val INDEX = "index"

    /** [videos] is the list on screen. Only the part around [start] is passed on, so a huge folder still opens. */
    fun open(context: Context, videos: List<String>, start: String): Boolean {
        val list = videos.ifEmpty { listOf(start) }
        val at = list.indexOf(start).coerceAtLeast(0)
        val from = (at - 100).coerceAtLeast(0)
        val part = list.subList(from, (at + 100).coerceAtMost(list.size))
        val intent = Intent(context, PlayerActivity::class.java)
            .putStringArrayListExtra(PATHS, ArrayList(part))
            .putExtra(INDEX, at - from)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
