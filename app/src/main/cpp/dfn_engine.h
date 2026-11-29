// DeepFilterNet3 streaming enhancer (C++/ONNX Runtime). Ported from libDF (lib.rs, tract.rs).
// Not thread-safe: one instance per audio channel, called from one thread.
#pragma once
#include <cstddef>
#include <cstdint>
#include <memory>

namespace torio {
struct DfnModels { const void* enc; size_t encLen; const void* erb; size_t erbLen; const void* df; size_t dfLen; };

class DfnEngine {
public:
    static constexpr int kHop = 480;
    // blockFrames: hops per ONNX call (1..32). Latency is about (blockFrames + 2) hops + 1 hop of overlap-add.
    // Throws std::exception on bad models.
    DfnEngine(const DfnModels& m, int blockFrames, int threads);
    ~DfnEngine();
    // Feeds n 48 kHz mono float samples; writes up to maxOut enhanced samples (aligned to the input timeline, delayed).
    // Returns the number written. Output never exceeds the input count so far.
    int process(const float* in, int n, float* out, int maxOut);
    // Drains the delayed tail (call at end of stream). Returns samples written; call again if it returns maxOut.
    int flush(float* out, int maxOut);
    void reset();
    int latencySamples() const;
    // Mean wall-clock ms spent in ONNX Runtime per hop (10 ms of audio) since reset.
    double msPerHop() const;
private:
    struct Impl; std::unique_ptr<Impl> p_;
};
}  // namespace torio
