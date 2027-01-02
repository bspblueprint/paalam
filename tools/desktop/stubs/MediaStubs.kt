// Stand-ins for the player and the video converter, which need libraries that only the real build has.
@file:Suppress("UNUSED_PARAMETER")

package com.bspblueprint.paalam.media

import com.bspblueprint.paalam.AppModel
import com.bspblueprint.paalam.ui.JobState
import com.bspblueprint.paalam.ui.ShrinkAsk

class PlayerActivity : android.app.Activity()

class Shrinker(model: AppModel) {
    val ask: ShrinkAsk? = null
    val job: JobState? = null
    fun propose(files: List<java.io.File>) {}
    fun dismiss() {}
    fun choose(level: Int) {}
    fun start() {}
    fun stop() {}
}
