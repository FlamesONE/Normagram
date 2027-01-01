package org.telegram.utils.recorder.normagram;

import java.util.Arrays;

import static android.opengl.GLES20.*;
import static org.telegram.utils.recorder.normagram.RoundProfiles.Variant.*;
import static org.telegram.utils.recorder.normagram.RoundVideoOverlayRenderer.*;

final class RoundFramePass {
    private MotionFields motion;
    private boolean exhausted;
    private Program fusion;
    private FramePairs budget=new FramePairs();
    private final int[] pair=new int[3];
    private static final String FILTER = """
            precision highp float;
            varying vec2 vTextureCoord;
            uniform sampler2D sTexture, previous;
            uniform float temporal, shadows;
            void main() {
                vec3 c = texture2D(sTexture,vTextureCoord).rgb;
                vec3 d = texture2D(previous,vTextureCoord).rgb - c;
                float motion = max(abs(d.r), max(abs(d.g),abs(d.b)));
                c += temporal * d * (1.0 - smoothstep(.025,.095,motion));
                float y = dot(c,vec3(.2126,.7152,.0722));
                c *= 1.0 + shadows * (1.0 - smoothstep(.03,.58,y)) * (1.0 - max(c.r,max(c.g,c.b)));
                gl_FragColor = vec4(c,1.0);
            }
            """;
    private static final String OUTPUT = """
            precision highp float;
            varying vec2 vTextureCoord;
            uniform sampler2D sTexture, mask, blurred;
            uniform vec2 stepUV;
            void main() {
                vec2 uv = vTextureCoord;
                vec2 a = stepUV, b = vec2(a.x,-a.y);
                vec3 c = (texture2D(sTexture,uv+a).rgb + texture2D(sTexture,uv-a).rgb +
                          texture2D(sTexture,uv+b).rgb + texture2D(sTexture,uv-b).rgb)*.25;
                #ifdef COMPOSE
                c = mix(texture2D(blurred,uv).rgb*.25,c,texture2D(mask,uv).a);
                #endif
                gl_FragColor = vec4(c,1.0);
            }
            """;

    private final RoundVideoOverlayRenderer renderer;
    private final RoundEncoding encoding;
    private final int[] textures,buffers;
    private final int size;
    private final Program filter, output;
    private int current;
    private long previous = -1;
    private boolean switched;
    private boolean disabled;

