/*
 * JNI de tramaffmpeg. Clase Java: com.trama.trama.ffmpegmin.TramaFfmpeg
 * (el nombre de la clase forma parte del símbolo — no cambiar sin cambiar el .kt).
 */

#include <jni.h>
#include <stdlib.h>
#include <string.h>

int trama_remux_to_mpegts(const char *in_path, const char *out_path);
int trama_probe(const char *path, char *out, int out_cap);

JNIEXPORT jint JNICALL
Java_com_trama_trama_ffmpegmin_TramaFfmpeg_nativeRemux(JNIEnv *env, jclass clazz,
                                                       jstring jin, jstring jout) {
    (void) clazz;
    const char *in = (*env)->GetStringUTFChars(env, jin, NULL);
    const char *out = (*env)->GetStringUTFChars(env, jout, NULL);
    int rc = -1;
    if (in && out) rc = trama_remux_to_mpegts(in, out);
    if (in) (*env)->ReleaseStringUTFChars(env, jin, in);
    if (out) (*env)->ReleaseStringUTFChars(env, jout, out);
    return rc;
}

JNIEXPORT jstring JNICALL
Java_com_trama_trama_ffmpegmin_TramaFfmpeg_nativeProbe(JNIEnv *env, jclass clazz, jstring jpath) {
    (void) clazz;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    if (!path) return NULL;

    char buf[512];
    int rc = trama_probe(path, buf, (int) sizeof(buf));
    (*env)->ReleaseStringUTFChars(env, jpath, path);

    if (rc < 0) return NULL;
    return (*env)->NewStringUTF(env, buf);
}
