package org.telegram.utils.recorder.normagram;

import android.test.AndroidTestCase;
import android.opengl.EGLConfig;
import static android.opengl.EGL14.*;
import static android.opengl.GLES20.*;

public class CameraShaderTest extends AndroidTestCase {
    public void testMotionAndOcclusion() throws Exception {
        var display=eglGetDisplay(EGL_DEFAULT_DISPLAY);
        assertTrue(eglInitialize(display,new int[2],0,new int[2],0));
        var configs=new EGLConfig[1];
        assertTrue(eglChooseConfig(display,new int[]{EGL_RENDERABLE_TYPE,EGL_OPENGL_ES2_BIT,
                EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_ALPHA_SIZE,8,EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_NONE},0,configs,0,1,new int[1],0));
        var context=eglCreateContext(display,configs[0],EGL_NO_CONTEXT,new int[]{EGL_CONTEXT_CLIENT_VERSION,2,EGL_NONE},0);
        var surface=eglCreatePbufferSurface(display,configs[0],new int[]{EGL_WIDTH,16,EGL_HEIGHT,16,EGL_NONE},0);
        try {
            assertTrue(eglMakeCurrent(display,surface,surface,context));
            var shader=new RoundVideoOverlayRenderer.Program(RoundVideoOverlayRenderer.TEXTURE_VERTEX_SHADER,ShadowFusion.ACCUMULATE);
            var xy=floats(-1,-1,1,-1,-1,1,1,1);
            var uv=floats(0,0,1,0,0,1,1,1);
            glVertexAttribPointer(0,2,GL_FLOAT,false,0,xy);
            glVertexAttribPointer(1,2,GL_FLOAT,false,0,uv);
            glEnableVertexAttribArray(0);
            glEnableVertexAttribArray(1);
            glViewport(0,0,16,16);
            glUniform1i(glGetUniformLocation(shader.program,"history"),1);
            glUniform1i(glGetUniformLocation(shader.program,"field"),2);
            glUniform1f(glGetUniformLocation(shader.program,"valid"),1);
            int[] ids=new int[3];
            glGenTextures(3,ids,0);
            for (int i=0;i<3;i++) {
                glActiveTexture(GL_TEXTURE0+i);
                glBindTexture(GL_TEXTURE_2D,ids[i]);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
                glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
                var bytes=java.nio.ByteBuffer.allocateDirect(16*16*4);
                for(int y=0;y<16;y++) for(int x=0;x<16;x++) {
                    if(i==2) bytes.put((byte)(y==9?128:208)).put((byte)128).put((byte)48).put((byte)128);
                    else {
                        int v=x==(i==0?6:5)?(i==0?90:84):20;
                        if(i==1 && x==9) v=224;
                        bytes.put((byte)v).put((byte)v).put((byte)v).put((byte)255);
                    }
                }
                bytes.position(0);
                glTexImage2D(GL_TEXTURE_2D,0,GL_RGBA,16,16,0,GL_RGBA,GL_UNSIGNED_BYTE,bytes);
            }
            glDrawArrays(GL_TRIANGLE_STRIP,0,4);
            var result=java.nio.ByteBuffer.allocateDirect(16*16*4);
            glReadPixels(0,0,16,16,GL_RGBA,GL_UNSIGNED_BYTE,result);
            assertEquals(GL_NO_ERROR,glGetError());
            int corrected=result.get(6*4)&255;
            assertTrue("warped history "+corrected,corrected>=85 && corrected<=87);
            assertEquals(20,result.get(5*4)&255);
            assertEquals(20,result.get(10*4)&255);
            assertEquals(90,result.get((9*16+6)*4)&255);
            glUniform1f(glGetUniformLocation(shader.program,"valid"),0);
            glDrawArrays(GL_TRIANGLE_STRIP,0,4);
            glReadPixels(0,0,16,16,GL_RGBA,GL_UNSIGNED_BYTE,result);
            assertEquals(90,result.get(6*4)&255);
            shader.release();
            glDeleteTextures(3,ids,0);
            var shapes = new RoundVideoShapeRenderer();
            try {
                for (int i = 0; i < org.telegram.utils.roundvideo.RoundVideoShapes.COUNT; i++) {
                    glClearColor(1f, 1f, 1f, 1f);
                    glClear(GL_COLOR_BUFFER_BIT);
                    shapes.uploadRadii(org.telegram.utils.roundvideo.RoundVideoShapes.profile(i));
                    shapes.cut(16,16);
                    result.position(0);
                    glReadPixels(0,0,16,16,GL_RGBA,GL_UNSIGNED_BYTE,result);
                    assertEquals(GL_NO_ERROR, glGetError());
                    assertEquals(0, result.get(3) & 255);
                    assertEquals(255, result.get((8*16+8)*4+3) & 255);
                }
            } finally {
                shapes.release();
            }
        } finally {
            eglMakeCurrent(display,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
            eglDestroySurface(display,surface);
            eglDestroyContext(display,context);
            eglTerminate(display);
        }
    }
    private static java.nio.FloatBuffer floats(float... values) {
        var b=java.nio.ByteBuffer.allocateDirect(values.length*4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer();
        b.put(values);b.position(0);
        return b;
    }
}