    RoundFramePass(RoundVideoOverlayRenderer renderer, RoundEncoding encoding, int size, int crop, boolean compose) {
        this.renderer = renderer;
        textures=new int[encoding.localLight?5:3];
        buffers=new int[textures.length];
        this.encoding = encoding;
        this.size = encoding.variant == DENOISE ? Math.max(size, Math.min(1440, crop)) : size;
        filter = new Program(TEXTURE_VERTEX_SHADER, FILTER);
        glUniform1i(glGetUniformLocation(filter.program, "previous"), 1);
        if (encoding.localLight) {
            fusion=new Program(TEXTURE_VERTEX_SHADER,ShadowFusion.ACCUMULATE);
            glUniform1i(glGetUniformLocation(fusion.program,"history"),1);
            glUniform1i(glGetUniformLocation(fusion.program,"field"),4);
        }
        String fragment=encoding.localLight?OUTPUT.replace("void main()",ShadowFusion.TONE+"void main()")
                .replace("#ifdef COMPOSE","c=lift(c);\n#ifdef COMPOSE"):OUTPUT;
        output = new Program(TEXTURE_VERTEX_SHADER, (compose ? "#define COMPOSE\n" : "") + fragment);
        glUniform1i(glGetUniformLocation(output.program, "mask"), 2);
        glUniform1i(glGetUniformLocation(output.program, "blurred"), 3);
        glGenTextures(textures.length, textures, 0);
        glGenFramebuffers(buffers.length, buffers, 0);
        for (int i = 0; i < textures.length; i++) {
            int side = this.size;
            bind(i, 0);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, side, side, 0, GL_RGBA, GL_UNSIGNED_BYTE, null);
            glBindFramebuffer(GL_FRAMEBUFFER, buffers[i]);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, textures[i], 0);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                release();
                throw new IllegalStateException("Round frame buffer unavailable");
            }
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        if (encoding.variant == WIDE60 || fusion!=null) {
            try { motion = new MotionFields(renderer); }
            catch (RuntimeException e) { release(); throw e; }
        }
    }

    private void bind(int index, int unit) {
        glActiveTexture(GL_TEXTURE0 + unit);
        glBindTexture(GL_TEXTURE_2D, textures[index]);
    }

    private void draw(int index, int width, int height, boolean reduce) {
        glViewport(0, 0, width, height);
        renderer.bindProgram(output, 0);
        bind(index, 0);
        float radius = reduce ? .25f / width : 0;
        glUniform2f(glGetUniformLocation(output.program, "stepUV"), radius, radius);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    void reset() { switched = true; previous = -1; }

    boolean disabled() { return disabled; }

    void stop(String reason) {
        disabled = true;
        if (encoding.metrics != null) encoding.metrics.fallback = reason;
    }

    interface Submit { void frame(long pts); }

    boolean render(int camera, float[] matrix, long time, long pts, int width, int height, Submit submit) {
        if (disabled) return false;
        long started = System.nanoTime();
        int old = 1 - current;
        glBindFramebuffer(GL_FRAMEBUFFER, buffers[current]);
        renderer.captureSquare(camera, matrix, size);
        renderer.prepareBackground(camera, matrix, time);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        long gap = pts - previous;
        int source = current;
        if (motion!=null) {
            motion.luma(current,textures[current]);
            boolean valid=previous>=0 && FramePairs.interpolate(gap,0,switched);
            if (valid && !motion.estimate(old)) {stop("motion_error");return false;}
            if (fusion!=null) {
                glBindFramebuffer(GL_FRAMEBUFFER,buffers[3+current]);
                glViewport(0,0,size,size);
                renderer.bindProgram(fusion,0);
                bind(current,0);
                bind(3+old,1);
                glActiveTexture(GL_TEXTURE4);
                glBindTexture(GL_TEXTURE_2D,motion.field());
                glUniform1f(glGetUniformLocation(fusion.program,"valid"),valid?1:0);
                glDrawArrays(GL_TRIANGLE_STRIP,0,4);
                glBindFramebuffer(GL_FRAMEBUFFER,0);
                if(glGetError()!=GL_NO_ERROR) {stop("fusion_error");return false;}
                source=3+current;
                encoding.fused=true;
                if(encoding.metrics!=null) {
                    encoding.metrics.filtered++;
                    if(valid) encoding.metrics.accumulated++;
                }
            }
            if (!exhausted && encoding.variant==WIDE60 && encoding.frameRate()==60 && previous>=0 && gap>2_000_000) {
                pair[current]=textures[source];
                pair[old]=textures[fusion==null?old:3+old];
                pair[2]=textures[2];
                FramePairs.Reason reason = !valid?FramePairs.Reason.GAP:motion.midpoint(old,pair,buffers[2],size);
                if(reason==FramePairs.Reason.ERROR && glGetError()!=GL_NO_ERROR) {stop("gl_error");return false;}
                draw(reason == FramePairs.Reason.NONE ? 2 : source, width, height, false);
                submit.frame(FramePairs.middle(previous, pts));
                if (encoding.metrics != null) encoding.metrics.recordPair(reason);
            }
        } else {
            glBindFramebuffer(GL_FRAMEBUFFER, buffers[2]);
            glViewport(0, 0, size, size);
            renderer.bindProgram(filter, 0);
            bind(current, 0);
            bind(old, 1);
            boolean blend = encoding.variant == DENOISE && previous >= 0 && gap < 55_000_000 && !switched;
            glUniform1f(glGetUniformLocation(filter.program, "temporal"), blend ? .38f : 0);
            glUniform1f(glGetUniformLocation(filter.program, "shadows"), encoding.variant == SHADOWS ? .42f : 0);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            source = 2;
        }
        draw(source, width, height, size > width);
        current = old;
        previous = pts;
        switched = false;
        if (budget.overBudget(System.nanoTime() - started)) {
            if (fusion==null || exhausted || encoding.variant!=WIDE60) stop("gl_budget");
            else {
                exhausted = true;
                budget=new FramePairs();
                if (encoding.metrics != null) encoding.metrics.fallback = "gl_budget";
            }
        }
        return true;
    }

    void release() {
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glDeleteTextures(textures.length, textures, 0);
        glDeleteFramebuffers(buffers.length, buffers, 0);
        if (motion != null) motion.release();
        if(fusion!=null) fusion.release();
        output.release();
        filter.release();
    }

    static RoundFramePass create(RoundVideoOverlayRenderer renderer, RoundEncoding encoding, int size, int crop, boolean compose) {
        var extensions = Arrays.asList(String.valueOf(glGetString(GL_EXTENSIONS)).split(" "));
        boolean supported = android.os.Build.VERSION.SDK_INT >= 24 && glGetString(GL_VERSION).startsWith("OpenGL ES 3")
                && extensions.contains("GL_QCOM_motion_estimation");
        if (encoding.metrics != null) {
            encoding.metrics.glVersion = glGetString(GL_VERSION);
            encoding.metrics.motion = extensions.contains("GL_QCOM_motion_estimation");
        }
        if (encoding.stock) return null;
        if ((encoding.variant == WIDE60 || encoding.localLight) && (!supported || !encoding.localLight && encoding.frameRate() != 60)) {
            if (encoding.metrics != null) encoding.metrics.fallback = supported ? "encoder" : "extension_missing";
            return null;
        }
        if (!encoding.localLight && encoding.variant != WIDE60 && encoding.variant != DENOISE && encoding.variant != SHADOWS) return null;
        try {
            return new RoundFramePass(renderer, encoding, size, crop, compose);
        } catch (RuntimeException e) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            if (encoding.metrics != null) encoding.metrics.fallback = "gl_init";
            android.util.Log.w("Normagram", "Optional frame processing unavailable", e);
            return null;
        }
    }
}
