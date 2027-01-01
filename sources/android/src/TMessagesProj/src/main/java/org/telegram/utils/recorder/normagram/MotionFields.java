package org.telegram.utils.recorder.normagram;

import java.nio.ByteBuffer;
import static android.opengl.GLES30.*;
import static org.telegram.utils.recorder.normagram.RoundVideoOverlayRenderer.*;

final class MotionFields {
    private static final int SIDE = 640, GRID = 80, SAMPLE = 32;
    private static final String LUMA = """
            precision highp float;
            varying vec2 vTextureCoord;
            uniform sampler2D sTexture;
            void main() {
                gl_FragColor = vec4(dot(texture2D(sTexture,vTextureCoord).rgb,vec3(.299,.587,.114)),0.,0.,1.);
            }
            """;
    private static final String SMOOTH = """
            precision highp float;
            varying vec2 vTextureCoord;
            uniform highp sampler2D sTexture, reverseFlow;
            void main() {
                vec4 v[9];
                for (int i=0;i<9;i++) {
                    vec2 p=vTextureCoord+(vec2(mod(float(i),3.),float(i/3))-1.)/80.;
                    v[i]=vec4(texture2D(sTexture,p).xy,texture2D(reverseFlow,p).xy);
                }
                vec4 center=v[4];
                for (int i=0;i<5;i++) {
                    for (int j=8;j>0;j--) {
                        vec4 low=min(v[j-1],v[j]);
                        v[j]=max(v[j-1],v[j]);
                        v[j-1]=low;
                    }
                }
                gl_FragColor=(clamp(mix(center,v[4],.45),-63.,63.)*2.+128.)/255.;
            }
            """;
    private static final String MIDPOINT = """
            precision highp float;
            varying vec2 vTextureCoord;
            uniform sampler2D sTexture, nextFrame, field;
            vec4 motion(vec2 p) { return (texture2D(field,p)*255.-128.)/1280.; }
            float error(vec3 a,vec3 b,vec2 residual) {
                return dot(abs(a-b),vec3(.33333))+.09*smoothstep(1.,8.,length(residual)*640.);
            }
            void main() {
                vec2 p=vTextureCoord;
                vec4 v=motion(p);
                vec2 f=motion(p-.5*v.xy).xy, r=motion(p-.5*v.zw).zw;
                vec3 a=texture2D(sTexture,p-.5*f).rgb, b=texture2D(nextFrame,p+.5*f).rgb;
                vec3 c=texture2D(sTexture,p+.5*r).rgb, d=texture2D(nextFrame,p-.5*r).rgb;
                float e1=error(a,b,f+motion(p+.5*f).zw), e2=error(c,d,r+motion(p+.5*r).xy);
                vec3 mid=.5*mix(c+d,a+b,smoothstep(-.055,.055,e2-e1));
                vec3 base=.5*(texture2D(sTexture,p).rgb+texture2D(nextFrame,p).rgb);
                gl_FragColor=vec4(mix(mid,base,smoothstep(.08,.22,min(e1,e2))),1.);
            }
            """;
    private static final String CHECK = """
            precision highp float;
            varying vec2 vTextureCoord;
            uniform sampler2D sTexture, nextFrame, mid;
            float diff(vec3 a, vec3 b) { return dot(abs(a-b),vec3(.299,.587,.114)); }
            void main() {
                vec3 a=texture2D(sTexture,vTextureCoord).rgb;
                vec3 b=texture2D(nextFrame,vTextureCoord).rgb;
                vec3 c=texture2D(mid,vTextureCoord).rgb;
                gl_FragColor=vec4(diff(a,b),diff(a,c),diff(b,c),1.);
            }
            """;

    private final RoundVideoOverlayRenderer renderer;
    private final int[] tex = new int[6], fb = new int[4], pbo = new int[1];
    private final Program[] passes = new Program[4];

