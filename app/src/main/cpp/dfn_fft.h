// Small mixed-radix complex FFT (kissfft algorithm, generic butterflies). Fine for N=960 at 100 frames/s.
#pragma once
#include <cmath>
#include <complex>
#include <vector>

namespace torio {
using cpx = std::complex<float>;

class Fft {
public:
    explicit Fft(int n) : n_(n), tw_(n), scratch_(64) {
        for (int i = 0; i < n; i++) tw_[i] = std::polar(1.0f, (float)(-2.0 * M_PI * i / n));
        int p = 4, m = n; const int fs = (int)std::floor(std::sqrt((double)n));
        do {
            while (m % p) { p = p == 4 ? 2 : p == 2 ? 3 : p + 2; if (p > fs) p = m; }
            m /= p; fac_.push_back(p); fac_.push_back(m);
        } while (m > 1);
    }
    int size() const { return n_; }
    void forward(const cpx* in, cpx* out) { run(in, out, false); }
    void inverse(const cpx* in, cpx* out) { run(in, out, true); }  // unnormalised

private:
    void run(const cpx* in, cpx* out, bool inv) {
        inv_ = inv; work(out, in, 1, 1, fac_.data());
    }
    cpx twid(int i) const { return inv_ ? std::conj(tw_[i]) : tw_[i]; }
    void work(cpx* out, const cpx* in, int fstride, int instride, const int* f) {
        const int p = f[0], m = f[1];
        cpx* end = out + p * m;
        if (m == 1) { for (cpx* o = out; o != end; o++, in += fstride * instride) *o = *in; }
        else { for (cpx* o = out; o != end; o += m, in += fstride * instride) work(o, in, fstride * p, instride, f + 2); }
        if ((int)scratch_.size() < p) scratch_.resize(p);
        for (int u = 0; u < m; u++) {
            int k = u;
            for (int q = 0; q < p; q++, k += m) scratch_[q] = out[k];
            k = u;
            for (int q1 = 0; q1 < p; q1++, k += m) {
                int tw = 0; cpx acc = scratch_[0];
                for (int q = 1; q < p; q++) { tw += fstride * k; if (tw >= n_) tw -= n_; acc += scratch_[q] * twid(tw); }
                out[k] = acc;
            }
        }
    }
    int n_; bool inv_ = false;
    std::vector<cpx> tw_, scratch_; std::vector<int> fac_;
};
}  // namespace torio
