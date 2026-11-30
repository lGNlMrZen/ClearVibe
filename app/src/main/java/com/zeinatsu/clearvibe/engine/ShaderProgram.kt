package com.zeinatsu.clearvibe.engine

import android.opengl.GLES11Ext
import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

class ShaderProgram(private val isExternalOes: Boolean) {

    private var programId: Int = 0
    private var aPositionLoc: Int = -1
    private var aTexCoordLoc: Int = -1
    private var uTexMatrixLoc: Int = -1
    private var uTexelSizeLoc: Int = -1
    private var uSharpnessLoc: Int = -1
    private var uDenoiseLoc: Int = -1
    private var uClarityLoc: Int = -1

    private val quadVertices: FloatBuffer = ByteBuffer
        .allocateDirect(QUAD_DATA.size * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()
        .apply {
            put(QUAD_DATA)
            position(0)
        }

    init {
        val vertexShader = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragmentShader = compileShader(
            GLES20.GL_FRAGMENT_SHADER,
            buildFragmentShader(isExternalOes)
        )
        programId = GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vertexShader)
            GLES20.glAttachShader(prog, fragmentShader)
            GLES20.glLinkProgram(prog)
            val linkStatus = IntArray(1)
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linkStatus, 0)
            if (linkStatus[0] == 0) {
                val info = GLES20.glGetProgramInfoLog(prog)
                GLES20.glDeleteProgram(prog)
                throw RuntimeException("Failed to link shader program: $info")
            }
        }
        GLES20.glDeleteShader(vertexShader)
        GLES20.glDeleteShader(fragmentShader)

        aPositionLoc = GLES20.glGetAttribLocation(programId, "aPosition")
        aTexCoordLoc = GLES20.glGetAttribLocation(programId, "aTexCoord")
        uTexMatrixLoc = GLES20.glGetUniformLocation(programId, "uTexMatrix")
        uTexelSizeLoc = GLES20.glGetUniformLocation(programId, "uTexelSize")
        uSharpnessLoc = GLES20.glGetUniformLocation(programId, "uSharpness")
        uDenoiseLoc = GLES20.glGetUniformLocation(programId, "uDenoise")
        uClarityLoc = GLES20.glGetUniformLocation(programId, "uClarity")
    }

    fun draw(
        textureId: Int,
        texMatrix: FloatArray,
        width: Int,
        height: Int,
        params: EnhanceParams
    ) {
        GLES20.glUseProgram(programId)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        val target = if (isExternalOes) GLES11Ext.GL_TEXTURE_EXTERNAL_OES else GLES20.GL_TEXTURE_2D
        GLES20.glBindTexture(target, textureId)

        GLES20.glUniformMatrix4fv(uTexMatrixLoc, 1, false, texMatrix, 0)
        GLES20.glUniform2f(uTexelSizeLoc, 1.0f / width.coerceAtLeast(1), 1.0f / height.coerceAtLeast(1))
        GLES20.glUniform1f(uSharpnessLoc, params.sharpness)
        GLES20.glUniform1f(uDenoiseLoc, params.denoise)
        GLES20.glUniform1f(uClarityLoc, params.clarity)

        quadVertices.position(0)
        GLES20.glVertexAttribPointer(aPositionLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
        GLES20.glEnableVertexAttribArray(aPositionLoc)

        quadVertices.position(2)
        GLES20.glVertexAttribPointer(aTexCoordLoc, 2, GLES20.GL_FLOAT, false, 16, quadVertices)
        GLES20.glEnableVertexAttribArray(aTexCoordLoc)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPositionLoc)
        GLES20.glDisableVertexAttribArray(aTexCoordLoc)
        GLES20.glBindTexture(target, 0)
    }

    fun release() {
        if (programId != 0) {
            GLES20.glDeleteProgram(programId)
            programId = 0
        }
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw RuntimeException("Shader compile error: $log")
        }
        return shader
    }

    companion object {
        private val QUAD_DATA = floatArrayOf(
            -1f, -1f, 0f, 0f,
             1f, -1f, 1f, 0f,
            -1f,  1f, 0f, 1f,
             1f,  1f, 1f, 1f
        )

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        private fun buildFragmentShader(isExternalOes: Boolean): String {
            val header = if (isExternalOes) {
                """
                #extension GL_OES_EGL_image_external : require
                precision highp float;
                uniform samplerExternalOES uTexture;
                """
            } else {
                """
                precision highp float;
                uniform sampler2D uTexture;
                """
            }

            return """
                $header
                varying vec2 vTexCoord;
                uniform vec2 uTexelSize;
                uniform float uSharpness;
                uniform float uDenoise;
                uniform float uClarity;

                float getLuma(vec3 c) {
                    return dot(c, vec3(0.299, 0.587, 0.114));
                }

                void main() {
                    vec3 center = texture2D(uTexture, vTexCoord).rgb;
                    float centerLuma = getLuma(center);

                    // 1. Edge-Preserving 3x3 Bilateral Denoise
                    vec3 sumColor = center * 1.5;
                    float sumWeight = 1.5;
                    float sigmaRange = mix(0.03, 0.26, clamp(uDenoise, 0.0, 1.0));
                    float stepScale = mix(1.0, 1.8, clamp(uDenoise, 0.0, 1.0));

                    for (int x = -1; x <= 1; x++) {
                        for (int y = -1; y <= 1; y++) {
                            if (x == 0 && y == 0) continue;
                            vec2 offset = vec2(float(x), float(y)) * uTexelSize * stepScale;
                            vec3 sampleCol = texture2D(uTexture, vTexCoord + offset).rgb;
                            float lumaDiff = abs(getLuma(sampleCol) - centerLuma);
                            float rangeWeight = exp(-(lumaDiff * lumaDiff) / (2.0 * sigmaRange * sigmaRange));
                            float spatialWeight = (x == 0 || y == 0) ? 1.0 : 0.75;
                            float w = rangeWeight * spatialWeight;
                            sumColor += sampleCol * w;
                            sumWeight += w;
                        }
                    }
                    vec3 denoised = mix(center, sumColor / sumWeight, clamp(uDenoise * 1.25, 0.0, 1.0));

                    // 2. Contrast Adaptive Sharpening (CAS)
                    vec3 n = texture2D(uTexture, vTexCoord + vec2(0.0, -uTexelSize.y * 1.25)).rgb;
                    vec3 s = texture2D(uTexture, vTexCoord + vec2(0.0,  uTexelSize.y * 1.25)).rgb;
                    vec3 w = texture2D(uTexture, vTexCoord + vec2(-uTexelSize.x * 1.25, 0.0)).rgb;
                    vec3 e = texture2D(uTexture, vTexCoord + vec2( uTexelSize.x * 1.25, 0.0)).rgb;

                    vec3 minRGB = min(denoised, min(min(n, s), min(w, e)));
                    vec3 maxRGB = max(denoised, max(max(n, s), max(w, e)));
                    vec3 contrast = clamp(maxRGB - minRGB, 0.001, 1.0);
                    vec3 adaptiveWeight = clamp(1.15 - contrast * 1.1, 0.25, 1.15);

                    vec3 blurCross = (n + s + w + e) * 0.25;
                    vec3 highPass = denoised - blurCross;
                    vec3 sharpened = denoised + highPass * (uSharpness * 2.6) * adaptiveWeight;

                    // 3. Micro-Contrast Clarity & Color Crispness
                    float lum = getLuma(sharpened);
                    float midtoneMask = 0.55 + 0.45 * (1.0 - abs(lum - 0.5) * 2.0);
                    float contrastCentered = (lum - 0.5) * (1.0 + uClarity * 0.35);
                    vec3 clarityBoost = sharpened + (sharpened - blurCross) * (uClarity * 1.35 * midtoneMask);
                    clarityBoost = mix(clarityBoost, clarityBoost + vec3(contrastCentered - (lum - 0.5)), uClarity * 0.35);

                    float maxC = max(clarityBoost.r, max(clarityBoost.g, clarityBoost.b));
                    float minC = min(clarityBoost.r, min(clarityBoost.g, clarityBoost.b));
                    float sat = maxC - minC;
                    vec3 finalColor = mix(vec3(getLuma(clarityBoost)), clarityBoost, 1.0 + uClarity * 0.28 * (1.0 - sat));

                    gl_FragColor = vec4(clamp(finalColor, 0.0, 1.0), 1.0);
                }
            """.trimIndent()
        }
    }
}
