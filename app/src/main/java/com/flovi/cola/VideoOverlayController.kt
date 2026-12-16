package com.flovi.cola

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.VideoView

class VideoOverlayController(private val context: Context) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var container: LinearLayout? = null
    private var videoView: VideoView? = null
    private var params: WindowManager.LayoutParams? = null

    private var startX = 0f
    private var startY = 0f
    private var initialX = 0
    private var initialY = 0

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    fun isShowing(): Boolean = container != null

    /**
     * Tinggi area video agar sesuai rasio asli video untuk lebar tertentu,
     * sehingga VideoView mengisi penuh lebar jendela tanpa strip kosong.
     * Jika metadata tidak terbaca, dipakai tinggi bawaan 160dp.
     */
    private fun videoHeightFor(uri: Uri, widthPx: Int): Int {
        val fallback = dp(160)
        val retriever = MediaMetadataRetriever()

        return try {
            retriever.setDataSource(context, uri)

            var w = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
            )?.toIntOrNull() ?: return fallback
            var h = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
            )?.toIntOrNull() ?: return fallback
            val rotation = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
            )?.toIntOrNull() ?: 0

            if (rotation == 90 || rotation == 270) {
                val t = w
                w = h
                h = t
            }

            if (w <= 0 || h <= 0) return fallback

            val height = (widthPx.toLong() * h / w).toInt()
            height.coerceIn(dp(80), dp(420))
        } catch (_: Exception) {
            fallback
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    fun show(uri: Uri) {
        if (container != null) hide()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.rgb(28, 28, 28))
                cornerRadius = dp(14).toFloat()
            }
            clipToOutline = true
            elevation = dp(12).toFloat()
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(6), 0)
            setBackgroundColor(Color.rgb(38, 38, 38))
        }

        val title = TextView(context).apply {
            text = "FLOVI VIDEO"
            textSize = 12f
            setTextColor(Color.WHITE)
            setPadding(0, 0, dp(6), 0)
        }

        val pauseButton = Button(context).apply {
            text = "Pause"
            isAllCaps = false
            textSize = 11f
            setOnClickListener {
                val player = videoView ?: return@setOnClickListener
                if (player.isPlaying) {
                    player.pause()
                    text = "Play"
                } else {
                    player.start()
                    text = "Pause"
                }
            }
        }

        val closeButton = Button(context).apply {
            text = "×"
            isAllCaps = false
            textSize = 18f
            setOnClickListener { hide() }
        }

        header.addView(
            title,
            LinearLayout.LayoutParams(0, dp(44), 1f)
        )
        header.addView(pauseButton)
        header.addView(closeButton)

        val player = VideoView(context).apply {
            setVideoURI(uri)

            setOnPreparedListener { mediaPlayer: MediaPlayer ->
                mediaPlayer.setVolume(0f, 0f)
                mediaPlayer.isLooping = true
                start()
            }

            setOnErrorListener { _, _, _ ->
                title.text = "VIDEO PLAYBACK ERROR"
                true
            }
        }

        root.addView(header)
        root.addView(
            player,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                videoHeightFor(uri, dp(280))
            )
        )

        header.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX
                    startY = event.rawY
                    initialX = params?.x ?: 0
                    initialY = params?.y ?: 0
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val currentParams = params ?: return@setOnTouchListener false
                    currentParams.x =
                        initialX + (event.rawX - startX).toInt()
                    currentParams.y =
                        initialY + (event.rawY - startY).toInt()

                    try {
                        windowManager.updateViewLayout(root, currentParams)
                    } catch (_: Exception) {
                    }
                    true
                }

                else -> false
            }
        }

        val windowParams = WindowManager.LayoutParams(
            dp(280),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(24)
            y = dp(180)
        }

        try {
            windowManager.addView(root, windowParams)
            container = root
            videoView = player
            params = windowParams
        } catch (error: Exception) {
            player.stopPlayback()
            throw error
        }
    }

    fun hide() {
        val root = container ?: return

        try {
            videoView?.stopPlayback()
            windowManager.removeView(root)
        } catch (_: Exception) {
        }

        container = null
        videoView = null
        params = null
    }
}
