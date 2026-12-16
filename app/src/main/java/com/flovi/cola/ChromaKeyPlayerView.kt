package com.flovi.cola

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.net.Uri
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Mode penghapusan latar. */
object KeyMode {
    const val OFF = 0
    const val GREEN = 1
    const val BLACK = 2
}

/**
 * Potongan GLSL bersama untuk penghapusan latar, dipakai oleh pemutar
 * real-time dan pipeline export agar hasilnya identik.
 *
 * applyKey mengembalikan warna (spill sudah ditekan) dan alpha.
 */
internal const val KEY_GLSL = """
uniform int uMode;
uniform float uSim;
uniform float uSmooth;
uniform float uSpill;

vec3 applyKey(vec3 c, out float a) {
    a = 1.0;

    if (uMode == 1) {
        // Green screen: jarak warna di ruang CbCr.
        float cb = -0.168736 * c.r - 0.331264 * c.g + 0.5 * c.b;
        float cr = 0.5 * c.r - 0.418688 * c.g - 0.081312 * c.b;
        float d = distance(vec2(cb, cr), vec2(-0.331264, -0.418688));
        a = smoothstep(uSim, uSim + uSmooth, d);

        // Spill suppression: batasi hijau berlebih di tepi.
        float limit = max(c.r, c.b);
        c.g = mix(c.g, min(c.g, limit), uSpill);
    } else if (uMode == 2) {
        // Black screen: alpha dari kecerahan piksel.
        float l = max(c.r, max(c.g, c.b));
        a = smoothstep(uSim, uSim + uSmooth, l);
    }

    return c;
}
"""

/**
 * Pemutar video (muted, loop) yang dirender lewat OpenGL ES.
 *
 * Dua mode:
 * - Biasa ([packedAlpha] = false): video sumber diputar dan latar
 *   green/black screen dihapus real-time sesuai [keyMode]. Jalur uji.
 * - Packed alpha ([packedAlpha] = true): memutar file hasil export, yaitu
 *   warna di separuh kiri dan matte alpha di separuh kanan. Tidak ada
 *   proses key saat tampil; shader hanya menggabungkan warna dan alpha.
 *
 * Ukuran tampilan mengikuti rasio yang diatur pemanggil; area transparan
 * tidak di-crop.
 */
