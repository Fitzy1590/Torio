// Host parity test: C++ engine vs numpy reference. usage: host_test <model-dir> <noisy.f32> <ref.f32> <block>
#include "dfn_engine.h"
#include <cmath>
#include <cstdio>
#include <fstream>
#include <iterator>
#include <random>
#include <vector>
using namespace torio;
static std::vector<char> rd(const std::string& p) { std::ifstream f(p, std::ios::binary); return {std::istreambuf_iterator<char>(f), {}}; }
int main(int argc, char** argv) {
    if (argc < 5) return 2;
    auto e = rd(std::string(argv[1]) + "/enc.onnx"), r = rd(std::string(argv[1]) + "/erb_dec.onnx"), d = rd(std::string(argv[1]) + "/df_dec.onnx");
    auto in = rd(argv[2]), ref = rd(argv[3]); const int B = atoi(argv[4]);
    const float* x = (const float*)in.data(); const float* y = (const float*)ref.data(); const int n = in.size() / 4;
    DfnEngine eng({e.data(), e.size(), r.data(), r.size(), d.data(), d.size()}, B, 1);
    std::vector<float> out(n + 4096); int w = 0; std::mt19937 rng(7);
    for (int p = 0; p < n;) { int c = std::min<int>(n - p, 1 + rng() % 3000); w += eng.process(x + p, c, out.data() + w, (int)out.size() - w); p += c; }
    int mid = w; w += eng.flush(out.data() + w, (int)out.size() - w);
    double err = 0, sig = 0, mx = 0; const int m = std::min(w, n);
    for (int i = 0; i < m; i++) { double dd = out[i] - y[i]; err += dd * dd; sig += (double)y[i] * y[i]; mx = std::max(mx, std::fabs(dd)); }
    printf("in %d out %d (before flush %d) max|diff| %.3g  rel err %.1f dB  ort %.3f ms/hop  latency %d samples\n", n, w, mid, mx, 10 * std::log10(err / sig + 1e-30), eng.msPerHop(), eng.latencySamples());
    return (w == n && err / sig < 1e-6) ? 0 : 1;
}
