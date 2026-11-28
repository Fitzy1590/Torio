"""Reference DeepFilterNet3 pipeline (numpy + onnxruntime), ported from libDF/src/{lib,tract}.rs.
Used to generate golden vectors for the C++ engine. Not shipped in the app."""
import numpy as np, onnxruntime as ort, sys, math

SR, N, HOP, NB_ERB, NB_DF, ORDER, CONV_LA = 48000, 960, 480, 32, 96, 5, 2
ALPHA = 0.99  # calc_norm_alpha(48000, 480, tau=1): exp(-0.01)=0.99005 -> rounded up to 3 decimals while >= 1.0 => 0.99
MIN_DB, MAX_DB_ERB, MAX_DB_DF = -10.0, 30.0, 20.0

def freq2erb(f): return 9.265 * math.log1p(f / (24.7 * 9.265))
def erb2freq(e): return 24.7 * 9.265 * (math.exp(e / 9.265) - 1.0)

def erb_widths(sr=SR, fft=N, nb=NB_ERB, min_f=2):
    fw = sr / fft; lo, hi = freq2erb(0.0), freq2erb(sr / 2); step = (hi - lo) / nb
    erb = [0] * nb; prev = 0; over = 0
    for i in range(1, nb + 1):
        fb = int(round(erb2freq(lo + i * step) / fw))
        n = fb - prev - over
        if n < min_f: over = min_f - n; n = min_f
        else: over = 0
        erb[i - 1] = n; prev = fb
    erb[-1] += 1
    tl = sum(erb) - (fft // 2 + 1)
    if tl > 0: erb[-1] -= tl
    assert sum(erb) == fft // 2 + 1
    return erb

ERB = erb_widths()
WIN = np.array([math.sin(0.5 * math.pi * math.sin(0.5 * math.pi * (i + 0.5) / (N // 2)) ** 2) for i in range(N)], dtype=np.float32)
WNORM = 1.0 / (N * N / (2 * HOP))

def analysis(x):
    """x: float32 samples (multiple of HOP). Returns complex64 [frames, 481]."""
    nf = len(x) // HOP
    pad = np.concatenate([np.zeros(N - HOP, np.float32), x])
    out = np.empty((nf, N // 2 + 1), np.complex64)
    for k in range(nf):
        out[k] = np.fft.rfft(pad[k * HOP:k * HOP + N] * WIN) * WNORM
    return out

def synthesis(spec):
    nf = spec.shape[0]
    out = np.zeros((nf + 1) * HOP, np.float32)
    for k in range(nf):
        fr = np.fft.irfft(spec[k], N).astype(np.float32) * N * WIN
        out[k * HOP:k * HOP + N] += fr
    return out[:nf * HOP]  # sample n of output == sample n - HOP of input (one hop delay)

def features(spec):
    nf = spec.shape[0]
    erb_f = np.zeros((nf, NB_ERB), np.float32); cplx = np.zeros((nf, NB_DF), np.complex64)
    ms = np.linspace(-60.0, -90.0, NB_ERB, dtype=np.float32); us = np.linspace(0.001, 0.0001, NB_DF, dtype=np.float32)
    edges = np.cumsum([0] + ERB)
    for k in range(nf):
        p = (spec[k].real ** 2 + spec[k].imag ** 2)
        e = np.array([p[edges[b]:edges[b + 1]].mean() for b in range(NB_ERB)], np.float32)
        e = np.log10(e + 1e-10) * 10.0
        ms = e * (1 - ALPHA) + ms * ALPHA
        erb_f[k] = (e - ms) / 40.0
        c = spec[k, :NB_DF]
        us = np.abs(c) * (1 - ALPHA) + us * ALPHA
        cplx[k] = c / np.sqrt(us)
    return erb_f, cplx

class Models:
    def __init__(self, d):
        o = ort.SessionOptions(); o.intra_op_num_threads = 1
        self.enc = ort.InferenceSession(d + "/enc.onnx", o); self.erb = ort.InferenceSession(d + "/erb_dec.onnx", o); self.df = ort.InferenceSession(d + "/df_dec.onnx", o)
    def run(self, erb_f, cplx):
        """Sequence inference over S frames. Returns lsnr[S], mask[S,32], coefs[S,96,5] complex."""
        S = erb_f.shape[0]
        fe = erb_f.reshape(1, 1, S, NB_ERB).astype(np.float32)
        fs = np.stack([cplx.real, cplx.imag])[None].astype(np.float32)  # [1,2,S,96]
        e0, e1, e2, e3, emb, c0, lsnr = self.enc.run(None, {"feat_erb": fe, "feat_spec": fs})
        m = self.erb.run(None, {"emb": emb, "e3": e3, "e2": e2, "e1": e1, "e0": e0})[0].reshape(S, NB_ERB)
        co = self.df.run(None, {"emb": emb, "c0": c0})[0].reshape(S, NB_DF, ORDER, 2)
        return lsnr.reshape(S), m, (co[..., 0] + 1j * co[..., 1]).astype(np.complex64)

def run_blocks(models, erb_f, cplx, block=0, warm=0):
    """block=0: whole sequence at once. Else blocks of `block` frames, each preceded by `warm` frames of history."""
    S = erb_f.shape[0]
    if block == 0: return models.run(erb_f, cplx)
    L = np.zeros(S, np.float32); M = np.zeros((S, NB_ERB), np.float32); C = np.zeros((S, NB_DF, ORDER), np.complex64)
    for s0 in range(0, S, block):
        a = max(0, s0 - warm); b = min(S, s0 + block)
        l, m, c = models.run(erb_f[a:b], cplx[a:b])
        L[s0:b] = l[s0 - a:]; M[s0:b] = m[s0 - a:]; C[s0:b] = c[s0 - a:]
    return L, M, C

def apply(spec, L, M, C):
    """Output frame t uses model output s=t+CONV_LA (tract.rs). Returns enhanced spec [frames,481]."""
    nf = spec.shape[0]
    pad = np.concatenate([np.zeros((ORDER, spec.shape[1]), np.complex64), spec, np.zeros((CONV_LA + ORDER, spec.shape[1]), np.complex64)])
    out = np.zeros_like(spec)
    edges = np.cumsum([0] + ERB)
    for t in range(nf):
        s = t + CONV_LA
        if s >= nf: s_ok = False
        else: s_ok = True
        y = spec[t].copy()
        if not s_ok: out[t] = y; continue
        lsnr = L[s]
        if lsnr < MIN_DB: out[t] = 0; continue
        if lsnr > MAX_DB_ERB: out[t] = y; continue
        g = np.repeat(M[s], ERB).astype(np.float32); y = y * g
        if lsnr <= MAX_DB_DF:
            acc = np.zeros(NB_DF, np.complex64)
            for o in range(ORDER):
                acc += spec_at(spec, t - CONV_LA + o)[:NB_DF] * C[s][:, o]
            y[:NB_DF] = acc
        out[t] = y
    return out

def spec_at(spec, i):
    return spec[i] if 0 <= i < spec.shape[0] else np.zeros(spec.shape[1], np.complex64)

def enhance(x, models, block=0, warm=0):
    n = len(x); pad = (-n) % HOP
    x = np.concatenate([x, np.zeros(pad + 3 * HOP, np.float32)]).astype(np.float32)
    spec = analysis(x); ef, cf = features(spec)
    L, M, C = run_blocks(models, ef, cf, block, warm)
    y = synthesis(apply(spec, L, M, C))
    return y[HOP:HOP + n]  # undo the one-hop OLA delay

class StatefulModels:
    """Exact block inference: GRU state and causal-conv history are carried across blocks (models from make_stateful.py)."""
    KEYS = ["e0", "r0", "r1", "d0", "d1"]
    def __init__(self, d):
        o = ort.SessionOptions(); o.intra_op_num_threads = 1
        self.enc = ort.InferenceSession(d + "/enc.onnx", o); self.erb = ort.InferenceSession(d + "/erb_dec.onnx", o); self.df = ort.InferenceSession(d + "/df_dec.onnx", o)
        self.reset()
    def reset(self):
        self.h = {k: np.zeros((1, 1, 256), np.float32) for k in self.KEYS}
        self.hist_erb = np.zeros((1, 1, 2, NB_ERB), np.float32); self.hist_spec = np.zeros((1, 2, 2, NB_DF), np.float32); self.hist_c0 = np.zeros((1, 64, 4, NB_DF), np.float32)
    def run(self, erb_f, cplx):
        S = erb_f.shape[0]
        fe = erb_f.reshape(1, 1, S, NB_ERB).astype(np.float32); fs = np.stack([cplx.real, cplx.imag])[None].astype(np.float32)
        e0, e1, e2, e3, emb, c0, lsnr, y_e = self.enc.run(None, {"feat_erb": fe, "feat_spec": fs, "hist_erb": self.hist_erb, "hist_spec": self.hist_spec, "h0_0": self.h["e0"]})
        m, y_r0, y_r1 = self.erb.run(None, {"emb": emb, "e3": e3, "e2": e2, "e1": e1, "e0": e0, "h0_0": self.h["r0"], "h0_1": self.h["r1"]})
        co, _, y_d0, y_d1 = self.df.run(None, {"emb": emb, "c0": c0, "hist_c0": self.hist_c0, "h0_0": self.h["d0"], "h0_1": self.h["d1"]})
        # carry state (needs S >= 4)
        for k, y in zip(self.KEYS, [y_e, y_r0, y_r1, y_d0, y_d1]): self.h[k] = y[-1].reshape(1, 1, 256).copy()
        self.hist_erb = np.concatenate([self.hist_erb, fe], 2)[:, :, -2:]; self.hist_spec = np.concatenate([self.hist_spec, fs], 2)[:, :, -2:]; self.hist_c0 = np.concatenate([self.hist_c0, c0], 2)[:, :, -4:]
        co = co.reshape(S, NB_DF, ORDER, 2)
        return lsnr.reshape(S), m.reshape(S, NB_ERB), (co[..., 0] + 1j * co[..., 1]).astype(np.complex64)

def run_stateful(models, erb_f, cplx, block, warm=0):
    models.reset(); S = erb_f.shape[0]; out = [models.run(erb_f[s:min(S, s + block)], cplx[s:min(S, s + block)]) for s in range(0, S, block)]
    return np.concatenate([o[0] for o in out]), np.concatenate([o[1] for o in out]), np.concatenate([o[2] for o in out])

def enhance_stateful(x, sm, block, warm=0):
    n = len(x); pad = (-n) % HOP
    x = np.concatenate([x, np.zeros(pad + 3 * HOP, np.float32)]).astype(np.float32)
    spec = analysis(x); ef, cf = features(spec)
    L, M, C = run_stateful(sm, ef, cf, block)
    return synthesis(apply(spec, L, M, C))[HOP:HOP + n]
