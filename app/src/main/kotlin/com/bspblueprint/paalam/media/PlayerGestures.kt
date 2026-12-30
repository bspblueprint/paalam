package com.bspblueprint.paalam.media

import android.app.Activity
import android.content.res.Resources
import android.media.AudioManager
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.bspblueprint.paalam.core.SkipCount
import com.bspblueprint.paalam.core.TapZone
import com.bspblueprint.paalam.core.draggedLevel
import com.bspblueprint.paalam.core.tapZone
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Touch on the video itself. Buttons on top of it get their touches first.
 * A tap on the left or right skips, a tap in the middle shows or hides the controls,
 * and a swipe up or down sets the brightness (left half) or the volume (right half).
 */
internal class PlayerGestures(
    private val activity: Activity,
    private val skip: (forward: Boolean) -> Unit,
    private val toggleControls: () -> Unit,
    /** How much of the bottom the controls take now: a near miss there must not skip. */
    private val controlsHeight: () -> Int,
    private val say: (words: String, side: TapZone) -> Unit,
) : View.OnTouchListener {
    private enum class Doing { WAITING, VOLUME, BRIGHTNESS, NOTHING }

    private val audio = activity.getSystemService(AudioManager::class.java)
    private val slop = ViewConfiguration.get(activity).scaledTouchSlop
    private val skips = SkipCount()
    private var doing = Doing.NOTHING
    private var downX = 0f
    private var downY = 0f
    private var fromY = 0f
    private var from = 0f

    override fun onTouch(v: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                doing = Doing.WAITING
                downX = event.x
                downY = event.y
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> doing = Doing.NOTHING
            MotionEvent.ACTION_MOVE -> {
                if (doing == Doing.WAITING && hypot(event.x - downX, event.y - downY) > slop) start(v, event)
                if (doing == Doing.VOLUME) volume(draggedLevel(from, fromY - event.y, v.height))
                if (doing == Doing.BRIGHTNESS) brightness(draggedLevel(from, fromY - event.y, v.height))
            }
            MotionEvent.ACTION_UP -> {
                if (doing == Doing.WAITING && event.eventTime - event.downTime < ViewConfiguration.getLongPressTimeout()) tap(v, event)
                doing = Doing.NOTHING
            }
        }
        return true
    }

    private fun start(v: View, event: MotionEvent) {
        // Swipes from the very top or bottom belong to Android: notifications and home.
        val edge = 48 * activity.resources.displayMetrics.density
        val upright = abs(event.y - downY) > abs(event.x - downX)
        if (!upright || downY < edge || downY > v.height - edge) {
            doing = Doing.NOTHING
            return
        }
        fromY = event.y
        if (downX < v.width / 2f) {
            doing = Doing.BRIGHTNESS
            from = sqrt(brightnessNow())
        } else {
            doing = Doing.VOLUME
            from = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        }
    }

    private fun tap(v: View, event: MotionEvent) {
        var zone = tapZone(event.x, v.width)
        if (event.y > v.height - controlsHeight()) zone = TapZone.MIDDLE
        if (zone == TapZone.MIDDLE) {
            skips.clear()
            toggleControls()
            return
        }
        val forward = zone == TapZone.FORWARD
        skip(forward)
        val seconds = skips.tap(zone, event.eventTime)
        say((if (forward) "+" else "−") + "$seconds s", zone)
    }

    private fun volume(level: Float) {
        val top = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val step = (level * top).roundToInt()
        // Refused while "Do not disturb" holds the volume.
        runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0) }
        val now = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        say("Volume ${now * 100 / top}%", TapZone.MIDDLE)
    }

    /** The brightness of this screen only, from 0 to 1. The phone's own setting is left alone. */
    private fun brightnessNow(): Float {
        val own = activity.window.attributes.screenBrightness
        if (own >= 0) return own
        val set = Settings.System.getInt(activity.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        // Some phones count the setting past 255.
        val system = Resources.getSystem()
        val id = system.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
        val top = if (id != 0) system.getInteger(id) else 255
        return (set.toFloat() / top.coerceAtLeast(1)).coerceIn(0f, 1f)
    }

    private fun brightness(level: Float) {
        // Squared, because the eye notices small changes far more in the dark.
        activity.window.attributes = activity.window.attributes.apply { screenBrightness = (level * level).coerceIn(0.01f, 1f) }
        say("Brightness ${(level * 100).roundToInt()}%", TapZone.MIDDLE)
    }
}
