#include "dfn_engine.h"
#include "dfn_fft.h"
#include <onnxruntime_cxx_api.h>
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <deque>
#include <stdexcept>

namespace torio {
namespace {
constexpr int N = 960, HOP = 480, NF = 481, NB_ERB = 32, NB_DF = 96, ORDER = 5, CONV_LA = 2, GRU = 256;
constexpr float ALPHA = 0.99f, MIN_DB = -10.f, MAX_DB_ERB = 30.f, MAX_DB_DF = 20.f;
constexpr float WNORM = 1.0f / ((float)N * N / (2 * HOP));

double freq2erb(double f) { return 9.265 * std::log1p(f / (24.7 * 9.265)); }
double erb2freq(double e) { return 24.7 * 9.265 * (std::exp(e / 9.265) - 1.0); }

std::vector<int> erbWidths() {
    const double fw = 48000.0 / N, lo = freq2erb(0), hi = freq2erb(24000), step = (hi - lo) / NB_ERB;
    std::vector<int> erb(NB_ERB); int prev = 0, over = 0;
    for (int i = 1; i <= NB_ERB; i++) {
        int fb = (int)std::lround(erb2freq(lo + i * step) / fw), n = fb - prev - over;
        if (n < 2) { over = 2 - n; n = 2; } else over = 0;
        erb[i - 1] = n; prev = fb;
    }
    erb[NB_ERB - 1] += 1;
    int sum = 0; for (int w : erb) sum += w;
    if (sum > NF) erb[NB_ERB - 1] -= sum - NF;
    return erb;
}
}  // namespace

struct DfnEngine::Impl {
    using cpx = std::complex<float>;
    int B, threads;
    Ort::Env env{ORT_LOGGING_LEVEL_WARNING, "torio-dfn"};
    Ort::SessionOptions so;
    std::unique_ptr<Ort::Session> enc, erb, df;
    Ort::MemoryInfo mem = Ort::MemoryInfo::CreateCpu(OrtArenaAllocator, OrtMemTypeDefault);
    Fft fft{N};
    std::vector<int> erbW = erbWidths(), erbEdge;
    std::vector<float> win;

    // streaming state
    std::vector<float> anaMem, synMem;           // last N-HOP input samples / overlap-add tail
    std::vector<float> inBuf;                     // samples waiting for a full hop
    std::vector<float> meanState, unitState;
    std::vector<std::vector<cpx>> ring;           // spec frames, ring[idx % R]
    long frames = 0;                              // analysed frames
    long nextOut = 0;                             // next frame t to synthesise
    std::vector<float> pErb, pRe, pIm;            // pending features [B][32] / [B][96]
    int pending = 0;
    std::vector<float> hErb, hSpec, hC0, h[5];    // causal-conv history + GRU states
    std::vector<float> lsnr, mask, coefs;         // per-frame model outputs for the current block (indexed by s - blockStart)
    long blockStart = 0;
    std::deque<float> outQ;
    long totalIn = 0, totalOut = 0; bool droppedFirst = false;
    double ortMs = 0; long ortHops = 0;
    std::vector<cpx> ca, cb;

    Impl(const DfnModels& m, int blockFrames, int thr) : B(std::clamp(blockFrames, 1, 32)), threads(thr) {
        so.SetIntraOpNumThreads(std::max(1, thr)); so.SetInterOpNumThreads(1);
        so.SetGraphOptimizationLevel(GraphOptimizationLevel::ORT_ENABLE_ALL);
        so.AddConfigEntry("session.intra_op.allow_spinning", "0");
        enc = std::make_unique<Ort::Session>(env, m.enc, m.encLen, so);
        erb = std::make_unique<Ort::Session>(env, m.erb, m.erbLen, so);
        df = std::make_unique<Ort::Session>(env, m.df, m.dfLen, so);
        win.resize(N);
        for (int i = 0; i < N; i++) { double s = std::sin(0.5 * M_PI * (i + 0.5) / (N / 2)); win[i] = (float)std::sin(0.5 * M_PI * s * s); }
        erbEdge.assign(1, 0); for (int w : erbW) erbEdge.push_back(erbEdge.back() + w);
        ca.resize(N); cb.resize(N);
        reset();
    }

