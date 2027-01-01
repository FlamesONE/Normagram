#include <jni.h>
#include <EGL/egl.h>
#include <GLES2/gl2.h>

typedef void (GL_APIENTRYP EstimateMotion)(GLuint, GLuint, GLuint);

JNIEXPORT jboolean JNICALL
Java_org_telegram_utils_recorder_normagram_FramePairs_estimate(JNIEnv *env, jclass cls,
        jint previous, jint current, jint forward, jint reverse) {
    EstimateMotion estimate = (EstimateMotion) eglGetProcAddress("glTexEstimateMotionQCOM");
    if (!estimate || glGetError() != GL_NO_ERROR) return JNI_FALSE;
    estimate(previous, current, forward);
    estimate(current, previous, reverse);
    return glGetError() == GL_NO_ERROR;
}