class ChromaKeyPlayerView(
    context: Context,
    private val packedAlpha: Boolean = false
) : GLSurfaceView(context) {

    private val renderer = KeyRenderer(packedAlpha)
    private var player: MediaPlayer? = null
    private var videoSurface: Surface? = null
    private var pendingUri: Uri? = null

    var keyMode: Int
        get() = renderer.mode
        set(value) {
            renderer.mode = value
            requestRender()
        }

    /** Ambang kemiripan warna latar, 0..1. */
    var similarity: Float
        get() = renderer.similarity
        set(value) {
            renderer.similarity = value
            requestRender()
        }

    /** Kehalusan tepi, 0..1. */
    var smoothness: Float
        get() = renderer.smoothness
        set(value) {
            renderer.smoothness = value
            requestRender()
        }

    init {
        setEGLContextClientVersion(2)
        setEGLConfigChooser(8, 8, 8, 8, 16, 0)
        holder.setFormat(PixelFormat.TRANSLUCENT)
        setZOrderOnTop(true)
        setRenderer(renderer)
        renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
    }

    fun play(uri: Uri) {
        pendingUri = uri

        renderer.onSurfaceReady = { surface ->
            post { startPlayer(surface) }
        }

        renderer.onFrameReady = { requestRender() }
    }

    fun stop() {
        releasePlayer()
        pendingUri = null
        renderer.onSurfaceReady = null
        renderer.onFrameReady = null
    }

    private fun startPlayer(surface: Surface) {
        val uri = pendingUri ?: return

        releasePlayer()
        videoSurface = surface

        try {
            val mediaPlayer = MediaPlayer()
            mediaPlayer.setSurface(surface)
            mediaPlayer.setDataSource(context, uri)
            mediaPlayer.setVolume(0f, 0f)
            mediaPlayer.isLooping = true
            mediaPlayer.setOnPreparedListener { it.start() }
            mediaPlayer.setOnErrorListener { _, _, _ -> true }
            mediaPlayer.prepareAsync()
            player = mediaPlayer
        } catch (_: Exception) {
            releasePlayer()
        }
    }

    private fun releasePlayer() {
        try {
            player?.release()
        } catch (_: Exception) {
        }
        player = null

        try {
            videoSurface?.release()
        } catch (_: Exception) {
        }
        videoSurface = null
    }

    override fun onDetachedFromWindow() {
        releasePlayer()
        super.onDetachedFromWindow()
    }

    private class KeyRenderer(private val packed: Boolean) :
        GLSurfaceView.Renderer {

        @Volatile var mode = KeyMode.OFF
        @Volatile var similarity = 0.15f
        @Volatile var smoothness = 0.10f
        @Volatile var spill = 0.8f

        var onSurfaceReady: ((Surface) -> Unit)? = null
        var onFrameReady: (() -> Unit)? = null

        private var program = 0
        private var textureId = 0
        private var surfaceTexture: SurfaceTexture? = null

        @Volatile private var frameAvailable = false
        private var hasFrame = false
        private val texMatrix = FloatArray(16)

        private var posHandle = 0
        private var uvHandle = 0
        private var matrixHandle = 0
        private var texHandle = 0
        private var modeHandle = 0
        private var simHandle = 0
        private var smoothHandle = 0
        private var spillHandle = 0

        private lateinit var vertices: FloatBuffer

        // Jalur biasa: satu koordinat tekstur untuk seluruh frame.
        private val plainVertexShader = """
            attribute vec2 aPosition;
            attribute vec2 aUv;
            uniform mat4 uTexMatrix;
            varying vec2 vUv;

            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vUv = (uTexMatrix * vec4(aUv, 0.0, 1.0)).xy;
            }
        """.trimIndent()

        private val plainFragmentShader = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;

            varying vec2 vUv;
            uniform samplerExternalOES uTex;
            $KEY_GLSL

            void main() {
                float a;
                vec3 c = applyKey(texture2D(uTex, vUv).rgb, a);

                // Premultiplied alpha untuk compositing jendela.
                gl_FragColor = vec4(c * a, a);
            }
        """.trimIndent()

        // Jalur packed alpha: warna di separuh kiri, alpha di separuh kanan.
        private val packedVertexShader = """
            attribute vec2 aPosition;
            attribute vec2 aUv;
            uniform mat4 uTexMatrix;
            varying vec2 vUv;
            varying vec2 vUvAlpha;

            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                float xc = 0.002 + aUv.x * 0.496;
                float xa = 0.502 + aUv.x * 0.496;
                vUv = (uTexMatrix * vec4(xc, aUv.y, 0.0, 1.0)).xy;
                vUvAlpha = (uTexMatrix * vec4(xa, aUv.y, 0.0, 1.0)).xy;
            }
        """.trimIndent()

        private val packedFragmentShader = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;

            varying vec2 vUv;
            varying vec2 vUvAlpha;
            uniform samplerExternalOES uTex;

            void main() {
                vec3 c = texture2D(uTex, vUv).rgb;
                float a = texture2D(uTex, vUvAlpha).r;

                // Warna sudah premultiplied saat export; jaga tetap valid.
                gl_FragColor = vec4(min(c, vec3(a)), a);
            }
        """.trimIndent()

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glClearColor(0f, 0f, 0f, 0f)

            val vs = compile(
                GLES20.GL_VERTEX_SHADER,
                if (packed) packedVertexShader else plainVertexShader
            )
            val fs = compile(
                GLES20.GL_FRAGMENT_SHADER,
                if (packed) packedFragmentShader else plainFragmentShader
            )

            program = GLES20.glCreateProgram()
            GLES20.glAttachShader(program, vs)
            GLES20.glAttachShader(program, fs)
            GLES20.glLinkProgram(program)

            val status = IntArray(1)
            GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                throw IllegalStateException(GLES20.glGetProgramInfoLog(program))
            }

            posHandle = GLES20.glGetAttribLocation(program, "aPosition")
            uvHandle = GLES20.glGetAttribLocation(program, "aUv")
            matrixHandle = GLES20.glGetUniformLocation(program, "uTexMatrix")
            texHandle = GLES20.glGetUniformLocation(program, "uTex")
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

            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            textureId = textures[0]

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

            hasFrame = false
            frameAvailable = false
            surfaceTexture?.release()
            val texture = SurfaceTexture(textureId)
            texture.setOnFrameAvailableListener {
                frameAvailable = true
                onFrameReady?.invoke()
            }
            surfaceTexture = texture

            onSurfaceReady?.invoke(Surface(texture))
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            GLES20.glViewport(0, 0, width, height)
        }

        override fun onDrawFrame(gl: GL10?) {
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

            val texture = surfaceTexture ?: return

            if (frameAvailable) {
                frameAvailable = false
                texture.updateTexImage()
                texture.getTransformMatrix(texMatrix)
                hasFrame = true
            } else if (!hasFrame) {
                // Belum ada frame pertama.
                return
            }

            GLES20.glUseProgram(program)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glUniform1i(texHandle, 0)
            GLES20.glUniformMatrix4fv(matrixHandle, 1, false, texMatrix, 0)

            // Uniform key tidak ada di jalur packed (handle = -1, diabaikan).
            GLES20.glUniform1i(modeHandle, mode)
            GLES20.glUniform1f(simHandle, similarity)
            GLES20.glUniform1f(smoothHandle, smoothness.coerceAtLeast(0.001f))
            GLES20.glUniform1f(spillHandle, spill)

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
                val error = GLES20.glGetShaderInfoLog(shader)
                GLES20.glDeleteShader(shader)
                throw IllegalStateException(error)
            }

            return shader
        }
    }
}