    void reset() {
        anaMem.assign(N - HOP, 0.f); synMem.assign(N - HOP, 0.f); inBuf.clear();
        meanState.resize(NB_ERB); unitState.resize(NB_DF);
        for (int i = 0; i < NB_ERB; i++) meanState[i] = -60.f + i * (-30.f / (NB_ERB - 1));
        for (int i = 0; i < NB_DF; i++) unitState[i] = 0.001f + i * ((0.0001f - 0.001f) / (NB_DF - 1));
        const int R = B + 8; ring.assign(R, std::vector<cpx>(NF));
        frames = 0; nextOut = 0; pending = 0; blockStart = 0; totalIn = totalOut = 0; droppedFirst = false; ortMs = 0; ortHops = 0;
        pErb.assign(B * NB_ERB, 0.f); pRe.assign(B * NB_DF, 0.f); pIm.assign(B * NB_DF, 0.f);
        hErb.assign(2 * NB_ERB, 0.f); hSpec.assign(2 * 2 * NB_DF, 0.f); hC0.assign(64 * 4 * NB_DF, 0.f);
        for (auto& v : h) v.assign(GRU, 0.f);
        lsnr.assign(B, 0.f); mask.assign(B * NB_ERB, 0.f); coefs.assign((size_t)B * NB_DF * ORDER * 2, 0.f);
        outQ.clear();
    }

    std::vector<cpx>& spec(long idx) { return ring[(size_t)(idx % (long)ring.size())]; }

    void analyse() {                          // consumes HOP samples from inBuf -> new frame
        float buf[N];
        for (int i = 0; i < N - HOP; i++) buf[i] = anaMem[i] * win[i];
        for (int i = 0; i < HOP; i++) buf[N - HOP + i] = inBuf[i] * win[N - HOP + i];
        std::memmove(anaMem.data(), anaMem.data() + HOP, (N - 2 * HOP) * sizeof(float));   // N-HOP == HOP here
        std::memcpy(anaMem.data() + (N - HOP) - HOP, inBuf.data(), HOP * sizeof(float));
        inBuf.erase(inBuf.begin(), inBuf.begin() + HOP);
        for (int i = 0; i < N; i++) ca[i] = cpx(buf[i], 0.f);
        fft.forward(ca.data(), cb.data());
        auto& s = spec(frames);
        for (int k = 0; k < NF; k++) s[k] = cb[k] * WNORM;
        // features
        const int slot = pending;
        for (int b = 0; b < NB_ERB; b++) {
            float e = 0; for (int k = erbEdge[b]; k < erbEdge[b + 1]; k++) e += std::norm(s[k]);
            e = std::log10(e / erbW[b] + 1e-10f) * 10.f;
            meanState[b] = e * (1 - ALPHA) + meanState[b] * ALPHA;
            pErb[slot * NB_ERB + b] = (e - meanState[b]) / 40.f;
        }
        for (int k = 0; k < NB_DF; k++) {
            unitState[k] = std::abs(s[k]) * (1 - ALPHA) + unitState[k] * ALPHA;
            const float inv = 1.f / std::sqrt(unitState[k]);
            pRe[slot * NB_DF + k] = s[k].real() * inv; pIm[slot * NB_DF + k] = s[k].imag() * inv;
        }
        frames++; pending++;
    }

    // keeps the last `keep` time steps of [C][T][F] history after appending [C][Tn][F]
    static void pushHist(std::vector<float>& hist, const float* nw, int C, int T, int Tn, int F) {
        std::vector<float> out(hist.size());
        for (int c = 0; c < C; c++)
            for (int t = 0; t < T; t++) {
                const int src = Tn + t - T;   // index into concat(hist(T), new(Tn)) minus Tn... (t + Tn) in the concat
                const float* from = (src >= 0) ? nw + ((size_t)c * Tn + src) * F : hist.data() + ((size_t)c * T + (t + Tn)) * F;
                std::memcpy(out.data() + ((size_t)c * T + t) * F, from, F * sizeof(float));
            }
        hist.swap(out);
    }

