// JNI bridge for DfnEngine (DeepFilterNet3). One engine per channel; interleaved float in/out at 48 kHz.
#include "dfn_engine.h"
#include <jni.h>
#include <android/log.h>
#include <memory>
#include <vector>

namespace {
struct Handle {
    std::vector<std::unique_ptr<torio::DfnEngine>> eng;
    std::vector<float> in, out;      // per-channel scratch
    std::vector<float> src, res;     // interleaved scratch, reused so the audio thread does not allocate every block
};
std::vector<uint8_t> bytes(JNIEnv* e, jbyteArray a) {
    std::vector<uint8_t> v(e->GetArrayLength(a)); e->GetByteArrayRegion(a, 0, (jsize)v.size(), (jbyte*)v.data()); return v;
}
}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL Java_com_fitzy_torio_audio_dsp_NativeVoiceIsolator_nativeCreate(
        JNIEnv* env, jobject, jbyteArray enc, jbyteArray erb, jbyteArray df, jint block, jint threads, jint channels) {
    try {
        auto e = bytes(env, enc), r = bytes(env, erb), d = bytes(env, df);
        auto h = std::make_unique<Handle>();
        for (int c = 0; c < channels; c++)
            h->eng.emplace_back(new torio::DfnEngine({e.data(), e.size(), r.data(), r.size(), d.data(), d.size()}, block, threads));
        return reinterpret_cast<jlong>(h.release());
    } catch (const std::exception& ex) {
        __android_log_print(ANDROID_LOG_ERROR, "TorioDfn", "create failed: %s", ex.what());
        return 0;
    }
}

// in: interleaved samples (frames*channels). out capacity is in frames. Returns frames written, or -1 on error.
JNIEXPORT jint JNICALL Java_com_fitzy_torio_audio_dsp_NativeVoiceIsolator_nativeProcess(
        JNIEnv* env, jobject, jlong ptr, jfloatArray in, jint inOff, jint frames, jfloatArray out, jint outOff, jint outCap) {
    auto* h = reinterpret_cast<Handle*>(ptr); if (!h) return -1;
    const int ch = (int)h->eng.size();
    try {
        if (frames < 0 || outCap < 0 || inOff < 0 || outOff < 0) return -1;
        auto& src = h->src; src.resize((size_t)frames * ch); env->GetFloatArrayRegion(in, inOff, frames * ch, src.data());
        if (env->ExceptionCheck()) return -1;   // bad range: let the Java exception propagate
        auto& res = h->res; res.resize((size_t)outCap * ch); int written = 0;
        for (int c = 0; c < ch; c++) {
            h->in.resize(frames); h->out.resize(outCap);
            for (int i = 0; i < frames; i++) h->in[i] = src[(size_t)i * ch + c];
            const int n = h->eng[c]->process(h->in.data(), frames, h->out.data(), outCap);
            for (int i = 0; i < n; i++) res[(size_t)i * ch + c] = h->out[i];
            written = n;
        }
        env->SetFloatArrayRegion(out, outOff, written * ch, res.data());
        return written;
    } catch (const std::exception& ex) {
        __android_log_print(ANDROID_LOG_ERROR, "TorioDfn", "process failed: %s", ex.what()); return -1;
    }
}

JNIEXPORT jint JNICALL Java_com_fitzy_torio_audio_dsp_NativeVoiceIsolator_nativeFlush(
        JNIEnv* env, jobject, jlong ptr, jfloatArray out, jint outOff, jint outCap) {
    auto* h = reinterpret_cast<Handle*>(ptr); if (!h) return -1;
    const int ch = (int)h->eng.size();
    try {
        std::vector<float> res((size_t)outCap * ch); int written = 0;
        for (int c = 0; c < ch; c++) {
            h->out.resize(outCap);
            const int n = h->eng[c]->flush(h->out.data(), outCap);
            for (int i = 0; i < n; i++) res[(size_t)i * ch + c] = h->out[i];
            written = n;
        }
        env->SetFloatArrayRegion(out, outOff, written * ch, res.data());
        return written;
    } catch (const std::exception&) { return -1; }
}

JNIEXPORT void JNICALL Java_com_fitzy_torio_audio_dsp_NativeVoiceIsolator_nativeReset(JNIEnv*, jobject, jlong ptr) {
    if (auto* h = reinterpret_cast<Handle*>(ptr)) for (auto& e : h->eng) e->reset();
}
JNIEXPORT jdouble JNICALL Java_com_fitzy_torio_audio_dsp_NativeVoiceIsolator_nativeMsPerHop(JNIEnv*, jobject, jlong ptr) {
    auto* h = reinterpret_cast<Handle*>(ptr); return (h && !h->eng.empty()) ? h->eng[0]->msPerHop() : 0.0;
}
JNIEXPORT jint JNICALL Java_com_fitzy_torio_audio_dsp_NativeVoiceIsolator_nativeLatency(JNIEnv*, jobject, jlong ptr) {
    auto* h = reinterpret_cast<Handle*>(ptr); return (h && !h->eng.empty()) ? h->eng[0]->latencySamples() : 0;
}
JNIEXPORT void JNICALL Java_com_fitzy_torio_audio_dsp_NativeVoiceIsolator_nativeDestroy(JNIEnv*, jobject, jlong ptr) {
    delete reinterpret_cast<Handle*>(ptr);
}

}  // extern "C"
