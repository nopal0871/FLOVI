package com.flovi.cola

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Creation Engine: memproses video SATU KALI menjadi file packed alpha.
 *
 * Pipeline: MediaExtractor -> decoder (ke SurfaceTexture) -> shader key
 * (GPU) -> encoder H.264 (lewat input Surface) -> MediaMuxer (.mp4).
 *
 * Format keluaran (frame video lebar 2W x tinggi H):
 * - separuh kiri : warna premultiplied hasil key (latar jadi hitam)
 * - separuh kanan: matte alpha (putih = tampil, hitam = transparan)
 *
 * Saat tampil, pemutar hanya menggabungkan keduanya; tidak ada key lagi.
 * Tanpa audio. Panggil [process] dari thread latar (memblokir).
 */
class KeyedTranscoder(private val context: Context) {

    class Params(
        val source: Uri,
        val outputFile: File,
        val keyMode: Int,
        val similarity: Float,
        val smoothness: Float,
        val fps: Int,
        /** Rasio lebar/tinggi video sumber (sudah memperhitungkan rotasi). */
        val aspect: Float,
        val startMs: Long = 0L,
        val maxDurationMs: Long = MAX_DURATION_MS
    )

    class Result(val width: Int, val height: Int, val frames: Int)

    companion object {
        const val MAX_DURATION_MS = 5000L

        // Sisi terpanjang keluaran per separuh (warna). Karakter tampil kecil.
        private const val MAX_SIDE = 512
        private const val ALIGN = 16
        private const val TIMEOUT_US = 10_000L
        private const val FRAME_WAIT_MS = 3000L
    }

    /** Ukuran satu separuh (W x H), kelipatan 16 agar aman bagi encoder. */
    private fun outputSize(aspect: Float): Pair<Int, Int> {
        fun align(v: Float): Int =
            max(ALIGN, ((v / ALIGN).roundToInt()) * ALIGN)

        return if (aspect >= 1f) {
            align(MAX_SIDE.toFloat()) to align(MAX_SIDE / aspect)
        } else {
            align(MAX_SIDE * aspect) to align(MAX_SIDE.toFloat())
        }
    }