    void runBlock() {
        auto t0 = std::chrono::steady_clock::now();
        auto V = [&](float* d, size_t n, std::vector<int64_t> sh) { return Ort::Value::CreateTensor<float>(mem, d, n, sh.data(), sh.size()); };
        const int64_t b = B;
        // The spec feature tensor is [1,2,B,96]: real plane then imaginary plane.
        std::vector<float> spec2((size_t)2 * B * NB_DF);
        std::memcpy(spec2.data(), pRe.data(), (size_t)B * NB_DF * 4); std::memcpy(spec2.data() + (size_t)B * NB_DF, pIm.data(), (size_t)B * NB_DF * 4);
        std::vector<Ort::Value> in;
        in.push_back(V(pErb.data(), pErb.size(), {1, 1, b, NB_ERB})); in.push_back(V(spec2.data(), spec2.size(), {1, 2, b, NB_DF}));
        in.push_back(V(hErb.data(), hErb.size(), {1, 1, 2, NB_ERB})); in.push_back(V(hSpec.data(), hSpec.size(), {1, 2, 2, NB_DF}));
        in.push_back(V(h[0].data(), GRU, {1, 1, GRU}));
        const char* eIn[] = {"feat_erb", "feat_spec", "hist_erb", "hist_spec", "h0_0"};
        const char* eOut[] = {"e0", "e1", "e2", "e3", "emb", "c0", "lsnr", "y_0"};
        auto eo = enc->Run(Ort::RunOptions{nullptr}, eIn, in.data(), in.size(), eOut, 8);
        auto P = [&](int i) { return eo[i].GetTensorMutableData<float>(); };
        // erb decoder
        std::vector<Ort::Value> ri;
        ri.push_back(V(P(4), (size_t)B * 512, {1, b, 512})); ri.push_back(V(P(3), (size_t)64 * B * 8, {1, 64, b, 8}));
        ri.push_back(V(P(2), (size_t)64 * B * 8, {1, 64, b, 8})); ri.push_back(V(P(1), (size_t)64 * B * 16, {1, 64, b, 16}));
        ri.push_back(V(P(0), (size_t)64 * B * 32, {1, 64, b, 32}));
        ri.push_back(V(h[1].data(), GRU, {1, 1, GRU})); ri.push_back(V(h[2].data(), GRU, {1, 1, GRU}));
        const char* rIn[] = {"emb", "e3", "e2", "e1", "e0", "h0_0", "h0_1"}; const char* rOut[] = {"m", "y_0", "y_1"};
        auto ro = erb->Run(Ort::RunOptions{nullptr}, rIn, ri.data(), ri.size(), rOut, 3);
        // df decoder
        std::vector<Ort::Value> di;
        di.push_back(V(P(4), (size_t)B * 512, {1, b, 512})); di.push_back(V(P(5), (size_t)64 * B * NB_DF, {1, 64, b, NB_DF}));
        di.push_back(V(hC0.data(), hC0.size(), {1, 64, 4, NB_DF}));
        di.push_back(V(h[3].data(), GRU, {1, 1, GRU})); di.push_back(V(h[4].data(), GRU, {1, 1, GRU}));
        const char* dIn[] = {"emb", "c0", "hist_c0", "h0_0", "h0_1"}; const char* dOut[] = {"coefs", "y_0", "y_1"};
        auto dout = df->Run(Ort::RunOptions{nullptr}, dIn, di.data(), di.size(), dOut, 3);

        std::memcpy(lsnr.data(), P(6), B * 4);
        std::memcpy(mask.data(), ro[0].GetTensorMutableData<float>(), (size_t)B * NB_ERB * 4);
        std::memcpy(coefs.data(), dout[0].GetTensorMutableData<float>(), coefs.size() * 4);
        // carry state: GRU hidden = last step of Y; conv history = last frames of the inputs
        const size_t last = (size_t)(B - 1) * GRU;
        std::memcpy(h[0].data(), P(7) + last, GRU * 4);
        std::memcpy(h[1].data(), ro[1].GetTensorMutableData<float>() + last, GRU * 4); std::memcpy(h[2].data(), ro[2].GetTensorMutableData<float>() + last, GRU * 4);
        std::memcpy(h[3].data(), dout[1].GetTensorMutableData<float>() + last, GRU * 4); std::memcpy(h[4].data(), dout[2].GetTensorMutableData<float>() + last, GRU * 4);
        pushHist(hErb, pErb.data(), 1, 2, B, NB_ERB); pushHist(hSpec, spec2.data(), 2, 2, B, NB_DF); pushHist(hC0, P(5), 64, 4, B, NB_DF);
        ortMs += std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count(); ortHops += B;
        pending = 0;
        const long blockEnd = blockStart + B;
        emitFrames(blockEnd);
        blockStart = blockEnd;
    }

