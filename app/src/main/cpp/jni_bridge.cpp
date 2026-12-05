#include <jni.h>
#include <memory>

#include "AudioEngine.h"

namespace {
std::unique_ptr<AudioEngine> engine;
}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_frequncer_app_NativeAudio_start(JNIEnv*, jobject) {
    if (!engine) engine = std::make_unique<AudioEngine>();
    return engine->start() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_stop(JNIEnv*, jobject) {
    if (engine) engine->stop();
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_setToneOn(JNIEnv*, jobject, jboolean on) {
    if (engine) engine->setToneOn(on == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_frequncer_app_NativeAudio_setFrequency(JNIEnv*, jobject, jfloat hz) {
    if (engine) engine->setFrequency(hz);
}

}  // extern "C"
