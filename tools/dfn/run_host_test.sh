#!/usr/bin/env bash
# Parity test: C++ engine (app/src/main/cpp) vs the numpy reference, on a synthetic noisy clip.
# Needs: g++, python3 with numpy + onnxruntime, and `./gradlew extractOrt` run once (unpacks the ORT headers).
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/../.." && pwd); T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
ORT_PY=$(python3 -c 'import onnxruntime,os;print(os.path.dirname(onnxruntime.__file__)+"/capi")')
LIB=$(ls "$ORT_PY"/libonnxruntime.so.* | head -1); mkdir -p "$T/lib"; ln -s "$LIB" "$T/lib/libonnxruntime.so.1"
python3 - "$ROOT" "$T" <<'PY'
import sys, numpy as np
sys.path.insert(0, sys.argv[1] + "/tools/dfn"); from dfn_ref import *
rng = np.random.default_rng(3); n = 6 * SR; t = np.arange(n) / SR
x = (0.3 * np.sin(2*np.pi*150*t) * (np.sin(2*np.pi*2*t) > 0) + 0.1 * np.sin(2*np.pi*330*t) + 0.04 * rng.standard_normal(n)).astype(np.float32)
sm = StatefulModels(sys.argv[1] + "/app/src/main/assets/dfn3"); x.tofile(sys.argv[2] + "/in.f32")
for B in (1, 4): enhance_stateful(x, sm, B).astype(np.float32).tofile(sys.argv[2] + f"/ref{B}.f32")
PY
g++ -O2 -std=c++17 -I"$ROOT/app/build/ort/headers" -I"$ROOT/app/src/main/cpp" "$ROOT/tools/dfn/host_test.cpp" "$ROOT/app/src/main/cpp/dfn_engine.cpp" "$LIB" -o "$T/host_test"
for B in 1 4; do LD_LIBRARY_PATH="$T/lib" "$T/host_test" "$ROOT/app/src/main/assets/dfn3" "$T/in.f32" "$T/ref$B.f32" $B 2>&1 | grep -v "W:onnx"; done
