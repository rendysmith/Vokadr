package app.vokadr.editor.effects

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.Effect
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import app.vokadr.core.FaceBox
import app.vokadr.core.Filters
import app.vokadr.core.Look

/**
 * Builds Media3 video effects for a clip's [Look]. The same effects are used for the live preview
 * (ExoPlayer.setVideoEffects) and for export, so what you see is what you render.
 * All shaders are original GLSL written for Vokadr.
 */
object LookEffects {

    fun forLook(look: Look, face: FaceBox?): List<Effect> {
        val out = ArrayList<Effect>()
        if (look.hasBeauty) out += beauty(look, face ?: DEFAULT_FACE)
        if (look.hasGrade) out += grade(look)
        return out
    }

    private val DEFAULT_FACE = FaceBox(0.5f, 0.4f, 0.42f, 0.3f)

    /**
     * Preview effects that read the look on every frame. The player gets these once; switching
     * filters or clips only changes what [current] returns — no player restart (Media3 does not
     * reliably apply effect changes on a prepared player).
     */
    fun live(current: () -> Pair<Look, FaceBox?>): List<Effect> {
        var cachedLook: Look? = null
        var cachedGrade = Filters.resolve(Look())
        fun grade(): app.vokadr.core.GradeParams {
            val l = current().first
            if (l != cachedLook) { cachedLook = l; cachedGrade = Filters.resolve(l) }
            return cachedGrade
        }
        val beauty = ShaderEffect(BEAUTY_FS) { p ->
            val (look, f) = current()
            val face = f ?: DEFAULT_FACE
            p.setFloatUniform("uSmooth", (look.smooth + look.younger * 0.5f).coerceIn(0f, 1f))
            p.setFloatUniform("uGlow", look.glow)
            p.setFloatUniform("uLift", look.lift)
            p.setFloatUniform("uYounger", look.younger)
            p.setFloatUniform("uBright", look.bright)
            p.setFloatsUniform("uFace", floatArrayOf(face.cx, 1f - face.cy, face.w, face.h))
        }
        val gradeEffect = ShaderEffect(GRADE_FS) { p ->
            val g = grade()
            p.setFloatUniform("uBrightness", g.brightness)
            p.setFloatUniform("uContrast", g.contrast)
            p.setFloatUniform("uSaturation", g.saturation)
            p.setFloatUniform("uTemp", g.temperature)
            p.setFloatUniform("uTint", g.tint)
            p.setFloatUniform("uFade", g.fade)
            p.setFloatUniform("uVignette", g.vignette)
            p.setFloatUniform("uSharpen", g.sharpen)
            p.setFloatUniform("uMono", g.mono)
            p.setFloatsUniform("uShadowTint", g.shadowTint)
            p.setFloatsUniform("uHighTint", g.highlightTint)
        }
        return listOf(beauty, gradeEffect)
    }

    private fun grade(look: Look): Effect {
        val g = Filters.resolve(look)
        return ShaderEffect(GRADE_FS) { p ->
            p.setFloatUniform("uBrightness", g.brightness)
            p.setFloatUniform("uContrast", g.contrast)
            p.setFloatUniform("uSaturation", g.saturation)
            p.setFloatUniform("uTemp", g.temperature)
            p.setFloatUniform("uTint", g.tint)
            p.setFloatUniform("uFade", g.fade)
            p.setFloatUniform("uVignette", g.vignette)
            p.setFloatUniform("uSharpen", g.sharpen)
            p.setFloatUniform("uMono", g.mono)
            p.setFloatsUniform("uShadowTint", g.shadowTint)
            p.setFloatsUniform("uHighTint", g.highlightTint)
        }
    }

    private fun beauty(look: Look, face: FaceBox): Effect = ShaderEffect(BEAUTY_FS) { p ->
        p.setFloatUniform("uSmooth", (look.smooth + look.younger * 0.5f).coerceIn(0f, 1f))
        p.setFloatUniform("uGlow", look.glow)
        p.setFloatUniform("uLift", look.lift)
        p.setFloatUniform("uYounger", look.younger)
        p.setFloatUniform("uBright", look.bright)
        // Texture v axis points up; face boxes use image coordinates (y down).
        p.setFloatsUniform("uFace", floatArrayOf(face.cx, 1f - face.cy, face.w, face.h))
    }

    private const val VS = """
attribute vec4 aFramePosition;
varying vec2 vUv;
void main() {
  gl_Position = aFramePosition;
  vUv = aFramePosition.xy * 0.5 + 0.5;
}
"""

