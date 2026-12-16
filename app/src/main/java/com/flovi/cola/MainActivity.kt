package com.flovi.cola

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.net.Uri
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Toast
import android.widget.TextView
import android.widget.VideoView

class MainActivity : Activity() {

    private lateinit var reportView: TextView
    private var windowManager: WindowManager? = null
    private var overlayView: TextView? = null
    private var overlayParams: WindowManager.LayoutParams? = null
    private var alphaOverlayView: GLSurfaceView? = null
    private var passThrough = false

    private lateinit var videoStatusView: TextView
    private lateinit var previewVideoView: VideoView
    private lateinit var videoOverlayController: VideoOverlayController
    private var selectedVideoUri: Uri? = null
    private lateinit var videoHistory: VideoHistory
    private lateinit var historyContainer: LinearLayout
    private lateinit var characterStore: CharacterStore
    private lateinit var characterContainer: LinearLayout
    private lateinit var processStatusView: TextView
    private var selectedFps = 30
    private var processing = false

    companion object {
        private const val REQUEST_VIDEO = 4101
        private const val RESIZE_HINT =
            "Ubah ukuran: tarik sudut kanan bawah video (Edit Mode) " +
                "atau pakai slider di bawah."
    }

    private var startX = 0f
    private var startY = 0f
    private var initialX = 0
    private var initialY = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        videoOverlayController = VideoOverlayController(this)
        videoHistory = VideoHistory(this)
        characterStore = CharacterStore(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            setBackgroundColor(Color.rgb(247, 247, 247))
        }

        val title = TextView(this).apply {
            text = "FLOVI"
            textSize = 25f
            setTextColor(Color.rgb(25, 25, 25))
            setTypeface(null, Typeface.BOLD)
        }

        val subtitle = TextView(this).apply {
            text = "Internal device capability tester · v0.1.0"
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(0, 6, 0, 16)
        }

