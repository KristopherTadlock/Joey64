// UiLayerBridge JNI (design 03 section 4), Linux only. The producer's direct
// ByteBuffers wrap the layer's slots in place: Skia rasterises into them on the
// shell thread and the renderer uploads from the same memory, no copy.
#include <jni.h>
#include "ui_layer.h"

extern "C" {

JNIEXPORT jboolean JNICALL Java_com_joeysretro_joey64_linux_game_UiLayerBridge_configure(
    JNIEnv* /*env*/, jobject /*self*/, jint w, jint h) {
    return Display::uiLayer().configure(w, h) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jobject JNICALL Java_com_joeysretro_joey64_linux_game_UiLayerBridge_buffer(
    JNIEnv* env, jobject /*self*/, jint slot) {
    Display::UiLayer& layer = Display::uiLayer();
    uint8_t* p = layer.buffer(slot);
    if (!p) return nullptr;
    return env->NewDirectByteBuffer(p, (jlong)layer.width() * layer.height() * 4);
}

JNIEXPORT jint JNICALL Java_com_joeysretro_joey64_linux_game_UiLayerBridge_acquire(
    JNIEnv* /*env*/, jobject /*self*/) {
    return Display::uiLayer().acquire();
}

JNIEXPORT void JNICALL Java_com_joeysretro_joey64_linux_game_UiLayerBridge_publish(
    JNIEnv* env, jobject /*self*/, jint slot, jlongArray dirtyTiles) {
    jlong words[64] = {};
    const jsize n = env->GetArrayLength(dirtyTiles);
    env->GetLongArrayRegion(dirtyTiles, 0, n < 64 ? n : 64, words);
    uint64_t mask[64];
    for (int i = 0; i < 64; i++) mask[i] = (uint64_t)words[i];
    Display::uiLayer().publish(slot, mask, n < 64 ? (int)n : 64);
}

JNIEXPORT void JNICALL Java_com_joeysretro_joey64_linux_game_UiLayerBridge_setVisible(
    JNIEnv* /*env*/, jobject /*self*/, jboolean visible) {
    Display::uiLayer().setVisible(visible == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_com_joeysretro_joey64_linux_game_UiLayerBridge_clear(
    JNIEnv* /*env*/, jobject /*self*/) {
    Display::uiLayer().clear();
}

JNIEXPORT jint JNICALL Java_com_joeysretro_joey64_linux_game_UiLayerBridge_gen(
    JNIEnv* /*env*/, jobject /*self*/) {
    return (jint)Display::uiLayer().gen();
}

} // extern "C"
