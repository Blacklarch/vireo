// SPDX-License-Identifier: GPL-3.0-only
#include "bridge.h"

#include <errno.h>
#include <jni.h>
#include <stdio.h>
#include <string.h>

#define JNI_METHOD(name) Java_org_blacklarch_vireo_NativeTerminal_##name
#define SESSION(handle) ((Session *)(intptr_t)(handle))

static void fail(JNIEnv *env, const char *operation, int error) {
    char message[192];
    snprintf(message, sizeof(message), "%s: %s", operation, strerror(error));
    jclass exception = (*env)->FindClass(env, "java/io/IOException");
    if (exception) (*env)->ThrowNew(env, exception, message);
}

JNIEXPORT jlong JNICALL JNI_METHOD(open)(JNIEnv *env, jobject self, jint cols, jint rows,
                                          jint width, jint height, jbyteArray program,
                                          jbyteArray args, jbyteArray environment, jbyteArray cwd) {
    (void)self;
    jbyteArray arrays[4] = {program, args, environment, cwd};
    jbyte *bytes[4] = {NULL, NULL, NULL, NULL};
    jsize lengths[4] = {0, 0, 0, 0};
    Session *session = NULL;
    int result = -EINVAL;
    for (int i = 0; i < 4; i++) {
        lengths[i] = (*env)->GetArrayLength(env, arrays[i]);
        bytes[i] = (*env)->GetByteArrayElements(env, arrays[i], NULL);
        if (!bytes[i]) goto done;
    }
    result = vireo_start(cols, rows, width, height, (const char *)bytes[0], (const uint8_t *)bytes[1],
                         (size_t)lengths[1], (const uint8_t *)bytes[2], (size_t)lengths[2],
                         (const char *)bytes[3], &session);
    if (result < 0) fail(env, "Could not start the shell", -result);
done:
    for (int i = 0; i < 4; i++) {
        if (bytes[i]) (*env)->ReleaseByteArrayElements(env, arrays[i], bytes[i], JNI_ABORT);
    }
    return (jlong)(intptr_t)session;
}

JNIEXPORT void JNICALL JNI_METHOD(write)(JNIEnv *env, jobject self, jlong handle, jbyteArray data) {
    (void)self;
    jsize length = (*env)->GetArrayLength(env, data);
    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return;
    vireo_send(SESSION(handle), (const uint8_t *)bytes, (size_t)length);
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
}

JNIEXPORT jlong JNICALL JNI_METHOD(openSocket)(JNIEnv *env, jobject self, jint cols, jint rows,
                                               jint width, jint height, jint fd) {
    (void)self;
    Session *session = NULL;
    int result = vireo_start_socket(cols, rows, width, height, fd, &session);
    if (result < 0) fail(env, "Could not initialize SSH terminal", -result);
    return (jlong)(intptr_t)session;
}

JNIEXPORT void JNICALL JNI_METHOD(key)(JNIEnv *env, jobject self, jlong handle, jint key,
                                         jint modifiers) {
    (void)self;
    if (!vireo_key(SESSION(handle), key, modifiers)) fail(env, "Could not encode key", EINVAL);
}

JNIEXPORT jint JNICALL JNI_METHOD(paste)(JNIEnv *env, jobject self, jlong handle, jbyteArray data,
                                         jboolean confirmed) {
    (void)self;
    jsize length = (*env)->GetArrayLength(env, data);
    jbyte *bytes = (*env)->GetByteArrayElements(env, data, NULL);
    if (!bytes) return -1;
    int result = vireo_vt_paste(vireo_terminal(SESSION(handle)), (const uint8_t *)bytes,
                                (size_t)length, confirmed == JNI_TRUE);
    (*env)->ReleaseByteArrayElements(env, data, bytes, JNI_ABORT);
    return result;
}

JNIEXPORT void JNICALL JNI_METHOD(resize)(JNIEnv *env, jobject self, jlong handle, jint cols,
                                            jint rows, jint width, jint height) {
    (void)self;
    int result = vireo_resize(SESSION(handle), cols, rows, width, height);
    if (result < 0) fail(env, "Could not resize the terminal", -result);
}

JNIEXPORT void JNICALL JNI_METHOD(scroll)(JNIEnv *env, jobject self, jlong handle, jint rows) {
    (void)self;
    if (!vireo_vt_scroll(vireo_terminal(SESSION(handle)), rows)) {
        fail(env, "Could not scroll terminal history", EINVAL);
    }
}

JNIEXPORT jint JNICALL JNI_METHOD(pump)(JNIEnv *env, jobject self, jlong handle) {
    (void)self;
    int result = vireo_pump(SESSION(handle));
    if (result < 0) fail(env, "Terminal I/O failed", -result);
    return result;
}

JNIEXPORT void JNICALL JNI_METHOD(waitForActivity)(JNIEnv *env, jobject self, jlong handle,
                                                     jint timeout_ms) {
    (void)self;
    int result = vireo_wait(SESSION(handle), timeout_ms);
    if (result < 0) fail(env, "Terminal I/O failed", -result);
}

JNIEXPORT void JNICALL JNI_METHOD(wake)(JNIEnv *env, jobject self, jlong handle) {
    (void)env;
    (void)self;
    vireo_wake(SESSION(handle));
}

JNIEXPORT jintArray JNICALL JNI_METHOD(snapshot)(JNIEnv *env, jobject self, jlong handle) {
    (void)self;
    size_t len = 0;
    const int32_t *frame = vireo_vt_snapshot(vireo_terminal(SESSION(handle)), &len);
    if (!frame) {
        fail(env, "Could not read terminal cells", EIO);
        return NULL;
    }
    jintArray array = (*env)->NewIntArray(env, (jsize)len);
    if (array) (*env)->SetIntArrayRegion(env, array, 0, (jsize)len, frame);
    return array;
}

JNIEXPORT void JNICALL JNI_METHOD(theme)(JNIEnv *env, jobject self, jlong handle, jintArray colors,
                                           jint cursor_style, jboolean apply_cursor) {
    (void)self;
    jsize length = (*env)->GetArrayLength(env, colors);
    jint *values = (*env)->GetIntArrayElements(env, colors, NULL);
    if (!values) return;
    bool ok = vireo_vt_theme(vireo_terminal(SESSION(handle)), (const int32_t *)values, (size_t)length,
                             cursor_style, apply_cursor == JNI_TRUE);
    (*env)->ReleaseIntArrayElements(env, colors, values, JNI_ABORT);
    if (!ok) fail(env, "Could not apply the terminal colors", EINVAL);
}

JNIEXPORT jint JNICALL JNI_METHOD(pid)(JNIEnv *env, jobject self, jlong handle) {
    (void)env;
    (void)self;
    return vireo_pid(SESSION(handle));
}

JNIEXPORT void JNICALL JNI_METHOD(close)(JNIEnv *env, jobject self, jlong handle) {
    (void)env;
    (void)self;
    vireo_close(SESSION(handle));
}