    // Frame t is output once model step s = t + CONV_LA exists. Steps of the *current* block are s in [blockStart, blockEnd).
    void emitFrames(long blockEnd) {
        for (; nextOut + CONV_LA < blockEnd; nextOut++) {
            const long t = nextOut, s = t + CONV_LA; const int i = (int)(s - blockStart);
            std::vector<cpx> y(spec(t));
            const float l = lsnr[i];
            if (l < MIN_DB) std::fill(y.begin(), y.end(), cpx(0, 0));
            else if (l <= MAX_DB_ERB) {
                for (int b = 0; b < NB_ERB; b++) for (int k = erbEdge[b]; k < erbEdge[b + 1]; k++) y[k] *= mask[i * NB_ERB + b];
                if (l <= MAX_DB_DF) {
                    const float* c = &coefs[(size_t)i * NB_DF * ORDER * 2];
                    for (int f = 0; f < NB_DF; f++) {
                        cpx acc(0, 0);
                        for (int o = 0; o < ORDER; o++) {
                            const long fi = t - CONV_LA + o;
                            if (fi < 0) continue;
                            acc += spec(fi)[f] * cpx(c[f * 10 + o * 2], c[f * 10 + o * 2 + 1]);
                        }
                        y[f] = acc;
                    }
                }
            }
            synthesise(y);
        }
    }

    void synthesise(const std::vector<cpx>& y) {
        for (int k = 0; k < NF; k++) ca[k] = y[k];
        for (int k = NF; k < N; k++) ca[k] = std::conj(y[N - k]);
        ca[0] = cpx(ca[0].real(), 0); ca[N / 2] = cpx(ca[N / 2].real(), 0);
        fft.inverse(ca.data(), cb.data());
        float x[N]; for (int i = 0; i < N; i++) x[i] = cb[i].real() * win[i];
        float out[HOP];
        for (int i = 0; i < HOP; i++) out[i] = x[i] + synMem[i];
        for (int i = 0; i < N - 2 * HOP; i++) synMem[i] = synMem[i + HOP];
        for (int i = 0; i < N - HOP; i++) synMem[i] = x[HOP + i] + 0.f;   // N-HOP == HOP: tail is the second half only
        if (!droppedFirst) { droppedFirst = true; return; }               // aligns output with input (undoes one hop of OLA delay)
        for (int i = 0; i < HOP; i++) outQ.push_back(out[i]);
    }

    int drain(float* out, int maxOut) {
        const long room = totalIn - totalOut; int n = 0;
        while (n < maxOut && n < room && !outQ.empty()) { out[n++] = outQ.front(); outQ.pop_front(); }
        totalOut += n; return n;
    }

    int process(const float* in, int n, float* out, int maxOut) {
        inBuf.insert(inBuf.end(), in, in + n); totalIn += n;
        while ((int)inBuf.size() >= HOP) { analyse(); if (pending == B) runBlock(); }
        return drain(out, maxOut);
    }

    int flush(float* out, int maxOut) {
        // Pad zeros until everything real has been produced; padding is never returned (drain caps at totalIn).
        const long target = totalIn; std::vector<float> z(HOP, 0.f); int guard = 0;
        while ((long)(totalOut + (long)outQ.size()) < target && guard++ < 4 * (B + 8)) {
            inBuf.insert(inBuf.end(), z.begin(), z.end());
            while ((int)inBuf.size() >= HOP) { analyse(); if (pending == B) runBlock(); }
        }
        return drain(out, maxOut);
    }
};

DfnEngine::DfnEngine(const DfnModels& m, int b, int t) : p_(new Impl(m, b, t)) {}
DfnEngine::~DfnEngine() = default;
int DfnEngine::process(const float* in, int n, float* out, int maxOut) { return p_->process(in, n, out, maxOut); }
int DfnEngine::flush(float* out, int maxOut) { return p_->flush(out, maxOut); }
void DfnEngine::reset() { p_->reset(); }
int DfnEngine::latencySamples() const { return (p_->B + CONV_LA + 1) * HOP; }
double DfnEngine::msPerHop() const { return p_->ortHops ? p_->ortMs / p_->ortHops : 0.0; }
}  // namespace torio
