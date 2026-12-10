#include <android/bitmap.h>
#include <android/data_space.h>
#include <android/imagedecoder.h>
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

typedef struct {
    AImageDecoder *decoder;
    AImageDecoderFrameInfo *info;
    int width;
    int height;
    int started;
    int gif;
} Frames;

static jint fail(JNIEnv *env) {
    jclass error = (*env)->FindClass(env, "java/io/IOException");
    if (error != NULL) (*env)->ThrowNew(env, error, "Unable to decode animation frame");
    return -1;
}

static void close_frames(Frames *frames) {
    if (frames == NULL) return;
    if (frames->info != NULL) AImageDecoderFrameInfo_delete(frames->info);
    if (frames->decoder != NULL) AImageDecoder_delete(frames->decoder);
    free(frames);
}

#define JNI_METHOD(name) Java_top_onering_hyperfingerprint_config_NativeFrames_##name

JNIEXPORT jlong JNICALL JNI_METHOD(open)(JNIEnv *env, jobject self, jobject buffer, jint max_edge) {
    const uint8_t *bytes = (*env)->GetDirectBufferAddress(env, buffer);
    jlong length = (*env)->GetDirectBufferCapacity(env, buffer);
    Frames *frames = calloc(1, sizeof(Frames));
    if (frames == NULL || bytes == NULL || length < 12 ||
        AImageDecoder_createFromBuffer(bytes, (size_t)length, &frames->decoder) != ANDROID_IMAGE_DECODER_SUCCESS) {
        close_frames(frames);
        fail(env);
        return 0;
    }
    const AImageDecoderHeaderInfo *header = AImageDecoder_getHeaderInfo(frames->decoder);
    int width = AImageDecoderHeaderInfo_getWidth(header);
    int height = AImageDecoderHeaderInfo_getHeight(header);
    int edge = width > height ? width : height;
    frames->width = edge > max_edge ? (int)((int64_t)width * max_edge / edge) : width;
    frames->height = edge > max_edge ? (int)((int64_t)height * max_edge / edge) : height;
    if (frames->width < 1) frames->width = 1;
    if (frames->height < 1) frames->height = 1;
    frames->gif = bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F';
    frames->info = AImageDecoderFrameInfo_create();
    if (frames->info == NULL || !AImageDecoder_isAnimated(frames->decoder) ||
        AImageDecoder_setAndroidBitmapFormat(frames->decoder, ANDROID_BITMAP_FORMAT_RGBA_8888) != 0 ||
        AImageDecoder_setDataSpace(frames->decoder, ADATASPACE_SRGB) != 0 ||
        AImageDecoder_setTargetSize(frames->decoder, frames->width, frames->height) != 0) {
        close_frames(frames);
        fail(env);
        return 0;
    }
    return (jlong)(intptr_t)frames;
}

JNIEXPORT jint JNICALL JNI_METHOD(width)(JNIEnv *env, jobject self, jlong handle) {
    return ((Frames *)(intptr_t)handle)->width;
}

JNIEXPORT jint JNICALL JNI_METHOD(height)(JNIEnv *env, jobject self, jlong handle) {
    return ((Frames *)(intptr_t)handle)->height;
}

JNIEXPORT jint JNICALL JNI_METHOD(next)(JNIEnv *env, jobject self, jlong handle, jobject bitmap) {
    Frames *frames = (Frames *)(intptr_t)handle;
    if (frames->started) {
        int status = AImageDecoder_advanceFrame(frames->decoder);
        if (status == ANDROID_IMAGE_DECODER_FINISHED) return -1;
        if (status != ANDROID_IMAGE_DECODER_SUCCESS) return fail(env);
    }
    frames->started = 1;
    AndroidBitmapInfo bitmap_info;
    void *pixels;
    if (AImageDecoder_getFrameInfo(frames->decoder, frames->info) != 0 ||
        AndroidBitmap_getInfo(env, bitmap, &bitmap_info) != 0 ||
        AndroidBitmap_lockPixels(env, bitmap, &pixels) != 0) return fail(env);
    // The same pixel buffer retains the previous frame for blend and disposal.
    int status = AImageDecoder_decodeImage(frames->decoder, pixels, bitmap_info.stride,
                                          (size_t)bitmap_info.stride * bitmap_info.height);
    AndroidBitmap_unlockPixels(env, bitmap);
    if (status != ANDROID_IMAGE_DECODER_SUCCESS) return fail(env);
    int duration = (int)(AImageDecoderFrameInfo_getDuration(frames->info) / 1000000);
    if (frames->gif && duration <= 10) return 100;
    return duration > 0 ? duration : 1;
}

JNIEXPORT void JNICALL JNI_METHOD(rewind)(JNIEnv *env, jobject self, jlong handle) {
    Frames *frames = (Frames *)(intptr_t)handle;
    if (AImageDecoder_rewind(frames->decoder) != 0) {
        fail(env);
        return;
    }
    frames->started = 0;
}

JNIEXPORT void JNICALL JNI_METHOD(close)(JNIEnv *env, jobject self, jlong handle) {
    close_frames((Frames *)(intptr_t)handle);
}
