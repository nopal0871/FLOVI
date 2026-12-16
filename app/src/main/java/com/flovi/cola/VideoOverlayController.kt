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
import android.widget.FrameLayout
import android.widget.VideoView

/**
 * Overlay video mengambang tanpa chrome (tanpa header, tombol, atau watermark).
 *
 * Edit Mode:
 * - Geser video untuk memindahkan.
 * - Tarik pegangan di sudut kanan bawah untuk mengubah ukuran
 *   (rasio video selalu dipertahankan).
 *
 * Pass-through Mode:
 * - Overlay tidak menerima sentuhan; aplikasi di belakangnya bisa dipakai.
 * - Pegangan sudut disembunyikan.
 *
 * Ukuran juga bisa diatur dari aplikasi lewat [setWidthDp].
 */
class VideoOverlayController(private val context: Context) {

    companion object {
        const val MIN_WIDTH_DP = 80
        private const val DEFAULT_WIDTH_DP = 220
        private const val HANDLE_SIZE_DP = 28
    }

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var container: FrameLayout? = null
    private var videoView: VideoView? = null
    private var handle: View? = null
    private var params: WindowManager.LayoutParams? = null

    // Rasio lebar / tinggi video.
    private var aspect = 16f / 9f
    private var passThrough = false

    /** Dipanggil dengan lebar overlay (dp) setiap kali ukuran berubah. */
    var onSizeChanged: ((Int) -> Unit)? = null

    private var touchStartX = 0f
    private var touchStartY = 0f
    private var initialX = 0
    private var initialY = 0
    private var initialWidth = 0

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun pxToDp(px: Int): Int =
        (px / context.resources.displayMetrics.density).toInt()

    private val maxWidthPx: Int
        get() = context.resources.displayMetrics.widthPixels

    fun isShowing(): Boolean = container != null

    fun isPassThrough(): Boolean = passThrough

    fun maxWidthDp(): Int = pxToDp(maxWidthPx)

    fun currentWidthDp(): Int =
        params?.let { pxToDp(it.width) } ?: DEFAULT_WIDTH_DP

    fun show(uri: Uri) {
        if (container != null) hide()

        aspect = readAspect(uri)
        passThrough = false

        val widthPx = dp(DEFAULT_WIDTH_DP).coerceIn(dp(MIN_WIDTH_DP), maxWidthPx)

        val root = FrameLayout(context)

        val player = VideoView(context).apply {
            setVideoURI(uri)

            setOnPreparedListener { mediaPlayer: MediaPlayer ->
                mediaPlayer.setVolume(0f, 0f)
                mediaPlayer.isLooping = true
                start()
            }

            setOnErrorListener { _, _, _ -> true }
        }

        root.addView(
            player,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )

        val resizeHandle = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(150, 255, 255, 255))
                setStroke(dp(2), Color.argb(200, 0, 0, 0))
            }
        }

        root.addView(
            resizeHandle,
            FrameLayout.LayoutParams(
                dp(HANDLE_SIZE_DP),
                dp(HANDLE_SIZE_DP),
                Gravity.BOTTOM or Gravity.END
            )
        )

        // Geser untuk memindahkan (Edit Mode).
        root.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    initialX = params?.x ?: 0
                    initialY = params?.y ?: 0
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val current = params ?: return@setOnTouchListener false
                    current.x = initialX + (event.rawX - touchStartX).toInt()
                    current.y = initialY + (event.rawY - touchStartY).toInt()
                    updateLayoutSafely()
                    true
                }

                else -> false
            }
        }

        // Tarik sudut untuk mengubah ukuran, rasio video dipertahankan.
        resizeHandle.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    initialWidth = params?.width ?: widthPx
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchStartX
                    val dy = event.rawY - touchStartY
                    val delta = (dx + dy * aspect) / 2f
                    applyWidth(initialWidth + delta.toInt())
                    true
                }

                else -> false
            }
        }

        val windowParams = WindowManager.LayoutParams(
            widthPx,
            (widthPx / aspect).toInt(),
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
            handle = resizeHandle
            params = windowParams
            onSizeChanged?.invoke(pxToDp(widthPx))
        } catch (error: Exception) {
            player.stopPlayback()
            throw error
        }
    }

    /** Mengatur lebar overlay dari aplikasi; tinggi mengikuti rasio video. */
    fun setWidthDp(widthDp: Int) {
        applyWidth(dp(widthDp))
    }

    /** true = Pass-through (tidak menerima sentuhan), false = Edit Mode. */
    fun setPassThrough(enabled: Boolean) {
        val current = params ?: return
        passThrough = enabled

        current.flags = if (enabled) {
            current.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            current.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }

        handle?.visibility = if (enabled) View.GONE else View.VISIBLE
        updateLayoutSafely()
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
        handle = null
        params = null
        passThrough = false
    }

    private fun applyWidth(requestedPx: Int) {
        val current = params ?: return
        val widthPx = requestedPx.coerceIn(dp(MIN_WIDTH_DP), maxWidthPx)

        current.width = widthPx
        current.height = (widthPx / aspect).toInt()
        updateLayoutSafely()
        onSizeChanged?.invoke(pxToDp(widthPx))
    }

    private fun updateLayoutSafely() {
        val root = container ?: return
        val current = params ?: return

        try {
            windowManager.updateViewLayout(root, current)
        } catch (_: Exception) {
        }
    }

    /** Rasio lebar/tinggi video, memperhitungkan rotasi. Bawaan 16:9. */
    private fun readAspect(uri: Uri): Float {
        val fallback = 16f / 9f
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

            if (w <= 0 || h <= 0) fallback else w.toFloat() / h.toFloat()
        } catch (_: Exception) {
            fallback
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }
}
