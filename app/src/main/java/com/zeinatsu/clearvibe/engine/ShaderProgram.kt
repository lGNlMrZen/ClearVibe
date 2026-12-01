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
        GLES20.glUniform2f(
            uTexelSizeLoc,
            1.0f / width.coerceAtLeast(1),
            1.0f / height.coerceAtLeast(1)
        )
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

                const vec3 LUMA_WEIGHTS = vec3(0.299, 0.587, 0.114);

                float getLuma(vec3 c) {
                    return dot(c, LUMA_WEIGHTS);
                }

                // Deteksi area warna kulit agar tekstur wajah tetap halus alami tanpa bintik kasar
                float detectSkinMask(vec3 rgb) {
                    float cb = -0.168736 * rgb.r - 0.331264 * rgb.g + 0.5 * rgb.b + 0.5;
                    float cr = 0.5 * rgb.r - 0.418688 * rgb.g - 0.081312 * rgb.b + 0.5;
                    float cbDist = smoothstep(0.30, 0.36, cb) * (1.0 - smoothstep(0.49, 0.55, cb));
                    float crDist = smoothstep(0.51, 0.56, cr) * (1.0 - smoothstep(0.67, 0.73, cr));
                    return clamp(cbDist * crDist, 0.0, 1.0);
                }

                void main() {
                    vec2 uv = vTexCoord;
                    vec3 center = texture2D(uTexture, uv).rgb;
                    float centerLuma = getLuma(center);
                    float skinMask = detectSkinMask(center);

                    float dnAmount = clamp(uDenoise * (1.0 + 0.25 * skinMask), 0.0, 1.0);
                    float shAmount = clamp(uSharpness / 1.5, 0.0, 1.25);
                    float clAmount = clamp(uClarity, 0.0, 1.0);

                    // 1. Edge-Preserving Bilateral Denoise (8-Neighbor)
                    float sigma = mix(0.035, 0.24, dnAmount);
                    float invTwoSigmaSq = -0.5 / (sigma * sigma);
                    float radiusScale = mix(1.0, 1.75, dnAmount);

                    vec2 dx = vec2(uTexelSize.x * radiusScale, 0.0);
                    vec2 dy = vec2(0.0, uTexelSize.y * radiusScale);

                    vec3 cN = texture2D(uTexture, uv - dy).rgb;
                    vec3 cS = texture2D(uTexture, uv + dy).rgb;
                    vec3 cW = texture2D(uTexture, uv - dx).rgb;
                    vec3 cE = texture2D(uTexture, uv + dx).rgb;

                    vec3 cNW = texture2D(uTexture, uv - dx - dy).rgb;
                    vec3 cNE = texture2D(uTexture, uv + dx - dy).rgb;
                    vec3 cSW = texture2D(uTexture, uv - dx + dy).rgb;
                    vec3 cSE = texture2D(uTexture, uv + dx + dy).rgb;

                    vec3 accColor = center * 2.0;
                    float accWeight = 2.0;

                    float dN = abs(getLuma(cN) - centerLuma);
                    float wN = exp(dN * dN * invTwoSigmaSq);
                    accColor += cN * wN; accWeight += wN;

                    float dS = abs(getLuma(cS) - centerLuma);
                    float wS = exp(dS * dS * invTwoSigmaSq);
                    accColor += cS * wS; accWeight += wS;

                    float dW = abs(getLuma(cW) - centerLuma);
                    float wW = exp(dW * dW * invTwoSigmaSq);
                    accColor += cW * wW; accWeight += wW;

                    float dE = abs(getLuma(cE) - centerLuma);
                    float wE = exp(dE * dE * invTwoSigmaSq);
                    accColor += cE * wE; accWeight += wE;

                    float dNW = abs(getLuma(cNW) - centerLuma);
                    float wNW = exp(dNW * dNW * invTwoSigmaSq) * 0.72;
                    accColor += cNW * wNW; accWeight += wNW;

                    float dNE = abs(getLuma(cNE) - centerLuma);
                    float wNE = exp(dNE * dNE * invTwoSigmaSq) * 0.72;
                    accColor += cNE * wNE; accWeight += wNE;

                    float dSW = abs(getLuma(cSW) - centerLuma);
                    float wSW = exp(dSW * dSW * invTwoSigmaSq) * 0.72;
                    accColor += cSW * wSW; accWeight += wSW;

                    float dSE = abs(getLuma(cSE) - centerLuma);
                    float wSE = exp(dSE * dSE * invTwoSigmaSq) * 0.72;
                    accColor += cSE * wSE; accWeight += wSE;

                    vec3 denoised = mix(center, accColor / max(accWeight, 0.0001), clamp(dnAmount * 1.15, 0.0, 1.0));

                    // 2. Multi-Scale Contrast Adaptive Sharpening (CAS) dengan Perlindungan Kulit
                    vec3 crossAvg = (cN + cS + cW + cE) * 0.25;
                    vec3 diagAvg = (cNW + cNE + cSW + cSE) * 0.25;
                    vec3 fullBlur = crossAvg * 0.65 + diagAvg * 0.35;

                    vec3 minNeigh = min(denoised, min(min(cN, cS), min(cW, cE)));
                    vec3 maxNeigh = max(denoised, max(max(cN, cS), max(cW, cE)));

                    vec3 localContrast = clamp(maxNeigh - minNeigh, 0.002, 1.0);
                    float edgeStrength = clamp(getLuma(localContrast) * 4.0, 0.0, 1.0);
                    // Di area kulit datar (edge rendah), kurangi sharpening kasar; di mata/alis/tepi (edge tinggi), tetap tajam
                    float skinSharpFactor = mix(1.0, mix(0.42, 1.05, edgeStrength), skinMask);

                    vec3 haloGuard = clamp(1.12 - localContrast * 0.95, 0.28, 1.18);
                    vec3 fineDetail = denoised - crossAvg;
                    vec3 medDetail = denoised - fullBlur;

                    vec3 sharpened = denoised + (fineDetail * 1.55 + medDetail * 0.75) * shAmount * haloGuard * skinSharpFactor;
                    sharpened = clamp(sharpened, minNeigh - 0.045, maxNeigh + 0.045);

                    // 3. Micro-Contrast Clarity & Natural Vibrance
                    float lum = getLuma(sharpened);
                    float midtoneWeight = 1.0 - clamp(abs(lum - 0.5) * 2.0, 0.0, 1.0);
                    vec3 clarified = sharpened + medDetail * (clAmount * 1.15 * (0.45 + 0.55 * midtoneWeight));

                    float maxC = max(clarified.r, max(clarified.g, clarified.b));
                    float minC = min(clarified.r, min(clarified.g, clarified.b));
                    float sat = maxC - minC;
                    float vibBoost = clAmount * 0.20 * (1.0 - clamp(sat, 0.0, 1.0)) * (1.0 - 0.35 * skinMask);
                    float outLum = getLuma(clarified);
                    vec3 finalColor = mix(vec3(outLum), clarified, 1.0 + vibBoost);

                    gl_FragColor = vec4(clamp(finalColor, 0.0, 1.0), 1.0);
                }
            """.trimIndent()
        }
    }
}