    private const val GRADE_FS = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uTexel;
uniform float uBrightness;
uniform float uContrast;
uniform float uSaturation;
uniform float uTemp;
uniform float uTint;
uniform float uFade;
uniform float uVignette;
uniform float uSharpen;
uniform float uMono;
uniform vec3 uShadowTint;
uniform vec3 uHighTint;
varying vec2 vUv;
const vec3 LUMA = vec3(0.299, 0.587, 0.114);
void main() {
  vec4 src = texture2D(uTexSampler, vUv);
  vec3 c = src.rgb;
  vec3 blur = (texture2D(uTexSampler, vUv + vec2(uTexel.x, 0.0)).rgb
             + texture2D(uTexSampler, vUv - vec2(uTexel.x, 0.0)).rgb
             + texture2D(uTexSampler, vUv + vec2(0.0, uTexel.y)).rgb
             + texture2D(uTexSampler, vUv - vec2(0.0, uTexel.y)).rgb) * 0.25;
  c += (c - blur) * uSharpen * 1.5;
  c += uBrightness;
  c = (c - 0.5) * uContrast + 0.5;
  float l = dot(c, LUMA);
  c = mix(vec3(l), c, uSaturation);
  c.r += uTemp * 0.10;
  c.b -= uTemp * 0.10;
  c.g += uTint * 0.08;
  l = clamp(dot(c, LUMA), 0.0, 1.0);
  c += uShadowTint * (1.0 - l) + uHighTint * l;
  c = mix(c, vec3(dot(c, LUMA)), uMono);
  c = uFade * 0.22 + c * (1.0 - uFade * 0.3);
  vec2 d = vUv - 0.5;
  float v = 1.0 - smoothstep(0.25, 0.85, length(d * vec2(1.0, 0.8)) * 1.25);
  c *= mix(1.0, v, uVignette);
  gl_FragColor = vec4(clamp(c, 0.0, 1.0), src.a);
}
"""

    private const val BEAUTY_FS = """
precision highp float;
uniform sampler2D uTexSampler;
uniform vec2 uTexel;
uniform float uSmooth;
uniform float uGlow;
uniform float uLift;
uniform float uYounger;
uniform float uBright;
uniform vec4 uFace;
varying vec2 vUv;
const vec3 LUMA = vec3(0.299, 0.587, 0.114);

float skin(vec3 c) {
  float cb = (-0.1687 * c.r - 0.3313 * c.g + 0.5 * c.b) + 0.5;
  float cr = (0.5 * c.r - 0.4187 * c.g - 0.0813 * c.b) + 0.5;
  float a = smoothstep(0.28, 0.32, cb) * (1.0 - smoothstep(0.50, 0.54, cb));
  float b = smoothstep(0.51, 0.54, cr) * (1.0 - smoothstep(0.68, 0.72, cr));
  return a * b;
}

vec2 liftWarp(vec2 uv) {
  vec2 c = uFace.xy;
  vec2 hs = max(uFace.zw * 0.5, vec2(0.02));
  vec2 q = (uv - c) / hs;
  // Jaw/cheek band: below the face centre, near the face outline.
  float band = exp(-pow((abs(q.x) - 0.85) * 2.2, 2.0)) * (1.0 - smoothstep(-0.4, 0.4, q.y)) * smoothstep(-1.6, -0.6, q.y);
  float k = 0.16 * uLift * band;
  uv.x = c.x + (uv.x - c.x) * (1.0 + k);
  uv.y -= 0.25 * k * hs.y;
  return uv;
}

void main() {
  if (uSmooth + uGlow + uLift + uYounger + uBright <= 0.0) {
    gl_FragColor = texture2D(uTexSampler, vUv);
    return;
  }
  vec2 uv = liftWarp(vUv);
  vec4 src = texture2D(uTexSampler, uv);
  vec3 c = src.rgb;

  // Edge-preserving skin smoothing (two sample rings, colour-weighted).
  vec2 r = uTexel * (2.0 + 4.0 * uSmooth);
  vec3 acc = c;
  float wsum = 1.0;
  for (int i = 0; i < 12; i++) {
    float a = float(i) * 0.5236;
    float ring = (i < 6) ? 1.0 : 2.0;
    vec2 o = vec2(cos(a + ring), sin(a + ring)) * r * ring;
    vec3 s = texture2D(uTexSampler, uv + o).rgb;
    vec3 d = s - c;
    float w = exp(-dot(d, d) * 60.0);
    acc += s * w;
    wsum += w;
  }
  vec3 smoothC = acc / wsum;
  float m = skin(c);
  c = mix(c, smoothC, clamp(uSmooth * m * 0.9, 0.0, 0.9));

  // Younger: lift skin shadows, calm redness.
  float l = dot(c, LUMA);
  c = mix(c, c + (0.08 * (1.0 - l)), uYounger * m);
  c.r = mix(c.r, c.r * 0.96 + c.g * 0.04, uYounger * m);

  // Glow: screen-blend a wide blur of the bright parts.
  vec2 gr = uTexel * 14.0;
  vec3 g = vec3(0.0);
  for (int i = 0; i < 8; i++) {
    float a = float(i) * 0.7854;
    g += texture2D(uTexSampler, uv + vec2(cos(a), sin(a)) * gr).rgb;
  }
  g = max(g / 8.0 - 0.45, 0.0) * 1.8;
  c = 1.0 - (1.0 - c) * (1.0 - g * uGlow * 0.85);
  c = mix(c, (c + g) * 0.5 + c * 0.5, uGlow * 0.15);

  // Bright: exposure and a little colour.
  c *= 1.0 + 0.25 * uBright;
  l = dot(c, LUMA);
  c = mix(vec3(l), c, 1.0 + 0.12 * uBright);

  gl_FragColor = vec4(clamp(c, 0.0, 1.0), src.a);
}
"""

    /** A full-frame fragment shader effect with per-frame uniforms. */
    private class ShaderEffect(private val fs: String, private val uniforms: (GlProgram) -> Unit) : GlEffect {
        override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(fs, uniforms)
    }

    private class Program(fs: String, private val uniforms: (GlProgram) -> Unit) :
        BaseGlShaderProgram(/* useHighPrecisionColorComponents= */ false, /* texturePoolCapacity= */ 1) {

        private val program: GlProgram = try {
            GlProgram(VS, fs).also {
                it.setBufferAttribute("aFramePosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
            }
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        private var texel = floatArrayOf(1f / 1080, 1f / 1920)

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            texel = floatArrayOf(1f / inputWidth, 1f / inputHeight)
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                program.setFloatsUniform("uTexel", texel)
                uniforms(program)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            } catch (e: GlUtil.GlException) {
                throw VideoFrameProcessingException(e, presentationTimeUs)
            }
        }

        override fun release() {
            super.release()
            try { program.delete() } catch (_: GlUtil.GlException) {}
        }
    }
}
