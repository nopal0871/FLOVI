package com.nopal.flovi.diagnostic

import android.opengl.GLES20
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class AlphaTestRenderer : GLSurfaceView.Renderer {

    private var program = 0
    private var positionHandle = 0
    private var uvHandle = 0
    private var timeHandle = 0
    private lateinit var vertices: FloatBuffer

    private val vertexShader = """
        attribute vec2 aPosition;
        attribute vec2 aUv;
        varying vec2 vUv;

        void main() {
            gl_Position = vec4(aPosition, 0.0, 1.0);
            vUv = aUv;
        }
    """.trimIndent()

    private val fragmentShader = """
        precision mediump float;

        varying vec2 vUv;
        uniform float uTime;

        vec3 hsv2rgb(vec3 c) {
            vec3 p = abs(
                fract(c.xxx + vec3(0.0, 0.6667, 0.3333))
                * 6.0 - 3.0
            );
            return c.z * mix(
                vec3(1.0),
                clamp(p - 1.0, 0.0, 1.0),
                c.y
            );
        }

        void main() {
            vec2 center = vec2(
                0.5 + 0.27 * sin(uTime * 1.2),
                0.5 + 0.27 * sin(uTime * 2.4)
            );

            float d = length(vUv - center);

            float radius = 0.13;
            float body = 1.0 - smoothstep(
                radius - 0.008,
                radius + 0.008,
                d
            );

            float glow = exp(-d * 24.0) * 0.35;

            float hue = fract(uTime * 0.20);
            vec3 color = hsv2rgb(vec3(hue, 0.95, 1.0));

            float alpha = max(body * 0.95, glow);

            gl_FragColor = vec4(color, alpha);
        }
    """.trimIndent()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFunc(
            GLES20.GL_SRC_ALPHA,
            GLES20.GL_ONE_MINUS_SRC_ALPHA
        )

        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexShader)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentShader)

        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)

        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)

        if (status[0] == 0) {
            throw IllegalStateException(GLES20.glGetProgramInfoLog(program))
        }

        positionHandle = GLES20.glGetAttribLocation(program, "aPosition")
        uvHandle = GLES20.glGetAttribLocation(program, "aUv")
        timeHandle = GLES20.glGetUniformLocation(program, "uTime")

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

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClearColor(0f, 0f, 0f, 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        GLES20.glUseProgram(program)

        val time = System.nanoTime() / 1_000_000_000f
        GLES20.glUniform1f(timeHandle, time)

        vertices.position(0)
        GLES20.glEnableVertexAttribArray(positionHandle)
        GLES20.glVertexAttribPointer(
            positionHandle, 2,
            GLES20.GL_FLOAT, false, 16, vertices
        )

        vertices.position(2)
        GLES20.glEnableVertexAttribArray(uvHandle)
        GLES20.glVertexAttribPointer(
            uvHandle, 2,
            GLES20.GL_FLOAT, false, 16, vertices
        )

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(positionHandle)
        GLES20.glDisableVertexAttribArray(uvHandle)
    }

    private fun compileShader(type: Int, source: String): Int {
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