    MotionFields(RoundVideoOverlayRenderer renderer) {
        this.renderer = renderer;
        int[] block = new int[2];
        glGetIntegerv(0x8C90, block, 0);
        glGetIntegerv(0x8C91, block, 1);
        if (block[0] != 8 || block[1] != 8) throw new IllegalStateException("Unexpected motion grid");
        try {
            passes[0] = new Program(TEXTURE_VERTEX_SHADER, LUMA);
            passes[1] = new Program(TEXTURE_VERTEX_SHADER, SMOOTH);
            sampler(1,"reverseFlow",1);
            passes[2] = new Program(TEXTURE_VERTEX_SHADER, MIDPOINT);
            sampler(2,"nextFrame",1);
            sampler(2,"field",4);
            passes[3] = new Program(TEXTURE_VERTEX_SHADER, CHECK);
            sampler(3,"nextFrame",1);
            sampler(3,"mid",4);
            glGenTextures(tex.length,tex,0);
            glGenFramebuffers(fb.length,fb,0);
            for (int i=0; i<tex.length; i++) {
                int size = i < 2 ? SIDE : i == 3 ? SAMPLE : GRID;
                int filter = i < 2 ? GL_NEAREST : GL_LINEAR;
                bind(0, tex[i]);
                glTexStorage2D(GL_TEXTURE_2D,1,i < 2 ? GL_R8 : i < 4 ? GL_RGBA8 : GL_RGBA16F,size,size);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,filter);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,filter);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
                if (i >= 4) continue;
                glBindFramebuffer(GL_FRAMEBUFFER,fb[i]);
                glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,tex[i],0);
                if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE)
                    throw new IllegalStateException("Incomplete motion buffer");
            }
            glGenBuffers(1,pbo,0);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,pbo[0]);
            glBufferData(GL_PIXEL_PACK_BUFFER,SAMPLE*SAMPLE*4,null,GL_STREAM_READ);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
        } catch (RuntimeException e) {
            release();
            throw e;
        } finally {
            glBindFramebuffer(GL_FRAMEBUFFER,0);
        }
    }

    private void sampler(int pass,String name,int unit) {
        glUniform1i(glGetUniformLocation(passes[pass].program,name),unit);
    }

    private void bind(int unit,int name) {
        glActiveTexture(GL_TEXTURE0+unit);
        glBindTexture(GL_TEXTURE_2D,name);
    }

    private void render(int pass,int buffer,int size,int source) {
        glBindFramebuffer(GL_FRAMEBUFFER,buffer);
        glViewport(0,0,size,size);
        renderer.bindProgram(passes[pass],0);
        bind(0,source);
        glDrawArrays(GL_TRIANGLE_STRIP,0,4);
    }

    void luma(int index,int source) {
        render(0,fb[index],SIDE,source);
        glBindFramebuffer(GL_FRAMEBUFFER,0);
    }

    int field() {return tex[2];}

    boolean estimate(int old) {
        if (!FramePairs.estimate(tex[old],tex[1-old],tex[4],tex[5])) return false;
        bind(1,tex[5]);
        render(1,fb[2],GRID,tex[4]);
        glBindFramebuffer(GL_FRAMEBUFFER,0);
        return glGetError()==GL_NO_ERROR;
    }

    FramePairs.Reason midpoint(int old,int[] images,int destination,int size) {
        bind(1,images[1-old]);
        bind(4,tex[2]);
        render(2,destination,size,images[old]);
        bind(4,images[2]);
        render(3,fb[3],SAMPLE,images[old]);
        glBindBuffer(GL_PIXEL_PACK_BUFFER,pbo[0]);
        try {
            glReadPixels(0,0,SAMPLE,SAMPLE,GL_RGBA,GL_UNSIGNED_BYTE,0);
            glBindFramebuffer(GL_FRAMEBUFFER,0);
            int count = SAMPLE*SAMPLE;
            ByteBuffer data = (ByteBuffer)glMapBufferRange(GL_PIXEL_PACK_BUFFER,0,count*4,GL_MAP_READ_BIT);
            if (data == null) return FramePairs.Reason.ERROR;
            int delta=0, before=0, after=0;
            for (int i=0;i<count*4;i+=4) {
                delta += data.get(i)&255;
                before += data.get(i+1)&255;
                after += data.get(i+2)&255;
            }
            if (!glUnmapBuffer(GL_PIXEL_PACK_BUFFER) || glGetError()!=GL_NO_ERROR) return FramePairs.Reason.ERROR;
            return FramePairs.check((double)delta/count,(double)before/count,(double)after/count);
        } finally {
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);
            glBindFramebuffer(GL_FRAMEBUFFER,0);
        }
    }

    void release() {
        glDeleteBuffers(1,pbo,0);
        glDeleteFramebuffers(fb.length,fb,0);
        glDeleteTextures(tex.length,tex,0);
        for (Program pass : passes) if (pass != null) pass.release();
    }
}