        reportView = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(35, 35, 35))
            setPadding(12, 12, 12, 12)
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = 16f
            }
        }

        root.addView(title)
        root.addView(subtitle)

        videoStatusView = TextView(this).apply {
            text = "No video selected."
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(0, 4, 0, 8)
        }

        previewVideoView = VideoView(this).apply {
            visibility = View.GONE
        }

        root.addView(videoStatusView)
        root.addView(
            previewVideoView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(180)
            )
        )

        addButton(root, "Import video") { importVideo() }

        historyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(historyContainer)

        addButton(root, "Pause / resume preview") { togglePreviewPlayback() }
        addButton(root, "Show floating video") { showFloatingVideo() }
        addButton(root, "Hide floating video") {
            videoOverlayController.hide()
            videoStatusView.text = "Floating video hidden."
        }
        addButton(root, "Floating video: Edit Mode (geser & tarik sudut)") {
            if (!videoOverlayController.isShowing()) {
                videoStatusView.text = "Show floating video first."
            } else {
                videoOverlayController.setPassThrough(false)
                videoStatusView.text = "Floating video: Edit Mode."
                showResizeHint()
            }
        }
        addButton(root, "Floating video: Pass-through Mode") {
            if (!videoOverlayController.isShowing()) {
                videoStatusView.text = "Show floating video first."
            } else {
                videoOverlayController.setPassThrough(true)
                videoStatusView.text = "Floating video: Pass-through Mode."
            }
        }

        val resizeHint = TextView(this).apply {
            text = RESIZE_HINT
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(0, 8, 0, 0)
        }
        root.addView(resizeHint)

        val sizeLabel = TextView(this).apply {
            text = "Floating video size"
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(0, 4, 0, 0)
        }
        root.addView(sizeLabel)

        val minWidthDp = VideoOverlayController.MIN_WIDTH_DP
        val maxWidthDp = videoOverlayController.maxWidthDp()

        val sizeSeekBar = SeekBar(this).apply {
            max = (maxWidthDp - minWidthDp).coerceAtLeast(1)
            progress = 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean
                ) {
                    if (fromUser) {
                        videoOverlayController.setWidthDp(minWidthDp + progress)
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        root.addView(sizeSeekBar)

        // Sinkronkan slider saat ukuran diubah dengan menarik sudut overlay.
        videoOverlayController.onSizeChanged = { widthDp ->
            sizeSeekBar.progress =
                (widthDp - minWidthDp).coerceIn(0, sizeSeekBar.max)
            sizeLabel.text = "Floating video size: ${widthDp}dp"
        }

        // Penghapusan latar real-time (uji transparansi).
        val keyStatus = TextView(this).apply {
            text = "Background removal: Off"
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(0, 12, 0, 0)
        }
        root.addView(keyStatus)

        addButton(root, "Key: Off") {
            videoOverlayController.setKeyMode(KeyMode.OFF)
            keyStatus.text = "Background removal: Off"
        }
        addButton(root, "Key: Green screen") {
            videoOverlayController.setKeyMode(KeyMode.GREEN)
            keyStatus.text = "Background removal: Green screen"
        }
        addButton(root, "Key: Black screen") {
            videoOverlayController.setKeyMode(KeyMode.BLACK)
            keyStatus.text = "Background removal: Black screen"
        }

        val similarityLabel = TextView(this).apply {
            text = "Similarity (ambang warna latar): 15%"
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(0, 8, 0, 0)
        }
        root.addView(similarityLabel)
        root.addView(
            keySeekBar(15) { percent ->
                similarityLabel.text =
                    "Similarity (ambang warna latar): $percent%"
                videoOverlayController.setKeySimilarity(percent / 100f)
            }
        )

        val smoothnessLabel = TextView(this).apply {
            text = "Smoothness (kehalusan tepi): 10%"
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(0, 8, 0, 0)
        }
        root.addView(smoothnessLabel)
        root.addView(
            keySeekBar(10) { percent ->
                smoothnessLabel.text =
                    "Smoothness (kehalusan tepi): $percent%"
                videoOverlayController.setKeySmoothness(percent / 100f)
            }
        )

        // Proses key SATU KALI menjadi karakter (packed alpha).
        val processLabel = TextView(this).apply {
            text = "Buat karakter: key diproses 1x lalu disimpan; " +
                "saat tampil tidak diproses ulang (maks 5 detik)."
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(0, 16, 0, 0)
        }
        root.addView(processLabel)

        val fpsButtonRef = arrayOfNulls<Button>(1)
        addButton(root, "FPS keluaran: 30 (tap untuk ganti 24/30)") {
            selectedFps = if (selectedFps == 30) 24 else 30
            fpsButtonRef[0]?.text =
                "FPS keluaran: $selectedFps (tap untuk ganti 24/30)"
        }
        fpsButtonRef[0] = root.getChildAt(root.childCount - 1) as Button

        addButton(root, "Buat karakter dari video terpilih") {
            startProcessing()
        }

        processStatusView = TextView(this).apply {
            text = "Belum ada proses."
            textSize = 12f
            setTextColor(Color.DKGRAY)
            setPadding(0, 4, 0, 4)
        }
        root.addView(processStatusView)

        characterContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(characterContainer)

        addButton(root, "Refresh device & codec report") {
            refreshReport()
        }

        addButton(root, "Request overlay permission") {
            requestOverlayPermission()
        }

        addButton(root, "Show test overlay") {
            showOverlay()
        }

        addButton(root, "Edit Mode") {
            setOverlayMode(false)
        }

        addButton(root, "Pass-through Mode") {
            setOverlayMode(true)
        }

        addButton(root, "Hide test overlay") {
            hideOverlay()
        }

        addButton(root, "Show GL alpha test overlay") {
            showAlphaOverlay()
        }

        addButton(root, "Hide GL alpha test overlay") {
            hideAlphaOverlay()
        }

        // Seluruh halaman bisa di-scroll agar daftar riwayat tidak
        // mendorong laporan keluar layar.
        root.addView(
            reportView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val pageScroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.rgb(247, 247, 247))
            addView(root)
        }

        setContentView(pageScroll)
        refreshReport()
        restoreLastVideo()
        refreshHistoryUi()
        refreshCharacterUi()
    }

    private fun startProcessing() {
        if (processing) {
            processStatusView.text = "Proses sedang berjalan."
            return
        }

        val uri = selectedVideoUri
        if (uri == null) {
            processStatusView.text = "Pilih atau impor video dulu."
            return
        }

        val mode = videoOverlayController.currentKeyMode()
        if (mode == KeyMode.OFF) {
            processStatusView.text =
                "Pilih Key: Green screen atau Black screen dulu."
            return
        }

        val sourceName = displayNameOf(uri).substringBeforeLast('.')
        val modeName = if (mode == KeyMode.GREEN) "green" else "black"
        val aspect = videoOverlayController.readAspect(uri)
        val id = characterStore.newId()

        val params = KeyedTranscoder.Params(
            source = uri,
            outputFile = characterStore.fileFor(id),
            keyMode = mode,
            similarity = videoOverlayController.currentKeySimilarity(),
            smoothness = videoOverlayController.currentKeySmoothness(),
            fps = selectedFps,
            aspect = aspect
        )

        processing = true
        processStatusView.text = "Memproses… 0%"

        Thread {
            try {
                val result = KeyedTranscoder(applicationContext).process(params) {
                    percent ->
                    runOnUiThread {
                        processStatusView.text = "Memproses… $percent%"
                    }
                }

                characterStore.add(
                    FloviCharacter(
                        id = id,
                        name = "$sourceName ($modeName)",
                        aspect = aspect,
                        fps = selectedFps,
                        createdAt = System.currentTimeMillis()
                    )
                )

                runOnUiThread {
                    processing = false
                    processStatusView.text =
                        "Selesai: ${result.frames} frame, " +
                            "${result.width}x${result.height}. " +
                            "Tap karakter di bawah untuk menampilkan."
                    refreshCharacterUi()
                }
            } catch (error: Throwable) {
                try {
                    characterStore.fileFor(id).delete()
                } catch (_: Exception) {
                }

                runOnUiThread {
                    processing = false
                    processStatusView.text =
                        "Proses gagal: ${error.message ?: error.javaClass.simpleName}"
                }
            }
        }.start()
    }

    private fun showCharacter(character: FloviCharacter) {
        if (!Settings.canDrawOverlays(this)) {
            requestOverlayPermission()
            return
        }

        try {
            videoOverlayController.show(
                characterStore.uriFor(character),
                packedAlpha = true,
                aspectOverride = character.aspect
            )
            videoStatusView.text = "Karakter tampil: ${character.name}"
            showResizeHint()
        } catch (error: Exception) {
            videoStatusView.text =
                "Karakter gagal tampil: ${error.message}"
        }
    }

    private fun refreshCharacterUi() {
        characterContainer.removeAllViews()

        val items = characterStore.load()
        if (items.isEmpty()) return

        characterContainer.addView(
            TextView(this).apply {
                text = "Karakter (tap = tampilkan, tahan = hapus)"
                textSize = 12f
                setTextColor(Color.DKGRAY)
                setPadding(0, 8, 0, 4)
            }
        )

        items.forEach { item ->
            val button = Button(this).apply {
                text = "${item.name} · ${item.fps} fps"
                isAllCaps = false
                textSize = 12f
                setOnClickListener { showCharacter(item) }
                setOnLongClickListener {
                    characterStore.remove(item)
                    refreshCharacterUi()
                    processStatusView.text = "Karakter dihapus: ${item.name}"
                    true
                }
            }

            characterContainer.addView(
                button,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }
    }

    private fun keySeekBar(
        initialPercent: Int,
        onChange: (Int) -> Unit
    ): SeekBar = SeekBar(this).apply {
        max = 60
        progress = initialPercent
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(
                seekBar: SeekBar?,
                progress: Int,
                fromUser: Boolean
            ) {
                if (fromUser) onChange(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun showResizeHint() {
        Toast.makeText(this, RESIZE_HINT, Toast.LENGTH_LONG).show()
    }

    private fun displayNameOf(uri: Uri): String {
        var name: String? = null

        try {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) name = cursor.getString(0)
            }
        } catch (_: Exception) {
        }

        return name ?: uri.lastPathSegment ?: "video"
    }

    private fun canOpen(uri: Uri): Boolean = try {
        contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
    } catch (_: Exception) {
        false
    }

    private fun releasePermission(uriString: String) {
        try {
            contentResolver.releasePersistableUriPermission(
                Uri.parse(uriString),
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
        }
    }

    /** Memilih video sebagai video aktif dan memuat pratinjau. */
    private fun selectVideo(uri: Uri, name: String) {
        selectedVideoUri = uri
        videoStatusView.text = "Selected: $name"
        previewVideoView.visibility = View.VISIBLE
        previewVideoView.setVideoURI(uri)

        previewVideoView.setOnPreparedListener { player ->
            player.setVolume(0f, 0f)
            player.isLooping = true
            previewVideoView.start()
            videoStatusView.text = "Preview playing · muted · loop"
        }

        previewVideoView.setOnErrorListener { _, _, _ ->
            videoStatusView.text = "Preview playback failed."
            true
        }
    }

    private fun useHistoryItem(item: VideoHistoryItem) {
        val uri = Uri.parse(item.uri)

        if (!canOpen(uri)) {
            videoHistory.remove(item.uri)
            releasePermission(item.uri)
            refreshHistoryUi()
            videoStatusView.text =
                "File tidak ditemukan lagi, dihapus dari riwayat: ${item.name}"
            return
        }

        videoHistory.touch(item.uri)
        selectVideo(uri, item.name)
        refreshHistoryUi()
    }

    /** Memuat video terakhir yang valid saat aplikasi dibuka. */
    private fun restoreLastVideo() {
        for (item in videoHistory.load()) {
            val uri = Uri.parse(item.uri)

            if (canOpen(uri)) {
                selectVideo(uri, item.name)
                return
            }

            videoHistory.remove(item.uri)
            releasePermission(item.uri)
        }

        refreshHistoryUi()
    }

    private fun refreshHistoryUi() {
        historyContainer.removeAllViews()

        val items = videoHistory.load()
        if (items.isEmpty()) return

        historyContainer.addView(
            TextView(this).apply {
                text = "Riwayat video (tap = pakai, tahan = hapus)"
                textSize = 12f
                setTextColor(Color.DKGRAY)
                setPadding(0, 8, 0, 4)
            }
        )

        items.forEach { item ->
            val isCurrent = item.uri == selectedVideoUri?.toString()

            val button = Button(this).apply {
                text = (if (isCurrent) "▶ " else "") + item.name
                isAllCaps = false
                textSize = 12f
                setOnClickListener { useHistoryItem(item) }
                setOnLongClickListener {
                    videoHistory.remove(item.uri)
                    releasePermission(item.uri)
                    refreshHistoryUi()
                    videoStatusView.text = "Dihapus dari riwayat: ${item.name}"
                    true
                }
            }

            historyContainer.addView(
                button,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        historyContainer.addView(
            Button(this).apply {
                text = "Hapus semua riwayat"
                isAllCaps = false
                textSize = 12f
                setOnClickListener {
                    videoHistory.load().forEach { releasePermission(it.uri) }
                    videoHistory.clear()
                    refreshHistoryUi()
                    videoStatusView.text = "Riwayat dihapus."
                }
            }
        )
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun importVideo() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
            )
        }
        startActivityForResult(intent, REQUEST_VIDEO)
    }

    private fun togglePreviewPlayback() {
        if (selectedVideoUri == null) {
            videoStatusView.text = "Import a video first."
            return
        }

        if (previewVideoView.isPlaying) {
            previewVideoView.pause()
            videoStatusView.text = "Preview paused."
        } else {
            previewVideoView.start()
            videoStatusView.text = "Preview playing."
        }
    }

    private fun showFloatingVideo() {
        val uri = selectedVideoUri
        if (uri == null) {
            videoStatusView.text = "Import a video first."
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            requestOverlayPermission()
            return
        }

        try {
            videoOverlayController.show(uri)
            videoStatusView.text = "Floating video started."
            showResizeHint()
        } catch (error: Exception) {
            videoStatusView.text =
                "Floating playback failed: ${error.message}"
        }
    }

    @Deprecated("Legacy activity result API retained for diagnostic build")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode != REQUEST_VIDEO || resultCode != RESULT_OK) return

        val uri = data?.data ?: return
        val name = displayNameOf(uri)

        var persisted = false
        try {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            persisted = true
        } catch (_: Exception) {
        }

        selectVideo(uri, name)

        // Hanya video dengan izin permanen yang masuk riwayat,
        // karena tanpa itu aksesnya hilang setelah aplikasi ditutup.
        if (persisted) {
            videoHistory.add(uri, name).forEach { releasePermission(it.uri) }
        } else {
            Toast.makeText(
                this,
                "Video ini tidak bisa disimpan ke riwayat.",
                Toast.LENGTH_LONG
            ).show()
        }

        refreshHistoryUi()
    }

    private fun addButton(
        parent: LinearLayout,
        label: String,
        action: () -> Unit
    ) {
        val button = Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { action() }
        }

        parent.addView(
            button,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
    }

    private fun refreshReport() {
        val output = StringBuilder()

        output.appendLine("===== DEVICE =====")
        output.appendLine("Manufacturer: ${Build.MANUFACTURER}")
        output.appendLine("Model: ${Build.MODEL}")
        output.appendLine("Android: ${Build.VERSION.RELEASE}")
        output.appendLine("SDK: ${Build.VERSION.SDK_INT}")
        output.appendLine("ABI: ${Build.SUPPORTED_ABIS.joinToString()}")
        output.appendLine()

        output.appendLine("===== GRAPHICS =====")
        val activityManager =
            getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager

        val glVersion = activityManager.deviceConfigurationInfo.reqGlEsVersion
        val glMajor = glVersion shr 16
        val glMinor = glVersion and 0xffff

        output.appendLine("OpenGL ES: $glMajor.$glMinor")
        output.appendLine("EGL property: ${BuildProp.read("ro.hardware.egl")}")
        output.appendLine("Vulkan property: ${BuildProp.read("ro.hardware.vulkan")}")
        output.appendLine()

        output.appendLine("===== OVERLAY =====")
        output.appendLine("Permission: ${Settings.canDrawOverlays(this)}")
        output.appendLine("Active: ${overlayView != null}")
        output.appendLine("Mode: ${if (passThrough) "PASS-THROUGH" else "EDIT"}")
        output.appendLine("GL alpha overlay: ${alphaOverlayView != null}")
        output.appendLine()

        output.appendLine("===== VIDEO CODECS =====")

        try {
            val codecs = MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
            val videoCodecs = codecs.filter { info ->
                info.supportedTypes.any { it.startsWith("video/", true) }
            }

            output.appendLine("Total video codec entries: ${videoCodecs.size}")
            output.appendLine()

            videoCodecs.forEachIndexed { index, info ->
                output.appendLine("[${index + 1}] ${info.name}")
                output.appendLine("Type: ${if (info.isEncoder) "ENCODER" else "DECODER"}")

                if (Build.VERSION.SDK_INT >= 29) {
                    output.appendLine("Hardware: ${info.isHardwareAccelerated}")
                    output.appendLine("Software only: ${info.isSoftwareOnly}")
                    output.appendLine("Vendor: ${info.isVendor}")
                }

                info.supportedTypes
                    .filter { it.startsWith("video/", true) }
                    .forEach { mime ->
                        output.appendLine("MIME: $mime")

                        try {
                            val caps = info.getCapabilitiesForType(mime)
                            val video = caps.videoCapabilities

                            if (video != null) {
                                output.appendLine(
                                    "Widths: ${video.supportedWidths}"
                                )
                                output.appendLine(
                                    "Heights: ${video.supportedHeights}"
                                )
                                output.appendLine(
                                    "FPS: ${video.supportedFrameRates}"
                                )
                            }

                            output.appendLine(
                                "Color formats: ${
                                    caps.colorFormats.joinToString {
                                        colorFormatName(it)
                                    }
                                }"
                            )

                            output.appendLine(
                                "Profiles: ${
                                    caps.profileLevels.joinToString {
                                        "${it.profile}/${it.level}"
                                    }
                                }"
                            )
                        } catch (e: Exception) {
                            output.appendLine("Capability error: ${e.message}")
                        }
                    }

                output.appendLine("--------------------------------")
            }
        } catch (e: Exception) {
            output.appendLine("Codec enumeration failed: ${e.message}")
        }

        output.appendLine()
        output.appendLine("===== IMPORTANT =====")
        output.appendLine("Codec listing does NOT prove VP9 Alpha support.")
        output.appendLine("Real transparent video playback must be tested separately.")
        output.appendLine("This app does not process or upload any video.")

        reportView.text = output.toString()
    }

    private fun colorFormatName(value: Int): String {
        val name = when (value) {
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible ->
                "YUV420Flexible"
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar ->
                "YUV420Planar"
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar ->
                "YUV420SemiPlanar"
            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface ->
                "Surface"
            MediaCodecInfo.CodecCapabilities.COLOR_Format32bitARGB8888 ->
                "ARGB8888"
            MediaCodecInfo.CodecCapabilities.COLOR_Format32bitABGR8888 ->
                "ABGR8888"
            else -> "Unknown"
        }

        return "$name (0x${value.toString(16)})"
    }

    private fun requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } else {
            refreshReport()
        }
    }

    private fun showOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            requestOverlayPermission()
            return
        }

        if (overlayView != null) return

        val view = TextView(this).apply {
            text = "FLOVI TEST\nEDIT MODE"
            textSize = 15f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(20, 16, 20, 16)
            background = GradientDrawable().apply {
                setColor(Color.rgb(40, 90, 150))
                cornerRadius = 24f
            }
            elevation = 12f

            setOnTouchListener { _, event ->
                if (passThrough) return@setOnTouchListener false

                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = event.rawX
                        startY = event.rawY
                        initialX = overlayParams?.x ?: 0
                        initialY = overlayParams?.y ?: 0
                        true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        val params = overlayParams ?: return@setOnTouchListener false
                        params.x = initialX + (event.rawX - startX).toInt()
                        params.y = initialY + (event.rawY - startY).toInt()

                        try {
                            windowManager?.updateViewLayout(this, params)
                        } catch (_: Exception) {
                        }
                        true
                    }

                    else -> true
                }
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 80
            y = 240
            alpha = 0.70f
        }

        try {
            windowManager?.addView(view, params)
            overlayView = view
            overlayParams = params
            passThrough = false
            refreshReport()
        } catch (e: Exception) {
            reportView.text = "Could not create overlay: ${e.message}"
        }
    }

    private fun setOverlayMode(enablePassThrough: Boolean) {
        val view = overlayView ?: run {
            reportView.text = "Show test overlay first."
            return
        }

        val params = overlayParams ?: return

        passThrough = enablePassThrough

        params.flags =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                (if (enablePassThrough) {
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                } else {
                    0
                })

        params.alpha = 0.70f

        view.text = if (enablePassThrough) {
            "FLOVI TEST\nPASS-THROUGH"
        } else {
            "FLOVI TEST\nEDIT MODE"
        }

        try {
            windowManager?.updateViewLayout(view, params)
        } catch (e: Exception) {
            reportView.text = "Mode change failed: ${e.message}"
        }

        refreshReport()
    }

    private fun hideOverlay() {
        val view = overlayView ?: return

        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
        }

        overlayView = null
        overlayParams = null
        passThrough = false
        refreshReport()
    }

    private fun showAlphaOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            requestOverlayPermission()
            return
        }

        if (alphaOverlayView != null) return

        val glView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            holder.setFormat(PixelFormat.TRANSLUCENT)
            setZOrderOnTop(true)
            setRenderer(AlphaTestRenderer())
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            setBackgroundColor(Color.TRANSPARENT)
        }

        val size = (240 * resources.displayMetrics.density).toInt()

        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 40
            y = 300
            alpha = 1.0f
        }

        try {
            windowManager?.addView(glView, params)
            alphaOverlayView = glView
            refreshReport()
        } catch (e: Exception) {
            reportView.text = "GL alpha overlay failed: ${e.message}"
        }
    }

    private fun hideAlphaOverlay() {
        val view = alphaOverlayView ?: return

        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
        }

        alphaOverlayView = null
        refreshReport()
    }

    override fun onResume() {
        super.onResume()
        if (::reportView.isInitialized) refreshReport()
    }

    override fun onDestroy() {
        videoOverlayController.hide()
        if (::previewVideoView.isInitialized) {
            previewVideoView.stopPlayback()
        }
        hideAlphaOverlay()
        hideOverlay()
        super.onDestroy()
    }
}

private object BuildProp {
    fun read(key: String): String {
        return try {
            val process = Runtime.getRuntime().exec(
                arrayOf("getprop", key)
            )
            process.inputStream.bufferedReader().use {
                it.readText().trim().ifEmpty { "Unavailable" }
            }
        } catch (_: Exception) {
            "Unavailable"
        }
    }
}
