"""Rewrites DeepFilterNet3 ONNX models so each GRU takes its initial hidden state as an input (h0_<i>)
and exposes its per-step output Y as an output (y_<i>), letting a caller carry state across blocks.
usage: make_stateful.py <dir-with-enc/erb_dec/df_dec.onnx> <out-dir>"""
import onnx, sys, os
from onnx import helper, TensorProto
src, dst = sys.argv[1], sys.argv[2]; os.makedirs(dst, exist_ok=True)
for name in ["enc", "erb_dec", "df_dec"]:
    m = onnx.load(f"{src}/{name}.onnx"); g = m.graph; k = 0
    # Causal time padding (zeros) -> explicit history input, so blocks are exact. Pads sit directly on graph inputs.
    HIST = {"feat_erb": ("hist_erb", [1, 1, 2, 32]), "feat_spec": ("hist_spec", [1, 2, 2, 96]), "c0": ("hist_c0", [1, 64, 4, 96])}
    for n in g.node:
        if n.op_type == "Pad":
            hn, shape = HIST[n.input[0]]
            g.input.append(helper.make_tensor_value_info(hn, TensorProto.FLOAT, shape))
            x = n.input[0]; del n.attribute[:]; n.op_type = "Concat"; n.input[:] = [hn, x]; n.attribute.append(helper.make_attribute("axis", 2))
    for n in g.node:
        if n.op_type != "GRU": continue
        h0, y = f"h0_{k}", f"y_{k}"
        n.input[5] = h0                       # initial_h
        g.input.append(helper.make_tensor_value_info(h0, TensorProto.FLOAT, [1, 1, 256]))
        yout = n.output[0]
        g.output.append(helper.make_tensor_value_info(yout, TensorProto.FLOAT, ["S", 1, 1, 256]))
        n.output[0] = yout
        k += 1
    # name the extra outputs predictably via Identity nodes
    outs = [o.name for o in list(g.output)[-k:]] if k else []
    for i, o in enumerate(outs):
        g.node.append(helper.make_node("Identity", [o], [f"y_{i}"]))
    for i in range(k):
        del g.output[-1]
    for i in range(k):
        g.output.append(helper.make_tensor_value_info(f"y_{i}", TensorProto.FLOAT, ["S", 1, 1, 256]))
    onnx.checker.check_model(m); onnx.save(m, f"{dst}/{name}.onnx"); print(name, "GRUs:", k)
