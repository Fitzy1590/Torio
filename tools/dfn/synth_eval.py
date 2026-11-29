import numpy as np, time, sys
from dfn_ref import *
SRC = sys.argv[1] if len(sys.argv) > 1 else "/tmp/claude-0/-home-user-Torio/8c914c62-1920-5fd4-9c10-c59bd9999828/scratchpad/dfn/tmp/export"

def resonator(x, f, bw):
    r = np.exp(-np.pi * bw / SR); th = 2 * np.pi * f / SR
    a1, a2 = -2 * r * np.cos(th), r * r; y = np.zeros_like(x); p1 = p2 = 0.0
    for i, v in enumerate(x):
        o = v - a1 * p1 - a2 * p2; y[i] = o; p2, p1 = p1, o
    return y

def speechlike(sec, rng):
    n = int(sec * SR); t = np.arange(n) / SR
    f0 = 120 + 25 * np.sin(2 * np.pi * 0.7 * t)
    ph = np.cumsum(f0) / SR; src = (2 * (ph % 1) - 1).astype(np.float64) - 0.0
    src = np.diff(src, prepend=0) * 20  # glottal-ish derivative
    v = resonator(resonator(resonator(src, 700, 90), 1200, 110), 2600, 160)
    env = np.clip(np.sin(2 * np.pi * 2.2 * t) * 3, 0, 1) ** 2  # syllable bursts with gaps
    v = v * env; return (v / np.abs(v).max() * 0.5).astype(np.float32)

def sisdr(ref, est):
    ref = ref - ref.mean(); est = est - est.mean(); a = (est @ ref) / (ref @ ref); e = a * ref
    return 10 * np.log10((e @ e) / (((est - e) ** 2).sum() + 1e-12))

rng = np.random.default_rng(1)
clean = speechlike(6.0, rng); n = len(clean); t = np.arange(n) / SR
music = 0.15 * (np.sin(2 * np.pi * 261.6 * t) + np.sin(2 * np.pi * 329.6 * t) + np.sin(2 * np.pi * 392 * t)) / 3
noise = 0.04 * rng.standard_normal(n)
noisy = (clean + music + noise).astype(np.float32)
m = Models(SRC)
res = {}
for name, kw in [("full", {}), ("block25/warm50", dict(block=25, warm=50)), ("block25/warm0", dict(block=25, warm=0))]:
    t0 = time.time(); y = enhance(noisy, m, **kw); dt = time.time() - t0
    res[name] = y; print(f"{name:16s} SI-SDR {sisdr(clean, y):6.2f} dB (noisy {sisdr(clean, noisy):6.2f})  {dt:.1f}s for {n/SR:.0f}s audio")
d = res["full"] - res["block25/warm50"]; print("full vs block25/warm50 max|diff|", float(np.abs(d).max()), "rms", float(np.sqrt((d**2).mean())), "ref rms", float(np.sqrt((res['full']**2).mean())))
# bypass reconstruction check: unity processing must give back the input
sp = analysis(np.concatenate([noisy, np.zeros(3 * HOP, np.float32)])); rec = synthesis(sp)[HOP:HOP + n]
print("STFT OLA reconstruction error dB:", 10 * np.log10(((rec - noisy) ** 2).sum() / (noisy ** 2).sum() + 1e-30))
np.save("/tmp/claude-0/-home-user-Torio/8c914c62-1920-5fd4-9c10-c59bd9999828/scratchpad/noisy.npy", noisy); np.save("/tmp/claude-0/-home-user-Torio/8c914c62-1920-5fd4-9c10-c59bd9999828/scratchpad/ref_out.npy", res["block25/warm50"])
