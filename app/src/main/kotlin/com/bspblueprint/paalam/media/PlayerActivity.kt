package com.bspblueprint.paalam.media

import android.app.Activity
import android.app.AlertDialog
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player as Media3Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.bspblueprint.paalam.Phone
import com.bspblueprint.paalam.core.TapZone
import java.io.File

/**
 * Plays videos from the phone: play and pause, 10 seconds back and forward, next and previous, speed, and subtitles
 * from an .srt file with the same name. The screen turns to suit the shape of the video. Touch on the picture skips
 * and sets volume and brightness, as [PlayerGestures] describes.
 */
class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var title: TextView
    private lateinit var said: TextView
    private val unsay = Runnable { said.visibility = View.GONE }
    private var paths: List<String> = emptyList()
    private var index = 0
    private var position = 0L
    private var resume = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        paths = intent.getStringArrayListExtra(Player.PATHS).orEmpty()
        if (paths.isEmpty()) {
            finish()
            return
        }
        index = (savedInstanceState?.getInt(Player.INDEX) ?: intent.getIntExtra(Player.INDEX, 0)).coerceIn(paths.indices)
        position = savedInstanceState?.getLong(POSITION) ?: 0

        view = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            setShowSubtitleButton(true)
            controllerShowTimeoutMs = 3000
            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visible -> title.visibility = visible })
        }
        title = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setShadowLayer(8f, 0f, 0f, Color.BLACK)
            maxLines = 2
            val pad = (16 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad * 2, pad, pad)
        }
        said = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            val pad = (12 * resources.displayMetrics.density).toInt()
            setPadding(pad * 2, pad, pad * 2, pad)
            background = GradientDrawable().apply {
                setColor(0xB0000000.toInt())
                cornerRadius = pad * 2f
            }
            visibility = View.GONE
        }
        view.setOnTouchListener(
            PlayerGestures(
                this,
                skip = { forward -> player?.let { if (forward) it.seekForward() else it.seekBack() } },
                toggleControls = { if (view.isControllerFullyVisible) view.hideController() else view.showController() },
                controlsHeight = { if (view.isControllerFullyVisible) (112 * resources.displayMetrics.density).toInt() else 0 },
                say = ::say,
            ),
        )
        setContentView(FrameLayout(this).apply {
            addView(view)
            addView(title, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))
            addView(said, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        })
        hideBars()
    }

    /** A short note about what a touch just did, on the side it was made. */
    private fun say(words: String, side: TapZone) {
        said.text = words
        val along = when (side) {
            TapZone.BACK -> Gravity.START
            TapZone.MIDDLE -> Gravity.CENTER_HORIZONTAL
            TapZone.FORWARD -> Gravity.END
        }
        said.layoutParams = (said.layoutParams as FrameLayout.LayoutParams).apply {
            // In the middle it sits higher, clear of the play button.
            gravity = along or if (side == TapZone.MIDDLE) Gravity.TOP else Gravity.CENTER_VERTICAL
            val space = (32 * resources.displayMetrics.density).toInt()
            setMargins(space, space * 3, space, 0)
        }
        said.visibility = View.VISIBLE
        said.removeCallbacks(unsay)
        said.postDelayed(unsay, 900)
    }

    override fun onStart() {
        super.onStart()
        if (player != null || paths.isEmpty()) return
        val exo = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build()
        exo.addListener(listener)
        player = exo
        view.player = exo
        exo.setMediaItems(paths.map { item(File(it)) }, index, position)
        exo.playWhenReady = resume
        exo.prepare()
        showTitle()
    }

    private fun item(file: File): MediaItem {
        val subtitle = File(file.parentFile, file.nameWithoutExtension + ".srt")
        val builder = MediaItem.Builder().setUri(Uri.fromFile(file))
        if (subtitle.isFile) {
            builder.setSubtitleConfigurations(
                listOf(MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subtitle)).setMimeType(MimeTypes.APPLICATION_SUBRIP).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()),
            )
        }
        return builder.build()
    }

    private val listener = object : Media3Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = showTitle()

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width == 0 || videoSize.height == 0) return
            requestedOrientation = if (videoSize.width * videoSize.pixelWidthHeightRatio > videoSize.height) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
        }

        override fun onPlayerError(error: PlaybackException) = cannotPlay()
    }

    private fun showTitle() {
        val at = player?.currentMediaItemIndex ?: return
        title.text = paths.getOrNull(at)?.let { File(it).name }.orEmpty()
    }

    private fun cannotPlay() {
        if (isFinishing) return
        val file = File(paths[player?.currentMediaItemIndex ?: index])
        AlertDialog.Builder(this)
            .setTitle("Can't play this video")
            .setMessage("${file.name} is damaged, or in a format this phone can't read.")
            .setPositiveButton("Open with another app") { _, _ ->
                Phone.open(this, file)
                finish()
            }
            .setNegativeButton("Close") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    private fun hideBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    private fun remember() {
        val exo = player ?: return
        index = exo.currentMediaItemIndex
        position = exo.currentPosition
        resume = exo.playWhenReady
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        remember()
        outState.putInt(Player.INDEX, index)
        outState.putLong(POSITION, position)
    }

    /** Stops the sound when another app comes to the front, and gives the video chip back. */
    override fun onStop() {
        remember()
        view.player = null
        player?.release()
        player = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onStop()
    }

    private companion object {
        const val POSITION = "position"
    }
}