    fun process(params: Params, onProgress: (Int) -> Unit): Result {
        require(params.keyMode != KeyMode.OFF) { "Pilih mode key terlebih dahulu." }

        val (halfW, height) = outputSize(params.aspect)
        val packedW = halfW * 2

        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var egl: EglHelper? = null
        var frames: FrameSource? = null
        var muxerStarted = false
        var trackIndex = -1
        var framesWritten = 0

        try {
            extractor.setDataSource(context, params.source, null)

            var videoTrack = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i)
                    .getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/")) {
                    videoTrack = i
                    break
                }
            }
            if (videoTrack < 0) error("Tidak ada track video.")

            extractor.selectTrack(videoTrack)
            val inputFormat = extractor.getTrackFormat(videoTrack)
            val inputMime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: error("MIME video tidak diketahui.")

            val startUs = params.startMs * 1000L
            val endUs = startUs + params.maxDurationMs * 1000L
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            // Encoder H.264 dengan input Surface.
            val bitrate = max(
                2_000_000,
                (packedW.toLong() * height * params.fps / 5).toInt()
            )
            val outputFormat = MediaFormat.createVideoFormat(
                MediaFormat.MIMETYPE_VIDEO_AVC, packedW, height
            ).apply {
                setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                )
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, params.fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }

            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            encoder = enc
            enc.configure(outputFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            val encoderSurface = enc.createInputSurface()
            enc.start()

            val helper = EglHelper(encoderSurface)
            egl = helper
            helper.makeCurrent()

            val source = FrameSource()
            frames = source
            val renderer = KeyRenderer(
                params.keyMode, params.similarity, params.smoothness
            )

            // Decoder merender ke SurfaceTexture milik kita.
            val dec = MediaCodec.createDecoderByType(inputMime)
            decoder = dec
            dec.configure(inputFormat, source.surface, null, 0)
            dec.start()

            params.outputFile.parentFile?.mkdirs()
            if (params.outputFile.exists()) params.outputFile.delete()
            val mux = MediaMuxer(
                params.outputFile.absolutePath,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )
            muxer = mux

            val encInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                val deadline = System.nanoTime() + 5_000_000_000L

                while (true) {
                    val index = enc.dequeueOutputBuffer(encInfo, TIMEOUT_US)

                    when {
                        index == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                            if (!endOfStream) return
                            if (System.nanoTime() > deadline) {
                                error("Encoder tidak menyelesaikan stream.")
                            }
                        }

                        index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (muxerStarted) error("Format encoder berubah dua kali.")
                            trackIndex = mux.addTrack(enc.outputFormat)
                            mux.start()
                            muxerStarted = true
                        }

                        index >= 0 -> {
                            val data = enc.getOutputBuffer(index)
                                ?: error("Buffer encoder kosong.")

                            if (encInfo.flags and
                                MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                            ) {
                                encInfo.size = 0
                            }

                            if (encInfo.size > 0 && muxerStarted) {
                                data.position(encInfo.offset)
                                data.limit(encInfo.offset + encInfo.size)
                                mux.writeSampleData(trackIndex, data, encInfo)
                            }

                            enc.releaseOutputBuffer(index, false)

                            if (encInfo.flags and
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            ) {
                                return
                            }
                        }
                    }
                }
            }

            val decInfo = MediaCodec.BufferInfo()
            val frameIntervalUs = 1_000_000L / params.fps
            var nextOutUs = 0L
            var inputDone = false
            var decoderDone = false

            while (!decoderDone) {
                if (!inputDone) {
                    val inIndex = dec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val buffer = dec.getInputBuffer(inIndex)
                            ?: error("Buffer decoder kosong.")
                        val size = extractor.readSampleData(buffer, 0)
                        val sampleUs = extractor.sampleTime

                        if (size < 0 || sampleUs > endUs) {
                            dec.queueInputBuffer(
                                inIndex, 0, 0, 0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(inIndex, 0, size, sampleUs, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIndex = dec.dequeueOutputBuffer(decInfo, TIMEOUT_US)

                if (outIndex >= 0) {
                    val eos = decInfo.flags and
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    val ptsUs = decInfo.presentationTimeUs
                    val relUs = ptsUs - startUs

                    val use = decInfo.size > 0 &&
                        ptsUs >= startUs &&
                        ptsUs <= endUs &&
                        relUs + frameIntervalUs / 4 >= nextOutUs

                    if (use) source.prepareForFrame()
                    dec.releaseOutputBuffer(outIndex, use)

                    if (use) {
                        if (!source.awaitFrame(FRAME_WAIT_MS)) {
                            error("Frame dari decoder tidak datang.")
                        }

                        renderer.draw(
                            source.textureId, source.matrix,
                            halfW, height
                        )
                        helper.setPresentationTime(relUs * 1000L)
                        helper.swapBuffers()
                        framesWritten++

                        nextOutUs += frameIntervalUs
                        if (nextOutUs < relUs - frameIntervalUs) {
                            nextOutUs = relUs
                        }

                        drainEncoder(false)

                        val span = (endUs - startUs).coerceAtLeast(1L)
                        onProgress(((relUs * 100L) / span).toInt().coerceIn(0, 99))
                    }

                    if (eos) decoderDone = true
                }
            }

            if (framesWritten == 0) error("Tidak ada frame yang berhasil diproses.")

            enc.signalEndOfInputStream()
            drainEncoder(true)
            onProgress(100)

            return Result(packedW, height, framesWritten)
        } finally {
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { encoder?.stop() } catch (_: Exception) {}
            try { encoder?.release() } catch (_: Exception) {}
            try {
                if (muxerStarted) muxer?.stop()
            } catch (_: Exception) {}
            try { muxer?.release() } catch (_: Exception) {}
            try { frames?.release() } catch (_: Exception) {}
            try { egl?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    /** EGL context yang menggambar ke input Surface milik encoder. */
    private class EglHelper(private val surface: Surface) {

        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

        init {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) error("EGL display tidak tersedia.")

            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
                error("eglInitialize gagal.")
            }

            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGLExt.EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE
            )

            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            if (!EGL14.eglChooseConfig(
                    display, attribs, 0, configs, 0, 1, count, 0
                ) || count[0] <= 0
            ) {
                error("Tidak ada EGL config yang cocok.")
            }

            eglContext = EGL14.eglCreateContext(
                display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                0
            )

            eglSurface = EGL14.eglCreateWindowSurface(
                display, configs[0], surface,
                intArrayOf(EGL14.EGL_NONE), 0
            )
        }

        fun makeCurrent() {
            if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, eglContext)) {
                error("eglMakeCurrent gagal.")
            }
        }

        fun setPresentationTime(ns: Long) {
            EGLExt.eglPresentationTimeANDROID(display, eglSurface, ns)
        }

        fun swapBuffers() {
            if (!EGL14.eglSwapBuffers(display, eglSurface)) {
                error("eglSwapBuffers gagal.")
            }
        }

        fun release() {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(
                    display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
                EGL14.eglDestroySurface(display, eglSurface)
                EGL14.eglDestroyContext(display, eglContext)
                EGL14.eglReleaseThread()
                EGL14.eglTerminate(display)
            }

            display = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            eglSurface = EGL14.EGL_NO_SURFACE
            surface.release()
        }
    }

    /** Tekstur OES + SurfaceTexture tempat decoder merender frame. */
    private class FrameSource {

        private val thread = HandlerThread("flovi-frames").apply { start() }
        private val frameSignal = Semaphore(0)
        private val surfaceTexture: SurfaceTexture
        val surface: Surface
        val textureId: Int
        val matrix = FloatArray(16)

        init {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            textureId = ids[0]

            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE
            )

            surfaceTexture = SurfaceTexture(textureId)
            surfaceTexture.setOnFrameAvailableListener(
                { frameSignal.release() },
                Handler(thread.looper)
            )
            surface = Surface(surfaceTexture)
        }

        fun prepareForFrame() {
            frameSignal.drainPermits()
        }

        fun awaitFrame(timeoutMs: Long): Boolean {
            if (!frameSignal.tryAcquire(timeoutMs, TimeUnit.MILLISECONDS)) {
                return false
            }

            surfaceTexture.updateTexImage()
            surfaceTexture.getTransformMatrix(matrix)
            return true
        }

        fun release() {
            surface.release()
            surfaceTexture.release()
            thread.quitSafely()
        }
    }

    /** Menggambar satu frame ke format packed: warna kiri, alpha kanan. */
    private class KeyRenderer(
        private val mode: Int,
        private val similarity: Float,
        private val smoothness: Float
    ) {
        private val vertexShader = """
            attribute vec2 aPosition;
            attribute vec2 aUv;
            uniform mat4 uTexMatrix;
            varying vec2 vUv;

            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vUv = (uTexMatrix * vec4(aUv, 0.0, 1.0)).xy;
            }
        """.trimIndent()

        private val fragmentShader = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;

            varying vec2 vUv;
            uniform samplerExternalOES uTex;
            uniform int uPass;
            $KEY_GLSL

            void main() {
                float a;
                vec3 c = applyKey(texture2D(uTex, vUv).rgb, a);

                if (uPass == 1) {
                    gl_FragColor = vec4(a, a, a, 1.0);
                } else {
                    gl_FragColor = vec4(c * a, 1.0);
                }
            }
        """.trimIndent()

        private val program: Int
        private val posHandle: Int
        private val uvHandle: Int
        private val matrixHandle: Int
        private val texHandle: Int
        private val passHandle: Int
        private val modeHandle: Int
        private val simHandle: Int
        private val smoothHandle: Int
        private val spillHandle: Int
        private val vertices: FloatBuffer

        init {
            val vs = compile(GLES20.GL_VERTEX_SHADER, vertexShader)
            val fs = compile(GLES20.GL_FRAGMENT_SHADER, fragmentShader)

            program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vs)
            GLES20.glAttachShader(program, fs)
            GLES20.glLinkProgram(program)

            val status = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                error(GLES20.glGetProgramInfoLog(program))
            }

            posHandle = GLES20.glGetAttribLocation(program, "aPosition")
            uvHandle = GLES20.glGetAttribLocation(program, "aUv")
            matrixHandle = GLES20.glGetUniformLocation(program, "uTexMatrix")
            texHandle = GLES20.glGetUniformLocation(program, "uTex")
            passHandle = GLES20.glGetUniformLocation(program, "uPass")
            modeHandle = GLES20.glGetUniformLocation(program, "uMode")
            simHandle = GLES20.glGetUniformLocation(program, "uSim")
            smoothHandle = GLES20.glGetUniformLocation(program, "uSmooth")
            spillHandle = GLES20.glGetUniformLocation(program, "uSpill")

            val data = floatArrayOf(
                -1f, -1f, 0f, 0f,
                 1f, -1f, 1f, 0f,
                -1f,  1f, 0f, 1f,
                 1f,  1f, 1f, 1f
            )
            vertices = ByteBuffer.allocateDirect(data.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
            vertices.put(data)
            vertices.position(0)
        }

        fun draw(textureId: Int, matrix: FloatArray, halfW: Int, height: Int) {
            GLES20.glViewport(0, 0, halfW * 2, height)
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            GLES20.glUseProgram(program)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glUniform1i(texHandle, 0)
            GLES20.glUniformMatrix4fv(matrixHandle, 1, false, matrix, 0)
            GLES20.glUniform1i(modeHandle, mode)
            GLES20.glUniform1f(simHandle, similarity)
            GLES20.glUniform1f(smoothHandle, smoothness.coerceAtLeast(0.001f))
            GLES20.glUniform1f(spillHandle, 0.8f)

            vertices.position(0)
            GLES20.glEnableVertexAttribArray(posHandle)
            GLES20.glVertexAttribPointer(
                posHandle, 2, GLES20.GL_FLOAT, false, 16, vertices
            )
            vertices.position(2)
            GLES20.glEnableVertexAttribArray(uvHandle)
            GLES20.glVertexAttribPointer(
                uvHandle, 2, GLES20.GL_FLOAT, false, 16, vertices
            )

            // Separuh kiri: warna. Separuh kanan: matte alpha.
            GLES20.glViewport(0, 0, halfW, height)
            GLES20.glUniform1i(passHandle, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glViewport(halfW, 0, halfW, height)
            GLES20.glUniform1i(passHandle, 1)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glDisableVertexAttribArray(posHandle)
            GLES20.glDisableVertexAttribArray(uvHandle)
        }

        private fun compile(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)

            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)

            if (status[0] == 0) {
                val log = GLES20.glGetShaderInfoLog(shader)
                GLES20.glDeleteShader(shader)
                error(log)
            }

            return shader
        }
    }
}
